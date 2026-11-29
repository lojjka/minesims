package dev.simlife;

import dev.simlife.api.BuildingBuilder;
import dev.simlife.api.BuildingDef;
import dev.simlife.api.Material;
import dev.simlife.api.SimLifeRegistry;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Чертёж здания: список блоков в порядке стройки (снизу вверх) и «земляные работы» (расчистка и фундамент).
 * Строится один раз по параметрам, поэтому не нужно хранить сам чертёж — только параметры площадки.
 */
public final class Blueprint {
    public record Blk(int x, int y, int z, String state) {}

    public static final String[] TYPES = {"house", "stonehouse", "farm", "lumber", "mine", "builder", "hall"};

    private static final String[] BEDS = {"red", "blue", "green", "yellow", "purple", "orange", "pink", "cyan"};
    private static final String[] WALL = {"oak_planks", "stone_bricks", "birch_planks", "spruce_log"};
    private static final String[] CORNER = {"oak_log", "cobblestone", "oak_log", "stripped_spruce_log"};
    private static final String[] ROOF_SLAB = {"spruce_slab", "stone_brick_slab", "dark_oak_slab", "oak_slab"};
    private static final String[] ROOF_FULL = {"spruce_planks", "stone_bricks", "dark_oak_planks", "oak_planks"};
    private static final String[] DOOR = {"oak_door", "spruce_door", "birch_door", "dark_oak_door"};

    public final List<Blk> blocks = new ArrayList<>();
    public final List<String> terraform = new ArrayList<>();
    public int woodBlocks, stoneBlocks;
    private int baseY;
    private final Map<Long, Blk> map = new LinkedHashMap<>();

    public int woodCost() { return (woodBlocks + 9) / 10; }
    public int stoneCost() { return (stoneBlocks + 9) / 10; }

    /** 'w' — дерево, 's' — камень, 'f' — бесплатно (стекло, факелы, земляные работы). */
    public static char material(String state) {
        String s = state.startsWith("minecraft:") ? state.substring(10) : state;
        int br = s.indexOf('[');
        if (br >= 0) s = s.substring(0, br);
        Material rule = SimLifeRegistry.materialOf(s.indexOf(':') >= 0 ? s : "minecraft:" + s);   // правила модов
        if (rule != null) return rule.code;
        if (s.contains("stone") || s.contains("cobble") || s.contains("brick") || s.contains("furnace") || s.equals("bell")) return 's';
        if (s.contains("planks") || s.contains("log") || s.contains("door") || s.contains("bed")
                || s.equals("crafting_table") || s.equals("composter") || s.contains("slab") || s.equals("lectern")) return 'w';
        return 'f';
    }

    private static String face(int ox, int oz) {
        return ox == 1 ? "east" : ox == -1 ? "west" : oz == 1 ? "south" : "north";
    }

    private static long pack(int x, int y, int z) {
        return ((long) (x & 0x3FFFFFF) << 38) | ((long) (z & 0x3FFFFFF) << 12) | (y & 0xFFF);
    }

    public void set(int x, int y, int z, String state) {
        map.put(pack(x, y, z), new Blk(x, y, z, state));
    }

    public void box(int x1, int y1, int z1, int x2, int y2, int z2, String state) {
        for (int y = y1; y <= y2; y++)
            for (int x = x1; x <= x2; x++)
                for (int z = z1; z <= z2; z++) set(x, y, z, state);
    }

    public void ring(int x0, int x1, int z0, int z1, int y1, int y2, String state) {
        for (int y = y1; y <= y2; y++)
            for (int x = x0; x <= x1; x++)
                for (int z = z0; z <= z1; z++)
                    if (x == x0 || x == x1 || z == z0 || z == z1) set(x, y, z, state);
    }

    public void terraformCommand(String command) {
        terraform.add(command);
    }

    private void fillCmd(int x1, int y1, int z1, int x2, int y2, int z2, String block) {
        terraform.add("fill " + x1 + " " + y1 + " " + z1 + " " + x2 + " " + y2 + " " + z2 + " " + block);
    }

