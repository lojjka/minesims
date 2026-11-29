package dev.simlife.api;

/** Рисует здание в локальных координатах (см. {@link BuildingBuilder}). */
@FunctionalInterface
public interface BuildingGenerator {
    void build(BuildingBuilder b);
}
