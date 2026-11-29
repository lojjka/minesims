package dev.simlife;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import dev.simlife.api.BuildingDef;
import dev.simlife.api.ProfessionDef;
import dev.simlife.api.SimLifeEvents;
import dev.simlife.api.SimLifeRegistry;
import dev.simlife.api.TownView;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.level.block.JukeboxBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import java.io.Reader;
import java.io.Writer;
import java.lang.reflect.Type;
import java.nio.file.Files;
import java.nio.file.Path;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.levelgen.Heightmap;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.PriorityQueue;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;

/** Серверная логика: потребности, настроение, диалоги, сохранение. */
public final class SimManager {
    private SimManager() {}

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Map<UUID, SimData> DATA = new HashMap<>();
    private static final Map<UUID, Integer> PENDING_OPEN = new HashMap<>();
    private static Path file;
    private static int saveTimer;

    // Реплики: 0 Болтать, 1 Шутка, 2 Комплимент, 3 Душевный разговор, 4 Оскорбить
    private static final float[] CHANCE = {0.80f, 0.55f, 0.65f, 0.40f, 1.00f};
    private static final int[] GAIN = {3, 6, 5, 10, 0};
    private static final int[] LOSS = {1, 4, 2, 3, 8};

    // ------------------------------------------------------------------ данные

    public static SimData get(UUID id) {
        return DATA.computeIfAbsent(id, k -> new SimData());
    }

    public static void load(MinecraftServer server) {
        file = server.getWorldPath(LevelResource.ROOT).resolve("simlife.json");
        DATA.clear();
        if (!Files.exists(file)) return;
        try (Reader r = Files.newBufferedReader(file)) {
            Type t = new TypeToken<Map<String, SimData>>() {}.getType();
            Map<String, SimData> m = GSON.fromJson(r, t);
            if (m != null) m.forEach((k, v) -> DATA.put(UUID.fromString(k), v));
        } catch (Exception e) {
            SimLife.LOGGER.error("Не удалось загрузить simlife.json", e);
        }
    }

    public static void save() {
        if (file == null) return;
        Map<String, SimData> out = new HashMap<>();
        DATA.forEach((k, v) -> out.put(k.toString(), v));
        try (Writer w = Files.newBufferedWriter(file)) {
            GSON.toJson(out, w);
        } catch (Exception e) {
            SimLife.LOGGER.error("Не удалось сохранить simlife.json", e);
        }
    }

    public static void onJoin(ServerPlayer p) {
        SimData d = get(p.getUUID());
        d.lastFood = -1;
        d.warned = 0;
        if (!d.created) PENDING_OPEN.put(p.getUUID(), 3);
    }

    public static void onLeave(ServerPlayer p) {
        PENDING_OPEN.remove(p.getUUID());
        save();
    }

    // -------------------------------------------------------------------- тик

    public static void tick(MinecraftServer server) {
        tickWalkers(server);
        if (server.getTickCount() % 10 == 0) processClaims(server);
        if (server.getTickCount() % 20 != 0) return;
        for (ServerPlayer p : server.getPlayerList().getPlayers()) tickPlayer(server, p);
        if (++saveTimer >= 300) {
            saveTimer = 0;
            save();
        }
    }

    private static void tickPlayer(MinecraftServer server, ServerPlayer p) {
        SimData d = get(p.getUUID());
        if (!d.created) {
            Integer t = PENDING_OPEN.get(p.getUUID());
            if (t != null) {
                if (t <= 1) {
                    PENDING_OPEN.remove(p.getUUID());
                    ServerPlayNetworking.send(p, new Net.OpenCreation());
                } else {
                    PENDING_OPEN.put(p.getUUID(), t - 1);
                }
            }
            return;
        }
        if (!d.toolGiven) {                                   // инструмент строителя — один раз каждому персонажу
            d.toolGiven = true;
            showToolRecipe(p);
        }
        if (!p.isCreative() && !p.isSpectator() && p.isAlive()) simulate(server, p, d);
        if (p.isAlive()) {
            growTown(server, p, d);
            economy(d);
            tickSites(server, p, d);
            if (!d.pending.isEmpty() && isBuildTool(p.getMainHandItem())) preview(server, p, d);
            tickCitizens(server, p, d);
            checkTitle(p, d);
        }
        sync(p, d);
    }

    private static void simulate(MinecraftServer server, ServerPlayer p, SimData d) {
        Trait a = d.t1(), b = d.t2();
        Aspiration asp = d.asp();
        boolean sleeping = p.isSleeping();
        float move = p.isSprinting() ? 1.6f : 1f;

        // Голод восстанавливается, когда игрок поел (вырос ванильный уровень сытости)
        int food = p.getFoodData().getFoodLevel();
        if (d.lastFood >= 0 && food > d.lastFood) {
            d.add(0, (food - d.lastFood) * 5f * a.foodGain * b.foodGain * asp.foodGain);
        }
        d.lastFood = food;

        // Естественное убывание (в секунду)
        d.add(0, -0.12f * a.hunger * b.hunger * move);
        d.add(1, sleeping ? 1.5f * asp.sleepGain : -0.06f * a.energy * b.energy * move);
        d.add(2, -0.05f * a.hygiene * b.hygiene * move);
        d.add(3, -0.07f * a.fun * b.fun * asp.funDecay);
        d.add(4, -0.04f * a.social * b.social);
        d.add(5, sleeping ? -0.02f : -0.09f);

        // Восстановление от окружения
        if (p.isInWaterOrRain()) d.add(2, 3f);       // мытьё
        if (nearJukebox(p)) d.add(3, 1.2f);           // музыка

        String who = p.getUUID().toString();

        // Последствия
        if (d.bladder <= 0) {
            d.bladder = 60;
            d.add(2, -30f);
            p.sendSystemMessage(Component.translatable("message.simlife.accident").withStyle(ChatFormatting.RED));
            cmd(server, "effect give " + who + " minecraft:nausea 6 0 true");
        }
        if (d.energy < 15) cmd(server, "effect give " + who + " minecraft:slowness 3 0 true");
        if (d.energy < 5) cmd(server, "effect give " + who + " minecraft:mining_fatigue 3 0 true");
        if (d.hunger <= 0) cmd(server, "effect give " + who + " minecraft:weakness 3 0 true");
        if (d.mood() >= 85) cmd(server, "effect give " + who + " minecraft:luck 3 0 true");

        // Предупреждения (один раз, пока потребность не поднимется)
        for (int i = 0; i < 6; i++) {
            float v = d.get(i);
            if (v < 20 && (d.warned & (1 << i)) == 0) {
                d.warned |= 1 << i;
                p.sendSystemMessage(Component.translatable("message.simlife.low." + SimData.NEEDS[i])
                        .withStyle(ChatFormatting.YELLOW));
            } else if (v >= 40) {
                d.warned &= ~(1 << i);
            }
        }
    }

    private static boolean nearJukebox(ServerPlayer p) {
        Level level = p.level();
        BlockPos c = p.blockPosition();
        for (BlockPos pos : BlockPos.betweenClosed(c.offset(-6, -3, -6), c.offset(6, 3, 6))) {
            BlockState s = level.getBlockState(pos);
            if (s.is(Blocks.JUKEBOX) && s.getValue(JukeboxBlock.HAS_RECORD)) return true;
        }
        return false;
    }

    public static void sync(ServerPlayer p, SimData d) {
        ServerPlayNetworking.send(p, new Net.State(d.created, d.name, d.color, d.aspiration, d.trait1, d.trait2,
                d.hunger, d.energy, d.hygiene, d.fun, d.social, d.bladder, d.mood(),
                d.townName, d.townBuildings, d.treasury, d.title(), d.taxRate,
                d.wood, d.stone, d.food, d.citizens.size(), employed(d), d.happiness, buildInfo(d)));
    }

    static void cmd(MinecraftServer server, String command) {
        server.getCommands().performPrefixedCommand(server.createCommandSourceStack().withSuppressedOutput(), command);
    }

    // ------------------------------------------------------ создание персонажа