    /** (lx, lz) — центр, y — уровень пола, (ox, oz) — куда смотрит дверь. */
    public static Blueprint generate(String type, int lx, int lz, int y, int ox, int oz, int variant) {
        Blueprint bp = new Blueprint();
        bp.baseY = y;
        if (type.indexOf(':') >= 0) {                                  // здание из другого мода
            BuildingDef def = SimLifeRegistry.building(type);
            if (def != null) {
                try {
                    def.generator().build(new BuildingBuilder(bp, lx, lz, y, ox, oz, variant, def.half()));
                } catch (Throwable t) {
                    SimLife.LOGGER.error("SimLife API: ошибка в чертеже {}", type, t);
                }
            }
        } else if (type.equals("hall")) bp.hall(lx, lz, y, ox, oz);
        else bp.lot(type, lx, lz, y, ox, oz, variant);
        bp.blocks.addAll(bp.map.values());
        bp.blocks.sort(Comparator.comparingInt(Blk::y));          // стабильная сортировка: слой за слоем
        for (Blk b : bp.blocks) {
            if (b.y() < y) continue;
            char m = material(b.state());
            if (m == 'w') bp.woodBlocks++;
            else if (m == 's') bp.stoneBlocks++;
        }
        return bp;
    }

    private void lot(String type, int lx, int lz, int y, int ox, int oz, int variant) {
        int px = -oz, pz = ox;
        int style = switch (type) {
            case "stonehouse" -> 1;
            case "farm" -> 2;
            case "lumber" -> 3;
            default -> 0;
        };
        boolean house = type.equals("house") || type.equals("stonehouse");
        int x0 = lx - 2, x1 = lx + 2, z0 = lz - 2, z1 = lz + 2;

        fillCmd(x0 - 1, y, z0 - 1, x1 + 1, y + 7, z1 + 1, "minecraft:air");
        fillCmd(x0, y - 4, z0, x1, y - 1, z1, "minecraft:cobblestone");

        ring(x0, x1, z0, z1, y, y + 2, "minecraft:" + WALL[style]);
        for (int cx : new int[]{x0, x1})
            for (int cz : new int[]{z0, z1}) box(cx, y, cz, cx, y + 2, cz, "minecraft:" + CORNER[style]);
        box(x0, y + 3, z0, x1, y + 3, z1, "minecraft:" + ROOF_FULL[style]);
        box(x0 - 1, y + 4, z0 - 1, x1 + 1, y + 4, z1 + 1, "minecraft:" + ROOF_SLAB[style]);

        int doorX = lx + ox * 2, doorZ = lz + oz * 2;
        String f = face(ox, oz);
        set(doorX, y, doorZ, Decor.door("minecraft:" + DOOR[style]) + "[facing=" + f + ",half=lower,hinge=left]");
        set(doorX, y + 1, doorZ, Decor.door("minecraft:" + DOOR[style]) + "[facing=" + f + ",half=upper,hinge=left]");
        set(lx + px * 2, y + 1, lz + pz * 2, Decor.window());
        set(lx - px * 2, y + 1, lz - pz * 2, Decor.window());
        set(lx - ox * 2, y + 1, lz - oz * 2, Decor.window());

        if (!Decor.carpet().isEmpty()) box(lx - 1, y, lz - 1, lx + 1, y, lz + 1, Decor.carpet());     // ковёр на полу
        if (house) {
            String bed = BEDS[Math.floorMod(variant, BEDS.length)];
            String bf = face(-ox, -oz);
            set(lx - ox, y, lz - oz, "minecraft:" + bed + "_bed[facing=" + bf + ",part=head]");
            set(lx, y, lz, "minecraft:" + bed + "_bed[facing=" + bf + ",part=foot]");
        } else {
            String station = switch (type) {
                case "farm" -> "minecraft:composter";
                case "lumber" -> "minecraft:crafting_table";
                case "mine" -> "minecraft:blast_furnace[facing=" + f + "]";
                default -> "minecraft:stonecutter[facing=" + f + "]";
            };
            set(lx - ox, y, lz - oz, station);
        }
        set(lx + ox + px, y, lz + oz + pz, Decor.light());

        if (type.equals("farm")) {
            for (int side = -1; side <= 1; side += 2) {
                for (int t = -2; t <= 2; t++) {
                    int fx = lx + px * 3 * side + ox * t, fz = lz + pz * 3 * side + oz * t;
                    if (t == 0) {
                        set(fx, y - 1, fz, "minecraft:water");
                    } else {
                        set(fx, y - 1, fz, "minecraft:farmland[moisture=7]");
                        set(fx, y, fz, "minecraft:wheat[age=7]");
                    }
                }
            }
        } else if (!house) {
            String pile = switch (type) {
                case "lumber" -> "minecraft:spruce_log";
                case "mine" -> "minecraft:cobblestone";
                default -> "minecraft:bricks";
            };
            box(lx + px * 3 - ox, y, lz + pz * 3 - oz, lx + px * 3 + ox, y + 1, lz + pz * 3 + oz, pile);
        }
    }

