package dev.simlife.api;

import net.minecraft.server.level.ServerPlayer;

/** Доступ к городу игрока для профессий: склад, казна, жители. Значения ограничены 0..999. */
public interface TownView {
    ServerPlayer owner();
    int wood();
    int stone();
    int food();
    int treasury();
    int citizens();
    int happiness();
    void addWood(int n);
    void addStone(int n);
    void addFood(int n);
    void addTreasury(int n);
}