    public static void create(ServerPlayer p, Net.Create c) {
        SimData d = get(p.getUUID());
        String name = c.name().replaceAll("[^\\p{L}\\p{N} _'-]", "").trim();
        if (name.length() > 16) name = name.substring(0, 16);
        if (name.isEmpty()) name = p.getName().getString();

        int n = Trait.values().length;
        int t1 = Math.floorMod(c.trait1(), n);
        int t2 = Math.floorMod(c.trait2(), n);
        if (t1 == t2) t2 = (t2 + 1) % n;

        d.name = name;
        d.color = Math.floorMod(c.color(), SimLife.COLORS.length);
        d.aspiration = Math.floorMod(c.aspiration(), Aspiration.values().length);
        d.trait1 = t1;
        d.trait2 = t2;
        d.created = true;
        d.lastFood = -1;

        if (!d.outfitGiven) {
            d.outfitGiven = true;
            for (int i = 0; i < 6; i++) d.set(i, 100);
            int rgb = SimLife.COLORS[d.color] & 0xFFFFFF;
            String who = p.getUUID().toString();
            MinecraftServer server = p.level().getServer();
            cmd(server, "give " + who + " minecraft:leather_chestplate[dyed_color=" + rgb + "] 1");
            cmd(server, "give " + who + " minecraft:leather_leggings[dyed_color=" + rgb + "] 1");
        }
        p.sendSystemMessage(Component.translatable("message.simlife.created", name).withStyle(ChatFormatting.GREEN));
        sync(p, d);
        save();
    }

    // ----------------------------------------------------------- туалет / игры

    public static void useToilet(ServerPlayer p, SimData d) {
        if (d.bladder > 85) {
            p.sendSystemMessage(Component.translatable("message.simlife.no_need"));
            return;
        }
        d.bladder = 100;
        d.add(2, -8f);
        p.sendSystemMessage(Component.translatable("message.simlife.toilet"));
    }

    // ------------------------------------------------------------- разговоры

    public static void openDialogue(ServerPlayer p, SimData d, Entity target) {
        String rkey = target.getUUID().toString();
        // жители вашего города относятся к вам тепло с самого начала
        if (!d.relations.containsKey(rkey) && d.hasHome && target.hasCustomName()
                && target.blockPosition().distSqr(new BlockPos(d.homeX, d.homeY, d.homeZ)) < 90.0 * 90.0) {
            d.relations.put(rkey, 25);
        }
        int rel = d.relations.getOrDefault(rkey, 0);
        String custom = target.hasCustomName() ? target.getCustomName().getString() : "";
        String job = "", status = "";
        int clevel = 0;
        for (SimData.Citizen c : d.citizens) {
            if (c.uuid.equals(rkey)) {
                job = c.job.isEmpty() ? "none" : c.job;
                clevel = c.level;
                status = STATUS.getOrDefault(rkey, "idle");
                break;
            }
        }
        ServerPlayNetworking.send(p, new Net.OpenDialogue(target.getId(), target.getType().getDescriptionId(),
                custom, rel, job, clevel, status));
    }

    public static void handleChoice(ServerPlayer p, Net.DialogueChoice c) {
        SimData d = get(p.getUUID());
        int choice = c.choice();
        if (!d.created || choice < 0 || choice > 4) return;
        Entity e = p.level().getEntity(c.entityId());
        if (e == null || p.distanceTo(e) > 8) return;

        long now = System.currentTimeMillis();
        if (now - d.lastTalk < 800) return;
        d.lastTalk = now;

        String key = e.getUUID().toString();
        int rel = d.relations.getOrDefault(key, 0);

        float chance = CHANCE[choice] + rel * 0.003f + d.talkBonus();
        if (d.hygiene < 20) chance -= 0.2f;
        if (d.mood() < 30) chance -= 0.1f;
        if (choice == 3 && rel < 20) chance -= 0.25f;
        boolean ok = choice == 4 || p.getRandom().nextFloat() < chance;

        int delta;
        if (choice == 4) {
            delta = -LOSS[4];
            d.add(3, 6f);                       // злая радость
        } else if (ok) {
            delta = GAIN[choice];
            d.add(4, GAIN[choice] * 2.5f * d.asp().socialGain);
            d.add(3, GAIN[choice] * 0.8f);
        } else {
            delta = -LOSS[choice];
        }

        int old = rel;
        rel = Math.max(-100, Math.min(100, rel + delta));
        d.relations.put(key, rel);
        if (d.relations.size() > 300) d.relations.remove(d.relations.keySet().iterator().next());

        if (old < 75 && rel >= 75) {
            p.sendSystemMessage(Component.translatable("message.simlife.friend").withStyle(ChatFormatting.GOLD));
            cmd(p.level().getServer(), "effect give " + p.getUUID() + " minecraft:hero_of_the_village 300 0 true");
        }

        ServerPlayNetworking.send(p, new Net.DialogueReply(e.getId(), rel, ok, choice, p.getRandom().nextInt(2), delta));
        sync(p, d);
    }

    public static void chatWithPlayer(ServerPlayer p, ServerPlayer other) {
        SimData a = get(p.getUUID());
        SimData b = get(other.getUUID());
        if (!b.created) {
            p.sendSystemMessage(Component.translatable("message.simlife.no_sim", other.getName()));
            return;
        }
        long now = System.currentTimeMillis();
        if (now - a.lastTalk < 5000) return;
        a.lastTalk = now;
        a.add(4, 12f * a.asp().socialGain);
        a.add(3, 5f);
        b.add(4, 12f * b.asp().socialGain);
        b.add(3, 5f);
        p.sendSystemMessage(Component.translatable("message.simlife.chatted", b.name));
        other.sendSystemMessage(Component.translatable("message.simlife.chatted_with", a.name));
    }

    // =================================================================== ДОМ

    private static final class Claim {
        final UUID id; final BlockPos a, b; int tries;
        Claim(UUID id, BlockPos a, BlockPos b) { this.id = id; this.a = a; this.b = b; }
    }

    private static final List<Claim> CLAIMS = new ArrayList<>();

    /** Игрок собирается поставить табличку: проверим результат через пару тиков. */
    public static void queueClaim(ServerPlayer p, BlockPos clicked, BlockPos placed) {
        CLAIMS.add(new Claim(p.getUUID(), clicked, placed));
    }

    private static void processClaims(MinecraftServer server) {
        Iterator<Claim> it = CLAIMS.iterator();
        while (it.hasNext()) {
            Claim c = it.next();
            ServerPlayer p = server.getPlayerList().getPlayer(c.id);
            if (p == null || ++c.tries > 8) { it.remove(); continue; }
            Level level = p.level();
            BlockPos sign = null;
            if (level.getBlockState(c.a).is(BlockTags.ALL_SIGNS)) sign = c.a;
            else if (level.getBlockState(c.b).is(BlockTags.ALL_SIGNS)) sign = c.b;
            if (sign == null) continue;      // табличка ещё не появилась
            it.remove();
            claimHome(p, level, sign);
        }
    }

    private static void claimHome(ServerPlayer p, Level level, BlockPos sign) {
        SimData d = get(p.getUUID());
        if (!d.created || d.hasHome) return;
        if (level.dimension() != Level.OVERWORLD) return;
        if (!validHouse(level, sign)) {
            p.sendSystemMessage(Component.translatable("message.simlife.home_invalid").withStyle(ChatFormatting.GRAY));
            return;
        }
        d.hasHome = true;
        d.homeX = sign.getX(); d.homeY = sign.getY(); d.homeZ = sign.getZ();
        if (d.townName.isEmpty()) d.townName = d.name + "ville";
        d.townLot = 0; d.townBuildings = 0; d.townTimer = 20;
        p.sendSystemMessage(Component.translatable("message.simlife.home_set").withStyle(ChatFormatting.GREEN));
        p.sendSystemMessage(Component.translatable("message.simlife.town_founded", d.townName).withStyle(ChatFormatting.GOLD));
        save();
    }

    public static void resetHome(ServerPlayer p) {
        SimData d = get(p.getUUID());
        d.hasHome = false; d.townName = ""; d.townLot = 0; d.townBuildings = 0; d.townTimer = 0;
        d.hasHall = false; d.hallFailed = false; d.hallTry = 0; d.spots.clear(); d.citizens.clear(); d.sites.clear(); d.titleSeen = -1; d.planIdx = 0;
        save();
    }

    private static boolean passable(Level level, BlockPos pos) {
        return level.getBlockState(pos).getCollisionShape(level, pos).isEmpty();
    }

    /** Дом = замкнутое помещение без выхода к небу, 8..700 клеток, с кроватью. */
    private static boolean validHouse(Level level, BlockPos sign) {
        for (Direction dir : Direction.values()) {
            // табличка внутри — клетка рядом; табличка снаружи у стены — клетка за стеной (1–3 блока)
            for (int k = 1; k <= 3; k++) {
                BlockPos start = sign.relative(dir, k);
                if (passable(level, start) && flood(level, start)) return true;
            }
        }
        return false;
    }