    private void hall(int lx, int lz, int y, int ox, int oz) {
        int px = -oz, pz = ox;
        int x0 = lx - 3, x1 = lx + 3, z0 = lz - 3, z1 = lz + 3;
        String f = face(ox, oz);

        fillCmd(x0 - 1, y, z0 - 1, x1 + 1, y + 8, z1 + 1, "minecraft:air");
        fillCmd(x0, y - 4, z0, x1, y - 1, z1, "minecraft:stone_bricks");
        fillCmd(x0 + 1, y - 1, z0 + 1, x1 - 1, y - 1, z1 - 1, "minecraft:oak_planks");

        ring(x0, x1, z0, z1, y, y + 3, "minecraft:stone_bricks");
        for (int cx : new int[]{x0, x1})
            for (int cz : new int[]{z0, z1}) box(cx, y, cz, cx, y + 3, cz, "minecraft:oak_log");
        box(x0, y + 4, z0, x1, y + 4, z1, "minecraft:stone_bricks");
        box(x0 - 1, y + 5, z0 - 1, x1 + 1, y + 5, z1 + 1, "minecraft:stone_brick_slab");
        box(x0 + 1, y + 6, z0 + 1, x1 - 1, y + 6, z1 - 1, "minecraft:stone_brick_slab");

        int doorX = lx + ox * 3, doorZ = lz + oz * 3;
        for (int k = 0; k < 2; k++) {
            String hinge = k == 0 ? "left" : "right";
            set(doorX + px * k, y, doorZ + pz * k, Decor.door("minecraft:oak_door") + "[facing=" + f + ",half=lower,hinge=" + hinge + "]");
            set(doorX + px * k, y + 1, doorZ + pz * k, Decor.door("minecraft:oak_door") + "[facing=" + f + ",half=upper,hinge=" + hinge + "]");
        }
        for (int t : new int[]{-1, 1}) {
            box(lx + px * 3 + ox * t, y + 1, lz + pz * 3 + oz * t, lx + px * 3 + ox * t, y + 2, lz + pz * 3 + oz * t, Decor.window());
            box(lx - px * 3 + ox * t, y + 1, lz - pz * 3 + oz * t, lx - px * 3 + ox * t, y + 2, lz - pz * 3 + oz * t, Decor.window());
            box(lx - ox * 3 + px * t, y + 1, lz - oz * 3 + pz * t, lx - ox * 3 + px * t, y + 2, lz - oz * 3 + pz * t, Decor.window());
        }
        if (!Decor.carpet().isEmpty()) box(x0 + 1, y, z0 + 1, x1 - 1, y, z1 - 1, Decor.carpet());
        int bx = lx - ox * 2, bz = lz - oz * 2;
        set(bx, y, bz, "minecraft:bell[attachment=floor,facing=" + f + "]");
        set(bx + px, y, bz + pz, "minecraft:lectern[facing=" + f + "]");
        for (int cx : new int[]{x0 + 1, x1 - 1})
            for (int cz : new int[]{z0 + 1, z1 - 1}) set(cx, y, cz, Decor.light());
    }
}
