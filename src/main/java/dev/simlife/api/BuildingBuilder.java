package dev.simlife.api;

import dev.simlife.Blueprint;

/**
 * Локальные координаты здания:
 * u — вправо (если смотреть из здания на дверь), v — наружу к двери (0 = центр, half = стена с дверью),
 * h — высота над полом (0 = уровень пола, под ним фундамент).
 * Поворот под направление игрока делается автоматически.
 */
public final class BuildingBuilder {
    private final Blueprint bp;
    private final int lx, lz, y, ox, oz, px, pz, half;
    public final int variant;

    public BuildingBuilder(Blueprint bp, int lx, int lz, int y, int ox, int oz, int variant, int half) {
        this.bp = bp; this.lx = lx; this.lz = lz; this.y = y;
        this.ox = ox; this.oz = oz; this.px = -oz; this.pz = ox;
        this.variant = variant; this.half = half;
    }

    public int half() { return half; }

    /** Куда смотрит дверь снаружи: "north", "south", "east", "west" (для свойства facing). */
    public String facing() { return name(ox, oz); }

    /** Противоположное направление (внутрь здания). */
    public String facingInward() { return name(-ox, -oz); }

    private static String name(int dx, int dz) {
        return dx == 1 ? "east" : dx == -1 ? "west" : dz == 1 ? "south" : "north";
    }

    private int wx(int u, int v) { return lx + ox * v + px * u; }
    private int wz(int u, int v) { return lz + oz * v + pz * u; }

    /** Один блок; state вроде "minecraft:oak_planks" или "mymod:marble[axis=y]". */
    public void set(int u, int v, int h, String state) {
        bp.set(wx(u, v), y + h, wz(u, v), state);
    }

    /** Сплошной параллелепипед. */
    public void box(int u1, int v1, int h1, int u2, int v2, int h2, String state) {
        int xa = wx(u1, v1), xb = wx(u2, v2), za = wz(u1, v1), zb = wz(u2, v2);
        bp.box(Math.min(xa, xb), y + h1, Math.min(za, zb), Math.max(xa, xb), y + h2, Math.max(za, zb), state);
    }

    /** Стены: только внешний контур прямоугольника по высоте от h1 до h2. */
    public void ring(int u1, int v1, int u2, int v2, int h1, int h2, String state) {
        int xa = wx(u1, v1), xb = wx(u2, v2), za = wz(u1, v1), zb = wz(u2, v2);
        bp.ring(Math.min(xa, xb), Math.max(xa, xb), Math.min(za, zb), Math.max(za, zb), y + h1, y + h2, state);
    }

    /** Двойная дверь шириной 1 в стене v = half по центру. baseId — например "minecraft:oak_door". */
    public void door(String baseId) {
        set(0, half, 0, baseId + "[facing=" + facing() + ",half=lower,hinge=left]");
        set(0, half, 1, baseId + "[facing=" + facing() + ",half=upper,hinge=left]");
    }

    /** Земляные работы: расчистка до clearHeight над полом и фундамент (4 блока вглубь). Вызывайте один раз. */
    public void terraform(int clearHeight, String foundationBlock) {
        bp.terraformCommand("fill " + (lx - half - 1) + " " + y + " " + (lz - half - 1) + " "
                + (lx + half + 1) + " " + (y + clearHeight) + " " + (lz + half + 1) + " minecraft:air");
        bp.terraformCommand("fill " + (lx - half) + " " + (y - 4) + " " + (lz - half) + " "
                + (lx + half) + " " + (y - 1) + " " + (lz + half) + " " + foundationBlock);
    }
}