    private static boolean flood(Level level, BlockPos start) {
        Set<BlockPos> seen = new HashSet<>();
        Deque<BlockPos> queue = new ArrayDeque<>();
        queue.add(start);
        seen.add(start);
        boolean bed = false;
        while (!queue.isEmpty()) {
            BlockPos cur = queue.poll();
            if (seen.size() > 700 || level.canSeeSky(cur)) return false;
            for (Direction d : Direction.values()) {
                BlockPos n = cur.relative(d);
                if (level.getBlockState(n).is(BlockTags.BEDS)) bed = true;
                if (!seen.contains(n) && passable(level, n)) {
                    seen.add(n);
                    queue.add(n);
                }
            }
        }
        return bed && seen.size() >= 8;
    }

    // ================================================================= ГОРОД

    private static final int SPACING = 9;
    private static final int MAX_BUILDINGS = 40;
    private static final int MAX_TREASURY = 640;
    private static final int[][] HALL_CELLS = {{2, 0}, {0, 2}, {-2, 0}, {0, -2}};
    private static final List<int[]> CELLS = new ArrayList<>();

    private static final String[] BEDS = {"red", "blue", "green", "yellow", "purple", "orange", "pink", "cyan"};
    private static final String[] JOBS = {"farmer", "librarian", "cartographer", "fisherman", "shepherd", "mason", "cleric", "fletcher"};
    private static final String[] SKINS = {"ari", "efe", "kai", "makena", "noor", "steve", "sunny", "zuri", "alex"};
    private static final String[] NAMES = {"Alice", "Bob", "Clara", "Dmitri", "Elena", "Felix", "Greta", "Hugo", "Irina", "Jonas",
            "Katya", "Leo", "Maria", "Nikolai", "Olga", "Pavel", "Rosa", "Sergei", "Tanya", "Viktor", "Wendy", "Yuri", "Zoe", "Anton"};

    // Типы домов: 0 коттедж, 1 каменный, 2 ферма (с грядкой), 3 бревенчатый
    private static final String[] WALL = {"oak_planks", "stone_bricks", "birch_planks", "spruce_log"};
    private static final String[] CORNER = {"oak_log", "cobblestone", "oak_log", "stripped_spruce_log"};
    private static final String[] ROOF_SLAB = {"spruce_slab", "stone_brick_slab", "dark_oak_slab", "oak_slab"};
    private static final String[] ROOF_FULL = {"spruce_planks", "stone_bricks", "dark_oak_planks", "oak_planks"};
    private static final String[] DOOR = {"oak_door", "spruce_door", "birch_door", "dark_oak_door"};

    static {
        // Клетки сетки вокруг дома кольцами 2..8, внутри кольца порядок случайный.
        // Четыре клетки на осях в кольце 2 зарезервированы под ратушу.
        for (int r = 2; r <= 8; r++) {
            List<int[]> ring = new ArrayList<>();
            for (int i = -r; i <= r; i++)
                for (int j = -r; j <= r; j++) {
                    if (Math.max(Math.abs(i), Math.abs(j)) != r) continue;
                    if (r == 2 && (i == 0 || j == 0)) continue;
                    ring.add(new int[]{i, j});
                }
            Collections.shuffle(ring, new Random(1000L + r));
            CELLS.addAll(ring);
        }
    }

    private static final int HALL_STONE = 10;

    // План стройки: дом -> хижина лесоруба -> дом -> ферма -> ... потом по кругу
    private static final String[] PLAN = {"house", "lumber", "house", "farm", "house", "mine", "house", "builder", "house"};
    private static final String[] CYCLE = {"house", "house", "farm", "house", "lumber", "house", "mine"};

    private static String planned(SimData d) {
        return d.planIdx < PLAN.length ? PLAN[d.planIdx] : CYCLE[(d.planIdx - PLAN.length) % CYCLE.length];
    }

    private static int woodCost(String type) {
        return switch (type) {
            case "house" -> 8;
            case "lumber" -> 6;
            case "farm", "mine" -> 10;
            default -> 12;
        };
    }

    private static boolean needHall(SimData d) {
        return d.townBuildings >= 6 && !d.hasHall && !d.hallFailed;
    }

    private static void growTown(MinecraftServer server, ServerPlayer p, SimData d) {
        if (!d.hasHome || !d.autoGrow) return;                         // автороста нет: строит игрок инструментом
        Level level = p.level();
        if (level.dimension() != Level.OVERWORLD) return;
        BlockPos home = new BlockPos(d.homeX, d.homeY, d.homeZ);
        if (p.blockPosition().distSqr(home) > 64.0 * 64.0) return;     // строим, только пока хозяин рядом
        if (d.townTimer > 0) { d.townTimer--; return; }

        // Ратуша: 6 зданий и 10 камня (камень добывают шахтёры)
        if (needHall(d) && d.stone >= HALL_STONE) {
            for (int a = 0; a < HALL_CELLS.length && needHall(d); a++) {
                int res = tryBuildHall(server, level, d);
                if (res == 0) return;
                if (res == 1) {
                    d.stone -= HALL_STONE;
                    d.townTimer = 60;
                    p.sendSystemMessage(Component.translatable("message.simlife.hall_built").withStyle(ChatFormatting.GOLD));
                    save();
                    return;
                }
                d.hallTry++;
                if (d.hallTry >= HALL_CELLS.length) d.hallFailed = true;
            }
        }

        if (d.townBuildings >= MAX_BUILDINGS) return;

        // Что строим: по плану; хижина нужна, только если есть безработный житель — иначе дом
        String want = planned(d);
        String type = want;
        if (!want.equals("house") && !hasUnemployed(d)) type = "house";
        int cost = woodCost(type);
        if (d.wood < cost) return;                                      // ждём дерево

        for (int attempt = 0; attempt < 12 && d.townLot < CELLS.size(); attempt++) {
            int res = tryBuildLot(server, level, d, type);
            if (res == 0) return;                 // чанки не загружены — подождём
            d.townLot++;
            if (res == 1) {
                d.townBuildings++;
                d.wood -= cost;
                if (type.equals(want)) d.planIdx++;
                int interval = d.mood() >= 60 ? 120 : 240;
                if (hasBuilder(d)) interval = interval * 3 / 5;          // строитель ускоряет стройку
                if (d.taxRate >= 3) interval = interval * 3 / 2;         // высокие налоги тормозят рост
                d.townTimer = interval;
                p.sendSystemMessage(Component.translatable("message.simlife.town_built",
                        Ids.building(type), d.townName, d.townBuildings)
                        .withStyle(ChatFormatting.AQUA));
                save();
                return;
            }
        }
    }

    // ------------------------------------------------- налоги, титул, жители

    private static int employed(SimData d) {
        int n = 0;
        for (SimData.Citizen c : d.citizens) if (!c.job.isEmpty()) n++;
        return n;
    }

    private static boolean hasUnemployed(SimData d) {
        for (SimData.Citizen c : d.citizens) if (c.job.isEmpty()) return true;
        return false;
    }

    private static boolean hasBuilder(SimData d) {
        for (SimData.Citizen c : d.citizens) if ("builder".equals(c.job)) return true;
        return false;
    }

    /** Раз в минуту: налоги, еда, ресурсы «с миру по нитке» и счастье города. */
    private static void economy(SimData d) {
        if (!d.hasHome || d.citizens.isEmpty()) return;
        if (++d.taxTimer < 60) return;
        d.taxTimer = 0;
        int n = d.citizens.size();

        d.food = Math.max(0, d.food - n);                       // каждый житель ест
        d.wood = Math.min(999, d.wood + 1);                     // немного хвороста приносят все

        int hp = 50;
        if (d.food == 0) hp -= 20; else if (d.food >= n * 2) hp += 15;
        if (employed(d) * 2 >= n) hp += 15;
        if (d.hasHall) hp += 10;
        if (d.taxRate == 1) hp += 10; else if (d.taxRate == 3) hp -= 15;
        if (d.mood() >= 60) hp += 5;
        d.happiness = Math.max(0, Math.min(100, hp));

        int income = 0;
        for (SimData.Citizen c : d.citizens) income += (c.job.isEmpty() ? 1 : 2) * d.taxRate;
        if (d.happiness < 30) income /= 2;                      // недовольные платят меньше
        d.treasury = Math.min(MAX_TREASURY, d.treasury + income);
    }

    public static void collectTaxes(ServerPlayer p, SimData d) {
        if (!d.hasHome) return;
        if (d.treasury <= 0) {
            p.sendSystemMessage(Component.translatable("message.simlife.tax_empty"));
            return;
        }
        int n = d.treasury;
        d.treasury = 0;
        cmd(p.level().getServer(), "give " + p.getUUID() + " minecraft:emerald " + n);
        p.sendSystemMessage(Component.translatable("message.simlife.tax_collected", n).withStyle(ChatFormatting.GREEN));
    }

