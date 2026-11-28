package dev.simlife;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.util.Mth;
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
        if (!p.isCreative() && !p.isSpectator() && p.isAlive()) simulate(server, p, d);
        if (p.isAlive()) {
            growTown(server, p, d);
            economy(d);
            if (++d.moveTimer >= 12) {
                d.moveTimer = 0;
                moveCitizens(p.level(), d);
            }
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
                d.townName, d.townBuildings, d.treasury, d.title(), d.taxRate));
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
        ServerPlayNetworking.send(p, new Net.OpenDialogue(target.getId(), target.getType().getDescriptionId(), custom, rel));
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
        d.hasHall = false; d.hallFailed = false; d.hallTry = 0; d.spots.clear(); d.citizens.clear(); d.titleSeen = -1;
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

    private static boolean needHall(SimData d) {
        return d.townBuildings >= 3 && !d.hasHall && !d.hallFailed;
    }

    private static void growTown(MinecraftServer server, ServerPlayer p, SimData d) {
        if (!d.hasHome) return;
        Level level = p.level();
        if (level.dimension() != Level.OVERWORLD) return;
        BlockPos home = new BlockPos(d.homeX, d.homeY, d.homeZ);
        if (p.blockPosition().distSqr(home) > 64.0 * 64.0) return;     // строим, только пока хозяин рядом
        if (d.townTimer > 0) { d.townTimer--; return; }

        // Ратуша появляется, когда в городе уже три дома
        if (needHall(d)) {
            for (int a = 0; a < HALL_CELLS.length && needHall(d); a++) {
                int res = tryBuildHall(server, level, d);
                if (res == 0) return;
                if (res == 1) {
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
        for (int attempt = 0; attempt < 12 && d.townLot < CELLS.size(); attempt++) {
            int res = tryBuildLot(server, level, d);
            if (res == 0) return;                 // чанки не загружены — подождём
            d.townLot++;
            if (res == 1) {
                d.townBuildings++;
                int interval = d.mood() >= 60 ? 120 : 240;
                if (d.taxRate >= 3) interval = interval * 3 / 2;   // высокие налоги тормозят рост
                d.townTimer = interval;
                p.sendSystemMessage(Component.translatable("message.simlife.town_grow", d.townName, d.townBuildings)
                        .withStyle(ChatFormatting.AQUA));
                save();
                return;
            }
        }
    }

    // ------------------------------------------------- налоги, титул, жители

    private static void economy(SimData d) {
        if (!d.hasHome || d.townBuildings == 0) return;
        if (++d.taxTimer < 60) return;
        d.taxTimer = 0;
        int income = d.townBuildings * d.taxRate;
        if (d.mood() < 30) income /= 2;               // несчастный мэр — меньше налогов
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

    /** Цели прогулок: UUID жителя -> {x, z}. Шаги делает tickWalkers каждый тик. */
    private static final Map<UUID, double[]> WALK = new HashMap<>();

    /** Раз в несколько секунд жители выбирают, куда идти: днём — на площадь, в гости или домой, ночью — домой. */
    private static void moveCitizens(Level level, SimData d) {
        if (!d.hasHome || d.citizens.isEmpty() || !(level instanceof ServerLevel sl)) return;
        boolean day = sl.isBrightOutside();
        Random r = new Random();
        for (SimData.Citizen c : d.citizens) {
            UUID id = UUID.fromString(c.uuid);
            if (WALK.containsKey(id) || r.nextInt(3) != 0) continue;
            int tx = c.hx, tz = c.hz;
            if (day) {
                int roll = r.nextInt(3);
                if (roll == 0 && d.hasHall) {
                    tx = d.hallFX + r.nextInt(5) - 2;
                    tz = d.hallFZ + r.nextInt(5) - 2;
                } else if (roll == 1 && !d.spots.isEmpty()) {
                    int[] s = d.spots.get(r.nextInt(d.spots.size()));
                    tx = s[0] + (r.nextBoolean() ? 4 : -4);
                    tz = s[1] + r.nextInt(9) - 4;
                }
            }
            WALK.put(id, new double[]{tx + 0.5, tz + 0.5});
        }
    }

    /** Двигаем манекенов к цели маленькими шагами по земле. Упёрлись в стену или обрыв — останавливаемся. */
    private static void tickWalkers(MinecraftServer server) {
        if (WALK.isEmpty()) return;
        ServerLevel sl = server.overworld();
        Iterator<Map.Entry<UUID, double[]>> it = WALK.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<UUID, double[]> e = it.next();
            Entity m = sl.getEntity(e.getKey());
            if (m == null || !m.isAlive()) { it.remove(); continue; }
            double dx = e.getValue()[0] - m.getX();
            double dz = e.getValue()[1] - m.getZ();
            double dist = Math.sqrt(dx * dx + dz * dz);
            if (dist < 0.25) { it.remove(); continue; }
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

    private static int tryBuildLot(MinecraftServer server, Level level, SimData d) {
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

        int style = Math.floorMod(cell[0] * 3 + cell[1] * 5 + d.townBuildings, 4);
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

        String bedColor = BEDS[d.townBuildings % BEDS.length];
        String bf = face(-ox, -oz);
        put(server, lx - ox, y, lz - oz, "minecraft:" + bedColor + "_bed[facing=" + bf + ",part=head]");
        put(server, lx, y, lz, "minecraft:" + bedColor + "_bed[facing=" + bf + ",part=foot]");
        put(server, lx + ox + px, y, lz + oz + pz, "minecraft:torch");

        if (style == 2) {                              // ферма: грядка с водой сбоку от дома
            for (int t = -2; t <= 2; t++) {
                int fx = lx + px * 3 + ox * t, fz = lz + pz * 3 + oz * t;
                if (t == 0) {
                    put(server, fx, y - 1, fz, "minecraft:water");
                } else {
                    put(server, fx, y - 1, fz, "minecraft:farmland[moisture=7]");
                    put(server, fx, y, fz, "minecraft:wheat[age=7]");
                }
            }
        }

        for (int i = -4; i <= 4; i++)
            for (int[] e : new int[][]{{i, -4}, {i, 4}, {-4, i}, {4, i}}) pathAt(level, lx + e[0], lz + e[1], base);
        pathAt(level, lx + ox * 3, lz + oz * 3, base);

        d.spots.add(new int[]{lx, lz});

        String name = NAMES[(d.townBuildings * 7 + d.townLot) % NAMES.length];
        String job = JOBS[(d.townBuildings + d.townLot) % JOBS.length];
        String skin = SKINS[(d.townBuildings * 5 + d.townLot) % SKINS.length];
        UUID cid = summonCitizen(server, lx + ox * 3, y, lz + oz * 3, name, job, skin);
        SimData.Citizen cz = new SimData.Citizen();
        cz.uuid = cid.toString();
        cz.hx = lx + ox * 3;
        cz.hz = lz + oz * 3;
        d.citizens.add(cz);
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
            level.setBlock(pos, Blocks.DIRT_PATH.defaultBlockState(), 3);
        }
    }
}