    public static void setTaxRate(ServerPlayer p, int rate) {
        SimData d = get(p.getUUID());
        d.taxRate = Math.max(1, Math.min(3, rate));
        p.sendSystemMessage(Component.translatable("message.simlife.taxrate_set", d.taxRate));
    }

    private static void checkTitle(ServerPlayer p, SimData d) {
        int t = d.title();
        if (t > d.titleSeen) {
            d.titleSeen = t;
            if (t >= 1) {
                p.sendSystemMessage(Component.translatable("message.simlife.title_up",
                        Component.translatable("title.simlife." + t)).withStyle(ChatFormatting.GOLD));
            }
        }
    }

    // --------------------------------------------- жители: работа, ходьба

    private static final Map<UUID, Walk> WALK = new HashMap<>();
    private static final Map<String, String> STATUS = new HashMap<>();
    private static final Map<String, Integer> PROGRESS = new HashMap<>();
    private static final Random RNG = new Random();

    private static final class Walk {
        final List<int[]> path;
        int i;
        Walk(List<int[]> path) { this.path = path; }
    }

    private static double dist2(double ax, double az, double bx, double bz) {
        return (ax - bx) * (ax - bx) + (az - bz) * (az - bz);
    }

    /** Раз в секунду: днём — на работу, ночью — домой. Безработные гуляют. */
    private static void tickCitizens(MinecraftServer server, ServerPlayer p, SimData d) {
        if (!d.hasHome || d.citizens.isEmpty()) return;
        Level level = p.level();
        if (!(level instanceof ServerLevel sl) || level.dimension() != Level.OVERWORLD) return;
        boolean day = sl.isBrightOutside();
        int budget = 2;                                    // не больше двух поисков пути в секунду
        for (SimData.Citizen c : d.citizens) {
            UUID id = UUID.fromString(c.uuid);
            Entity e = sl.getEntity(id);
            if (e == null || !e.isAlive()) continue;
            boolean walking = WALK.containsKey(id);
            double ex = e.getX(), ez = e.getZ();

            if (!day) {
                STATUS.put(c.uuid, "resting");
                if (!walking && budget > 0 && dist2(ex, ez, c.hx + 0.5, c.hz + 0.5) > 4) {
                    walkTo(sl, e, c.hx, c.hz);
                    budget--;
                }
                continue;
            }
            SimData.Site site = siteOf(d, c.uuid);
            if (site != null) {                              // назначен на стройку
                STATUS.put(c.uuid, "building");
                int half = frontDist(site.type);
                int fx = site.lx + site.ox * half, fz = site.lz + site.oz * half;
                if (!walking && budget > 0 && dist2(ex, ez, fx + 0.5, fz + 0.5) > 9) {
                    walkTo(sl, e, fx, fz);
                    budget--;
                }
                continue;
            }
            if (c.job.isEmpty()) {
                STATUS.put(c.uuid, "idle");
                if (!walking && budget > 0 && RNG.nextInt(6) == 0) {
                    int[] t = wanderTarget(d, c);
                    walkTo(sl, e, t[0], t[1]);
                    budget--;
                }
                continue;
            }
            if (dist2(ex, ez, c.wx + 0.5, c.wz + 0.5) > 9) {
                STATUS.put(c.uuid, "going_work");
                if (!walking && budget > 0) {
                    walkTo(sl, e, c.wx, c.wz);
                    budget--;
                }
            } else {
                STATUS.put(c.uuid, "working");
                if (!walking) {
                    workFx(server, e);
                    produce(p, d, c);
                }
            }
        }
    }

    /** Видимый признак работы: искры у жителя (взмах руки в 26.3 требует новых параметров). */
    private static void workFx(MinecraftServer server, Entity e) {
        cmd(server, "particle minecraft:crit " + e.getX() + " " + (e.getY() + 1.2) + " " + e.getZ() + " 0.3 0.2 0.3 0.1 4 normal");
    }

    private static int[] wanderTarget(SimData d, SimData.Citizen c) {
        int roll = RNG.nextInt(3);
        if (roll == 0 && d.hasHall) {
            return new int[]{d.hallFX + RNG.nextInt(5) - 2, d.hallFZ + RNG.nextInt(5) - 2};
        }
        if (roll == 1 && !d.spots.isEmpty()) {
            int[] s = d.spots.get(RNG.nextInt(d.spots.size()));
            return new int[]{s[0] + (RNG.nextBoolean() ? 4 : -4), s[1] + RNG.nextInt(9) - 4};
        }
        return new int[]{c.hx, c.hz};
    }

    /** Раз в 8 секунд работы — продукция и опыт. Уровень растёт до 10, счастье влияет на выработку. */
    private static void produce(ServerPlayer p, SimData d, SimData.Citizen c) {
        int prog = PROGRESS.merge(c.uuid, 1, Integer::sum);
        if (prog < 8) return;
        PROGRESS.put(c.uuid, 0);
        float f = (1f + (c.level - 1) * 0.25f) * (d.happiness >= 50 ? 1f : 0.7f);
        switch (c.job) {
            case "lumber" -> d.wood = Math.min(999, d.wood + Math.round(3 * f));
            case "mine" -> d.stone = Math.min(999, d.stone + Math.round(2 * f));
            case "farm" -> d.food = Math.min(999, d.food + Math.round(4 * f));
            default -> {                                     // строитель ускоряет стройку; чужие профессии — через API
                ProfessionDef pd = SimLifeRegistry.profession(c.job);
                if (pd != null) {
                    try {
                        pd.work().work(new TownImpl(p, d), c.level, f);
                    } catch (Throwable t) {
                        SimLife.LOGGER.error("SimLife API: ошибка в профессии {}", c.job, t);
                    }
                }
            }
        }
        c.xp++;
        int lvl = Math.min(10, 1 + c.xp / 8);
        if (lvl > c.level) {
            c.level = lvl;
            p.sendSystemMessage(Component.translatable("message.simlife.citizen_level", c.name,
                    Ids.profession(c.job), lvl).withStyle(ChatFormatting.GREEN));
        }
    }

    private static void assignJob(MinecraftServer server, SimData.Citizen c, String job, int wx, int wz) {
        c.job = job; c.wx = wx; c.wz = wz; c.level = 1; c.xp = 0;
        ProfessionDef pd = SimLifeRegistry.profession(job);
        String tool = switch (job) {
            case "farm" -> "minecraft:iron_hoe";
            case "lumber" -> "minecraft:iron_axe";
            case "mine" -> "minecraft:iron_pickaxe";
            default -> pd != null && pd.tool() != null ? pd.tool() : "minecraft:bricks";
        };
        cmd(server, "item replace entity " + c.uuid + " weapon.mainhand with " + tool);
        cmd(server, "data modify entity " + c.uuid + " description set value {translate:\"" + Ids.key("profession", job) + "\",color:\"gray\"}");
    }

    /** Доступ к городу для профессий из других модов. */
    private static final class TownImpl implements TownView {
        private final ServerPlayer owner;
        private final SimData d;

        TownImpl(ServerPlayer owner, SimData d) { this.owner = owner; this.d = d; }

        private static int clamp(int v) { return Math.max(0, Math.min(999, v)); }

        @Override public ServerPlayer owner() { return owner; }
        @Override public int wood() { return d.wood; }
        @Override public int stone() { return d.stone; }
        @Override public int food() { return d.food; }
        @Override public int treasury() { return d.treasury; }
        @Override public int citizens() { return d.citizens.size(); }
        @Override public int happiness() { return d.happiness; }
        @Override public void addWood(int n) { d.wood = clamp(d.wood + n); }
        @Override public void addStone(int n) { d.stone = clamp(d.stone + n); }
        @Override public void addFood(int n) { d.food = clamp(d.food + n); }
        @Override public void addTreasury(int n) { d.treasury = Math.max(0, Math.min(MAX_TREASURY, d.treasury + n)); }
    }

    // ------------------------------------------------------ поиск пути (A*)

    private static final class Node {
        final int x, z;
        Node parent;
        double g, f;
        Node(int x, int z) { this.x = x; this.z = z; }
    }

    private static long key(int x, int z) {
        return ((long) x << 32) ^ (z & 0xffffffffL);
    }

    private static int height(Level level, Map<Long, Integer> cache, int x, int z) {
        Integer v = cache.get(key(x, z));
        if (v == null) {
            v = h(level, x, z);
            cache.put(key(x, z), v);
        }
        return v;
    }

    private static boolean walkable(Level level, Map<Long, Integer> cache, int x, int z, int fromY) {
        if (!level.hasChunkAt(new BlockPos(x, 64, z))) return false;
        int gy = height(level, cache, x, z);
        if (Math.abs(gy - fromY) > 1) return false;
        if (!passable(level, new BlockPos(x, gy, z)) || !passable(level, new BlockPos(x, gy + 1, z))) return false;
        return level.getBlockState(new BlockPos(x, gy - 1, z)).getFluidState().isEmpty();
    }

    /** Путь по земле в клетках (x, z): обходит дома, деревья, воду и обрывы. null — пути нет. */
    private static List<int[]> findPath(Level level, int sx, int sz, int gx, int gz) {
        if (Math.abs(sx - gx) > 90 || Math.abs(sz - gz) > 90) return null;
        Map<Long, Integer> hc = new HashMap<>();
        Map<Long, Node> all = new HashMap<>();
        java.util.Set<Long> closed = new HashSet<>();
        PriorityQueue<Node> open = new PriorityQueue<>(Comparator.comparingDouble((Node n) -> n.f));
        Node start = new Node(sx, sz);
        start.f = Math.abs(sx - gx) + Math.abs(sz - gz);
        all.put(key(sx, sz), start);
        open.add(start);
        int[][] dirs = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        int expanded = 0;
        while (!open.isEmpty() && expanded < 6000) {
            Node cur = open.poll();
            if (!closed.add(key(cur.x, cur.z))) continue;
            expanded++;
            if (Math.abs(cur.x - gx) + Math.abs(cur.z - gz) <= 1) {
                List<int[]> path = new ArrayList<>();
                for (Node n = cur; n != null && n.parent != null; n = n.parent) path.add(new int[]{n.x, n.z});
                Collections.reverse(path);
                return path;
            }
            int cy = height(level, hc, cur.x, cur.z);
            for (int[] dd : dirs) {
                int nx = cur.x + dd[0], nz = cur.z + dd[1];
                long k = key(nx, nz);
                if (closed.contains(k) || !walkable(level, hc, nx, nz, cy)) continue;
                double g = cur.g + 1;
                Node old = all.get(k);
                if (old == null || g < old.g) {
                    Node nn = new Node(nx, nz);
                    nn.parent = cur;
                    nn.g = g;
                    nn.f = g + Math.abs(nx - gx) + Math.abs(nz - gz);
                    all.put(k, nn);
                    open.add(nn);
                }
            }
        }
        return null;
    }

    private static void walkTo(ServerLevel sl, Entity e, int tx, int tz) {
        List<int[]> path = findPath(sl, Mth.floor(e.getX()), Mth.floor(e.getZ()), tx, tz);
        if (path != null && !path.isEmpty()) WALK.put(e.getUUID(), new Walk(path));
    }

    /** Каждый тик двигаем идущих манекенов к следующей клетке пути. */
    private static void tickWalkers(MinecraftServer server) {
        if (WALK.isEmpty()) return;
        ServerLevel sl = server.overworld();
        Iterator<Map.Entry<UUID, Walk>> it = WALK.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<UUID, Walk> en = it.next();
            Walk w = en.getValue();
            Entity m = sl.getEntity(en.getKey());
            if (m == null || !m.isAlive() || w.i >= w.path.size()) { it.remove(); continue; }
            int[] wp = w.path.get(w.i);
            double dx = wp[0] + 0.5 - m.getX();
            double dz = wp[1] + 0.5 - m.getZ();
            double dist = Math.sqrt(dx * dx + dz * dz);
            if (dist < 0.2) { w.i++; continue; }
            double step = Math.min(0.14, dist);
            double nx = m.getX() + dx / dist * step;
            double nz = m.getZ() + dz / dist * step;
            int bx = Mth.floor(nx), bz = Mth.floor(nz);
            if (!sl.hasChunkAt(new BlockPos(bx, (int) m.getY(), bz))) { it.remove(); continue; }
            int gy = h(sl, bx, bz);
            if (Math.abs(gy - m.getY()) > 1.3
                    || !passable(sl, new BlockPos(bx, gy, bz))
                    || !passable(sl, new BlockPos(bx, gy + 1, bz))) { it.remove(); continue; }
            float yaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
            m.setPos(nx, gy, nz);
            m.setYRot(yaw);
            if (m instanceof LivingEntity le) {
                le.setYHeadRot(yaw);
                le.setYBodyRot(yaw);
            }
        }
    }

    // ============================================== СТРОИТЕЛЬСТВО В СТИЛЕ RTS

    /** Build Tool — компас с собственным названием (его даёт крафт simlife:build_tool). Обычный компас не считается. */
    public static boolean isBuildTool(ItemStack stack) {
        return stack.is(Items.COMPASS) && stack.has(DataComponents.CUSTOM_NAME);
    }

    public static void unlockToolRecipe(ServerPlayer p) {
        cmd(p.level().getServer(), "recipe give " + p.getUUID() + " simlife:build_tool");
    }

    /** Инструмент не выдаётся, а крафтится: открываем рецепт в книге рецептов и напоминаем его. */
    public static void showToolRecipe(ServerPlayer p) {
        unlockToolRecipe(p);
        p.sendSystemMessage(Component.translatable("message.simlife.tool_recipe").withStyle(ChatFormatting.YELLOW));
    }

    private static boolean knownType(String t) {
        for (String x : Blueprint.TYPES) if (x.equals(t)) return true;
        return SimLifeRegistry.building(t) != null;
    }

    /** Половина стороны основания: дом 2 (5x5), ратуша 3 (7x7), здания из модов — по их описанию. */
    private static int halfOf(String type) {
        if (type.equals("hall")) return 3;
        if (type.indexOf(':') >= 0) {
            BuildingDef def = SimLifeRegistry.building(type);
            return def == null ? 2 : def.half();
        }
        return 2;
    }

    private static int frontDist(String type) { return halfOf(type) + 1; }     // клетка перед дверью
    private static int padExt(String type) { return halfOf(type) + 2; }       // граница участка с дорожкой

    public static void openBuildMenu(ServerPlayer p) {
        StringBuilder sb = new StringBuilder();
        List<String> all = new ArrayList<>(List.of(Blueprint.TYPES));
        for (BuildingDef def : SimLifeRegistry.buildings()) all.add(def.id());
        for (String t : all) {
            Blueprint bp = Blueprint.generate(t, 0, 0, 64, 0, 1, 0);
            if (sb.length() > 0) sb.append(';');
            sb.append(t).append('|').append(bp.woodCost()).append('|').append(bp.stoneCost());
        }
        ServerPlayNetworking.send(p, new Net.OpenBuildMenu(sb.toString()));
    }

    public static void selectBuild(ServerPlayer p, String type) {
        SimData d = get(p.getUUID());
        if (!d.created || !knownType(type)) return;
        d.pending = type;
        p.sendSystemMessage(Component.translatable("message.simlife.build_selected",
                Ids.building(type)).withStyle(ChatFormatting.YELLOW));
    }

    /** ПКМ по блоку с инструментом: меню / постановка здания; Shift+ПКМ — отмена. */
    public static void useBuildTool(ServerPlayer p, SimData d, BlockPos hit) {
        if (p.isShiftKeyDown() && !d.pending.isEmpty()) {
            d.pending = "";
            p.sendSystemMessage(Component.translatable("message.simlife.build_cancel"));
            return;
        }
        if (d.pending.isEmpty()) {
            openBuildMenu(p);
            return;
        }
        placeSite(p, d, hit);
    }

    public static void cancelBuild(ServerPlayer p) {
        SimData d = get(p.getUUID());
        d.pending = "";
        p.sendSystemMessage(Component.translatable("message.simlife.build_cancel"));
    }

    /** "" — можно строить, иначе ключ причины. */
    private static String validateSite(Level level, SimData d, String type, int lx, int lz) {
        if (!d.hasHome) return "no_home";
        if (Math.max(Math.abs(d.homeX - lx), Math.abs(d.homeZ - lz)) > 100) return "too_far";
        if (Math.max(Math.abs(d.homeX - lx), Math.abs(d.homeZ - lz)) < 8) return "overlap";
        int need = 2 * padExt(type);
        for (int[] sp : d.spots)
            if (Math.max(Math.abs(sp[0] - lx), Math.abs(sp[1] - lz)) < need) return "overlap";
        int chk = checkSite(level, d, lx, lz, padExt(type), padExt(type) - 1);
        if (chk == 0) return "unloaded";
        if (chk == 2) return "terrain";
        return "";
    }

    private static Direction[] facingOf(ServerPlayer p, int[] out) {
        Direction dir = p.getDirection();
        out[0] = -dir.getStepX();                      // дверь смотрит на игрока
        out[1] = -dir.getStepZ();
        return null;
    }

    private static void placeSite(ServerPlayer p, SimData d, BlockPos hit) {
        Level level = p.level();
        String type = d.pending;
        if (level.dimension() != Level.OVERWORLD) return;
        if (d.sites.size() >= 4) {
            p.sendSystemMessage(Component.translatable("message.simlife.place_fail.limit").withStyle(ChatFormatting.RED));
            return;
        }
        if (type.equals("hall")) {
            boolean exists = d.hasHall;
            for (SimData.Site s : d.sites) if (s.type.equals("hall")) exists = true;
            if (exists) {
                p.sendSystemMessage(Component.translatable("message.simlife.place_fail.hall_exists").withStyle(ChatFormatting.RED));
                return;
            }
        }
        int lx = hit.getX(), lz = hit.getZ();
        String why = validateSite(level, d, type, lx, lz);
        if (!why.isEmpty()) {
            p.sendSystemMessage(Component.translatable("message.simlife.place_fail." + why).withStyle(ChatFormatting.RED));
            return;
        }
        int[] o = new int[2];
        facingOf(p, o);
        SimData.Site s = new SimData.Site();
        s.type = type;
        s.lx = lx; s.lz = lz; s.y = h(level, lx, lz);
        s.ox = o[0]; s.oz = o[1];
        s.variant = d.townBuildings + d.sites.size();
        s.total = Blueprint.generate(type, s.lx, s.lz, s.y, s.ox, s.oz, s.variant).blocks.size();
        d.sites.add(s);
        d.spots.add(new int[]{lx, lz});
        p.sendSystemMessage(Component.translatable("message.simlife.build_placed",
                Ids.building(type)).withStyle(ChatFormatting.GREEN));
        save();
    }

    /** «Призрак»: контур будущего здания частицами там, куда смотрит игрок (зелёный — можно, красный — нельзя). */
    private static void preview(MinecraftServer server, ServerPlayer p, SimData d) {
        HitResult hr = p.pick(40.0, 1.0f, false);
        if (!(hr instanceof BlockHitResult bhr) || hr.getType() != HitResult.Type.BLOCK) return;
        Level level = p.level();
        BlockPos bp = bhr.getBlockPos();
        int lx = bp.getX(), lz = bp.getZ();
        int y = h(level, lx, lz);
        boolean ok = validateSite(level, d, d.pending, lx, lz).isEmpty() && d.sites.size() < 4;
        int half = frontDist(d.pending);
        String particle = ok ? "minecraft:happy_villager" : "minecraft:angry_villager";
        String who = p.getUUID().toString();
        for (int i = -half; i <= half; i++) {
            for (int[] e : new int[][]{{i, -half}, {i, half}, {-half, i}, {half, i}}) {
                cmd(server, "particle " + particle + " " + (lx + e[0] + 0.5) + " " + (y + 0.3) + " " + (lz + e[1] + 0.5)
                        + " 0 0 0 0 1 force " + who);
            }
        }
        int[] o = new int[2];
        facingOf(p, o);
        cmd(server, "particle minecraft:end_rod " + (lx + o[0] * (half + 1) + 0.5) + " " + (y + 0.6) + " "
                + (lz + o[1] * (half + 1) + 0.5) + " 0 0 0 0 3 force " + who);
    }

    private static SimData.Citizen citizenByUuid(SimData d, String uuid) {
        for (SimData.Citizen c : d.citizens) if (c.uuid.equals(uuid)) return c;
        return null;
    }

    private static SimData.Site siteOf(SimData d, String uuid) {
        for (SimData.Site s : d.sites) if (s.worker.equals(uuid)) return s;
        return null;
    }

    private static boolean busyElsewhere(SimData d, String uuid, SimData.Site except) {
        for (SimData.Site s : d.sites) if (s != except && s.worker.equals(uuid)) return true;
        return false;
    }

    /** Исполнитель: свободный строитель, иначе безработный. Нет никого — хозяин строит сам, медленно. */
    private static void assignWorker(SimData d, SimData.Site s) {
        SimData.Citizen freeBuilder = null, freeIdle = null;
        for (SimData.Citizen c : d.citizens) {
            if (busyElsewhere(d, c.uuid, s)) continue;
            if ("builder".equals(c.job) && freeBuilder == null) freeBuilder = c;
            if (c.job.isEmpty() && freeIdle == null) freeIdle = c;
        }
        if (!s.worker.isEmpty()) {
            SimData.Citizen cur = citizenByUuid(d, s.worker);
            boolean valid = cur != null && (cur.job.isEmpty() || "builder".equals(cur.job));
            if (valid && !(cur.job.isEmpty() && freeBuilder != null)) return;     // строитель важнее безработного
            s.worker = "";
        }
        if (freeBuilder != null) s.worker = freeBuilder.uuid;
        else if (freeIdle != null) s.worker = freeIdle.uuid;
    }

    private static String buildInfo(SimData d) {
        if (d.sites.isEmpty()) return "";
        SimData.Site s = d.sites.get(0);
        int pct = s.total > 0 ? s.placed * 100 / s.total : 0;
        return s.type + "|" + pct + "|" + s.blocked;
    }

    /** Раз в секунду: исполнители кладут блоки по чертежу и тратят материалы со склада города. */
    private static void tickSites(MinecraftServer server, ServerPlayer p, SimData d) {
        if (d.sites.isEmpty() || !(p.level() instanceof ServerLevel sl) || sl.dimension() != Level.OVERWORLD) return;
        for (SimData.Site s : d.sites) assignWorker(d, s);

        Iterator<SimData.Site> it = d.sites.iterator();
        while (it.hasNext()) {
            SimData.Site s = it.next();
            if (p.distanceToSqr(s.lx, s.y, s.lz) > 96.0 * 96.0) continue;
            if (!sl.hasChunkAt(new BlockPos(s.lx, s.y, s.lz))) continue;

            int rate = 3;                                          // хозяин строит сам
            if (!s.worker.isEmpty()) {
                SimData.Citizen c = citizenByUuid(d, s.worker);
                Entity e = c == null ? null : sl.getEntity(UUID.fromString(c.uuid));
                if (c == null || e == null) continue;
                int half = frontDist(s.type);
                if (dist2(e.getX(), e.getZ(), s.lx + s.ox * half + 0.5, s.lz + s.oz * half + 0.5) > 25) continue;   // ещё идёт
                if ("builder".equals(c.job)) {
                    rate = 6 + c.level;
                    int prog = PROGRESS.merge(c.uuid, 1, Integer::sum);
                    if (prog >= 10) {
                        PROGRESS.put(c.uuid, 0);
                        c.xp++;
                        c.level = Math.min(10, 1 + c.xp / 8);
                    }
                }
                workFx(server, e);
            }
            boolean done = buildStep(server, d, s, rate);

            if (!s.blocked.isEmpty() && System.currentTimeMillis() - s.msgAt > 60000) {
                s.msgAt = System.currentTimeMillis();
                p.sendSystemMessage(Component.translatable("message.simlife.need_material",
                        Component.translatable("material.simlife." + s.blocked),
                        Ids.building(s.type)).withStyle(ChatFormatting.GOLD));
            }
            if (done) {
                it.remove();
                completeSite(server, p, sl, d, s);
            }
        }
    }

    /** Кладёт до rate блоков. Материалы: каждые 10 блоков дерева/камня списывается 1 ед. со склада. */
    private static boolean buildStep(MinecraftServer server, SimData d, SimData.Site s, int rate) {
        if (s.bp == null) s.bp = Blueprint.generate(s.type, s.lx, s.lz, s.y, s.ox, s.oz, s.variant);
        Blueprint bp = s.bp;
        if (!s.terraformed) {
            for (String c : bp.terraform) cmd(server, c);
            s.terraformed = true;
        }
        s.blocked = "";
        int n = 0;
        while (n < rate && s.placed < bp.blocks.size()) {
            Blueprint.Blk b = bp.blocks.get(s.placed);
            char m = b.y() < s.y ? 'f' : Blueprint.material(b.state());
            if (m == 'w') {
                if (s.woodUsed % 10 == 0) {
                    if (d.wood < 1) { s.blocked = "wood"; break; }
                    d.wood--;
                }
                s.woodUsed++;
            } else if (m == 's') {
                if (s.stoneUsed % 10 == 0) {
                    if (d.stone < 1) { s.blocked = "stone"; break; }
                    d.stone--;
                }
                s.stoneUsed++;
            }
            put(server, b.x(), b.y(), b.z(), b.state());
            s.placed++;
            n++;
        }
        return s.placed >= bp.blocks.size();
    }

    private static void spawnResident(MinecraftServer server, SimData d, SimData.Site s) {
        int f = frontDist(s.type);
        int hx = s.lx + s.ox * f, hz = s.lz + s.oz * f;
        String name = NAMES[Math.floorMod(d.townBuildings * 7 + s.lx, NAMES.length)];
        String skin = SKINS[Math.floorMod(d.townBuildings * 5 + s.lz, SKINS.length)];
        UUID cid = summonCitizen(server, hx, s.y, hz, name, "none", skin);
        SimData.Citizen cz = new SimData.Citizen();
        cz.uuid = cid.toString();
        cz.name = name;
        cz.hx = hx;
        cz.hz = hz;
        d.citizens.add(cz);
    }

    private static void completeSite(MinecraftServer server, ServerPlayer p, ServerLevel level, SimData d, SimData.Site s) {
        int px = -s.oz, pz = s.ox;
        int ext = padExt(s.type);
        for (int i = -ext; i <= ext; i++)
            for (int[] e : new int[][]{{i, -ext}, {i, ext}, {-ext, i}, {ext, i}}) pathAt(level, s.lx + e[0], s.lz + e[1], s.y);
        for (int k = frontDist(s.type); k <= ext; k++) pathAt(level, s.lx + s.ox * k, s.lz + s.oz * k, s.y);

        d.townBuildings++;
        switch (s.type) {
            case "hall" -> {
                d.hasHall = true;
                d.hallX = s.lx - s.ox * 2; d.hallY = s.y; d.hallZ = s.lz - s.oz * 2;
                d.hallFX = s.lx + s.ox * 5; d.hallFZ = s.lz + s.oz * 5;
                summonCitizen(server, s.lx, s.y, s.lz, "Clerk", "clerk", "steve");
                p.sendSystemMessage(Component.translatable("message.simlife.hall_built").withStyle(ChatFormatting.GOLD));
            }
            case "house", "stonehouse" -> spawnResident(server, d, s);
            default -> {
                if (s.type.indexOf(':') >= 0) {                       // здание из другого мода
                    BuildingDef def = SimLifeRegistry.building(s.type);
                    if (def != null && def.kind() == BuildingDef.Kind.HOUSE) {
                        spawnResident(server, d, s);
                    } else if (def != null && def.kind() == BuildingDef.Kind.WORKPLACE && def.profession() != null) {
                        for (SimData.Citizen c : d.citizens) {
                            if (c.job.isEmpty()) {
                                int f = frontDist(s.type);
                                assignJob(server, c, def.profession(), s.lx + s.ox * f, s.lz + s.oz * f);
                                break;
                            }
                        }
                    }
                } else {
                    for (SimData.Citizen c : d.citizens) {
                        if (c.job.isEmpty()) {
                            assignJob(server, c, s.type, s.lx + px * 3 + s.ox * 2, s.lz + pz * 3 + s.oz * 2);
                            break;
                        }
                    }
                }
            }
        }
        try {
            SimLifeEvents.BUILDING_COMPLETED.invoker().onCompleted(p, s.type, new BlockPos(s.lx, s.y, s.lz));
        } catch (Throwable t) {
            SimLife.LOGGER.error("SimLife API: ошибка в обработчике BUILDING_COMPLETED", t);
        }
        p.sendSystemMessage(Component.translatable("message.simlife.town_built",
                Ids.building(s.type), d.townName, d.townBuildings).withStyle(ChatFormatting.AQUA));
        save();
    }

    // ------------------------------------------------------------ стройка

    private static int h(Level level, int x, int z) {
        return level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
    }

    private static boolean natural(BlockState s) {
        return s.isAir() || s.is(BlockTags.REPLACEABLE) || s.is(BlockTags.LEAVES) || s.is(BlockTags.LOGS);
    }

    private static String face(int ox, int oz) {
        return ox == 1 ? "east" : ox == -1 ? "west" : oz == 1 ? "south" : "north";
    }

    private static void fill(MinecraftServer s, int x1, int y1, int z1, int x2, int y2, int z2, String block) {
        cmd(s, "fill " + x1 + " " + y1 + " " + z1 + " " + x2 + " " + y2 + " " + z2 + " " + block);
    }

    private static void put(MinecraftServer s, int x, int y, int z, String block) {
        cmd(s, "setblock " + x + " " + y + " " + z + " " + block);
    }

    /** Подходит ли участок: 0 — чанки не загружены, 1 — да, 2 — нет (склон, вода, чужие постройки). */
    private static int checkSite(Level level, SimData d, int lx, int lz, int ext, int nat) {
        int[][] pts = {{0, 0}, {-ext, -ext}, {ext, -ext}, {-ext, ext}, {ext, ext}, {0, -ext}, {0, ext}, {-ext, 0}, {ext, 0}};
        for (int[] o : pts)
            if (!level.hasChunkAt(new BlockPos(lx + o[0], d.homeY, lz + o[1]))) return 0;
        int base = h(level, lx, lz);
        if (Math.abs(base - d.homeY) > 8) return 2;
        for (int[] o : pts) {
            int x = lx + o[0], z = lz + o[1], hh = h(level, x, z);
            if (Math.abs(hh - base) > 2) return 2;
            if (!level.getBlockState(new BlockPos(x, hh - 1, z)).getFluidState().isEmpty()) return 2;
        }
        for (int x = lx - nat; x <= lx + nat; x++)
            for (int z = lz - nat; z <= lz + nat; z++)
                for (int y = base; y <= base + 5; y++)
                    if (!natural(level.getBlockState(new BlockPos(x, y, z)))) return 2;
        return 1;
    }

    /** type: house, lumber (лесоруб), farm (ферма), mine (шахта), builder (строитель). */
    private static int tryBuildLot(MinecraftServer server, Level level, SimData d, String type) {
        int[] cell = CELLS.get(d.townLot);
        int lx = d.homeX + cell[0] * SPACING;
        int lz = d.homeZ + cell[1] * SPACING;
        int chk = checkSite(level, d, lx, lz, 4, 3);
        if (chk != 1) return chk;
        int base = h(level, lx, lz);

        int dx = d.homeX - lx, dz = d.homeZ - lz;      // дверь — к центру города
        int ox = 0, oz = 0;
        if (Math.abs(dx) >= Math.abs(dz)) ox = Integer.signum(dx); else oz = Integer.signum(dz);
        int px = -oz, pz = ox;

        boolean house = type.equals("house");
        int style = switch (type) {
            case "lumber" -> 3;
            case "farm" -> 2;
            case "mine" -> 1;
            case "builder" -> 0;
            default -> Math.floorMod(cell[0] * 3 + cell[1] * 5 + d.townBuildings, 4);
        };
        int x0 = lx - 2, x1 = lx + 2, z0 = lz - 2, z1 = lz + 2, y = base;

        fill(server, x0, y, z0, x1, y + 6, z1, "minecraft:air");
        fill(server, x0, y - 4, z0, x1, y - 1, z1, "minecraft:cobblestone");
        fill(server, x0, y, z0, x1, y + 3, z1, "minecraft:" + WALL[style] + " hollow");
        for (int cx : new int[]{x0, x1})
            for (int cz : new int[]{z0, z1})
                fill(server, cx, y, cz, cx, y + 3, cz, "minecraft:" + CORNER[style]);
        fill(server, x0 - 1, y + 4, z0 - 1, x1 + 1, y + 4, z1 + 1, "minecraft:" + ROOF_SLAB[style]);
        fill(server, x0, y + 4, z0, x1, y + 4, z1, "minecraft:" + ROOF_FULL[style]);

        int doorX = lx + ox * 2, doorZ = lz + oz * 2;
        String f = face(ox, oz);
        put(server, doorX, y, doorZ, "minecraft:" + DOOR[style] + "[facing=" + f + ",half=lower,hinge=left]");
        put(server, doorX, y + 1, doorZ, "minecraft:" + DOOR[style] + "[facing=" + f + ",half=upper,hinge=left]");
        put(server, lx + px * 2, y + 1, lz + pz * 2, "minecraft:glass");
        put(server, lx - px * 2, y + 1, lz - pz * 2, "minecraft:glass");
        put(server, lx - ox * 2, y + 1, lz - oz * 2, "minecraft:glass");

        if (house) {
            String bedColor = BEDS[d.townBuildings % BEDS.length];
            String bf = face(-ox, -oz);
            put(server, lx - ox, y, lz - oz, "minecraft:" + bedColor + "_bed[facing=" + bf + ",part=head]");
            put(server, lx, y, lz, "minecraft:" + bedColor + "_bed[facing=" + bf + ",part=foot]");
        } else {
            String station = switch (type) {
                case "farm" -> "minecraft:composter";
                case "lumber" -> "minecraft:crafting_table";
                case "mine" -> "minecraft:blast_furnace[facing=" + f + "]";
                default -> "minecraft:stonecutter[facing=" + f + "]";
            };
            put(server, lx - ox, y, lz - oz, station);
        }
        put(server, lx + ox + px, y, lz + oz + pz, "minecraft:torch");

        // Пристройки: поля у фермы, штабель у остальных хижин
        if (type.equals("farm")) {
            for (int side = -1; side <= 1; side += 2) {
                for (int t = -2; t <= 2; t++) {
                    int fx = lx + px * 3 * side + ox * t, fz = lz + pz * 3 * side + oz * t;
                    if (t == 0) {
                        put(server, fx, y - 1, fz, "minecraft:water");
                    } else {
                        put(server, fx, y - 1, fz, "minecraft:farmland[moisture=7]");
                        put(server, fx, y, fz, "minecraft:wheat[age=7]");
                    }
                }
            }
        } else if (!house) {
            String pile = switch (type) {
                case "lumber" -> "minecraft:spruce_log";
                case "mine" -> "minecraft:cobblestone";
                default -> "minecraft:bricks";
            };
            fill(server, lx + px * 3 - ox, y, lz + pz * 3 - oz, lx + px * 3 + ox, y + 1, lz + pz * 3 + oz, pile);
        }

        for (int i = -4; i <= 4; i++)
            for (int[] e : new int[][]{{i, -4}, {i, 4}, {-4, i}, {4, i}}) pathAt(level, lx + e[0], lz + e[1], base);
        pathAt(level, lx + ox * 3, lz + oz * 3, base);

        d.spots.add(new int[]{lx, lz});

        int homeX = lx + ox * 3, homeZ = lz + oz * 3;
        if (house) {
            String name = NAMES[(d.townBuildings * 7 + d.townLot) % NAMES.length];
            String skin = SKINS[(d.townBuildings * 5 + d.townLot) % SKINS.length];
            UUID cid = summonCitizen(server, homeX, y, homeZ, name, "none", skin);
            SimData.Citizen cz = new SimData.Citizen();
            cz.uuid = cid.toString();
            cz.name = name;
            cz.hx = homeX;
            cz.hz = homeZ;
            d.citizens.add(cz);
        } else {
            for (SimData.Citizen c : d.citizens) {
                if (c.job.isEmpty()) {                     // первый безработный получает работу в этой хижине
                    assignJob(server, c, type, lx + px * 3 + ox * 2, lz + pz * 3 + oz * 2);
                    break;
                }
            }
        }
        return 1;
    }

    /** Ратуша: 7x7, камень, двойная дверь, колокол (сбор налогов) и кафедра, внутри — секретарь. */
    private static int tryBuildHall(MinecraftServer server, Level level, SimData d) {
        int[] cell = HALL_CELLS[d.hallTry];
        int lx = d.homeX + cell[0] * SPACING;
        int lz = d.homeZ + cell[1] * SPACING;
        int chk = checkSite(level, d, lx, lz, 5, 4);
        if (chk != 1) return chk;
        int base = h(level, lx, lz);

        int dx = d.homeX - lx, dz = d.homeZ - lz;
        int ox = 0, oz = 0;
        if (Math.abs(dx) >= Math.abs(dz)) ox = Integer.signum(dx); else oz = Integer.signum(dz);
        int px = -oz, pz = ox;

        int x0 = lx - 3, x1 = lx + 3, z0 = lz - 3, z1 = lz + 3, y = base;
        String f = face(ox, oz);

        fill(server, x0 - 1, y, z0 - 1, x1 + 1, y + 7, z1 + 1, "minecraft:air");
        fill(server, x0, y - 4, z0, x1, y - 1, z1, "minecraft:stone_bricks");
        fill(server, x0 + 1, y - 1, z0 + 1, x1 - 1, y - 1, z1 - 1, "minecraft:oak_planks");
        fill(server, x0, y, z0, x1, y + 4, z1, "minecraft:stone_bricks hollow");
        for (int cx : new int[]{x0, x1})
            for (int cz : new int[]{z0, z1})
                fill(server, cx, y, cz, cx, y + 4, cz, "minecraft:oak_log");
        fill(server, x0 - 1, y + 5, z0 - 1, x1 + 1, y + 5, z1 + 1, "minecraft:stone_brick_slab");
        fill(server, x0, y + 5, z0, x1, y + 5, z1, "minecraft:stone_bricks");
        fill(server, x0 + 1, y + 6, z0 + 1, x1 - 1, y + 6, z1 - 1, "minecraft:stone_brick_slab");

        // двойная дверь
        int doorX = lx + ox * 3, doorZ = lz + oz * 3;
        for (int k = 0; k < 2; k++) {
            int ddx = doorX + px * k, ddz = doorZ + pz * k;
            String hinge = k == 0 ? "left" : "right";
            put(server, ddx, y, ddz, "minecraft:oak_door[facing=" + f + ",half=lower,hinge=" + hinge + "]");
            put(server, ddx, y + 1, ddz, "minecraft:oak_door[facing=" + f + ",half=upper,hinge=" + hinge + "]");
        }
        // окна
        for (int t : new int[]{-1, 1}) {
            fill(server, lx + px * 3 + ox * t, y + 1, lz + pz * 3 + oz * t, lx + px * 3 + ox * t, y + 2, lz + pz * 3 + oz * t, "minecraft:glass");
            fill(server, lx - px * 3 + ox * t, y + 1, lz - pz * 3 + oz * t, lx - px * 3 + ox * t, y + 2, lz - pz * 3 + oz * t, "minecraft:glass");
            fill(server, lx - ox * 3 + px * t, y + 1, lz - oz * 3 + pz * t, lx - ox * 3 + px * t, y + 2, lz - oz * 3 + pz * t, "minecraft:glass");
        }
        // колокол и кафедра у задней стены, факелы по углам
        int bx = lx - ox * 2, bz = lz - oz * 2;
        put(server, bx, y, bz, "minecraft:bell[attachment=floor,facing=" + f + "]");
        put(server, bx + px, y, bz + pz, "minecraft:lectern[facing=" + f + "]");
        for (int cx : new int[]{x0 + 1, x1 - 1})
            for (int cz : new int[]{z0 + 1, z1 - 1})
                put(server, cx, y, cz, "minecraft:torch");

        for (int i = -5; i <= 5; i++)
            for (int[] e : new int[][]{{i, -5}, {i, 5}, {-5, i}, {5, i}}) pathAt(level, lx + e[0], lz + e[1], base);
        for (int k = 4; k <= 5; k++) pathAt(level, lx + ox * k, lz + oz * k, base);

        d.hasHall = true;
        d.hallX = bx; d.hallY = y; d.hallZ = bz;
        d.hallFX = lx + ox * 5; d.hallFZ = lz + oz * 5;

        summonCitizen(server, lx, y, lz, "Clerk", "clerk", "steve");
        return 1;
    }

    /** Житель-«игрок»: манекен с кожей, именем и подписью профессии. UUID задаём сами, чтобы потом им управлять. */
    private static UUID summonCitizen(MinecraftServer server, int x, int y, int z, String name, String job, String skin) {
        UUID id = UUID.randomUUID();
        long m = id.getMostSignificantBits(), l = id.getLeastSignificantBits();
        String uuidNbt = "[I;" + (int) (m >> 32) + "," + (int) m + "," + (int) (l >> 32) + "," + (int) l + "]";
        cmd(server, "summon minecraft:mannequin " + x + ".5 " + y + " " + z + ".5 {UUID:" + uuidNbt
                + ",CustomName:\"" + name + "\",CustomNameVisible:1b,Invulnerable:1b,immovable:1b,Tags:[\"simlife\"],"
                + "description:{translate:\"profession.simlife." + job + "\",color:\"gray\"},"
                + "profile:{model:\"wide\",texture:\"minecraft:entity/player/wide/" + skin + "\"}}");
        return id;
    }

    private static void pathAt(Level level, int x, int z, int base) {
        int gy = h(level, x, z) - 1;
        if (Math.abs(gy - (base - 1)) > 2) return;
        BlockPos pos = new BlockPos(x, gy, z);
        if (level.getBlockState(pos).is(BlockTags.DIRT)) {
            String road = Decor.road();                              // дорога: ванильная тропинка или блок из мода
            MinecraftServer srv = level.getServer();
            if (road.equals("minecraft:dirt_path") || srv == null) level.setBlock(pos, Blocks.DIRT_PATH.defaultBlockState(), 3);
            else put(srv, x, gy, z, road);
        }
    }
}
