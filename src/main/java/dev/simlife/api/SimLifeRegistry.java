package dev.simlife.api;

import dev.simlife.SimLife;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/** Реестр, в который моды добавляют здания, профессии и правила материалов. */
public final class SimLifeRegistry {
    public static final SimLifeRegistry INSTANCE = new SimLifeRegistry();
    private static final Pattern ID = Pattern.compile("[a-z0-9_.-]+:[a-z0-9_./-]+");

    private final Map<String, BuildingDef> buildings = new LinkedHashMap<>();
    private final Map<String, ProfessionDef> professions = new LinkedHashMap<>();
    private final List<Object[]> materialRules = new ArrayList<>();

    private SimLifeRegistry() {}

    /** Добавить здание. */
    public void registerBuilding(BuildingDef def) {
        if (def == null || def.id() == null || !ID.matcher(def.id()).matches()) {
            SimLife.LOGGER.error("SimLife API: неверный id здания: {}", def == null ? null : def.id());
            return;
        }
        if (def.generator() == null || def.half() < 1 || def.half() > 6) {
            SimLife.LOGGER.error("SimLife API: здание {} без чертежа или с half вне 1..6", def.id());
            return;
        }
        if (buildings.putIfAbsent(def.id(), def) != null) {
            SimLife.LOGGER.warn("SimLife API: здание {} уже зарегистрировано", def.id());
        }
    }

    /** Добавить профессию. */
    public void registerProfession(ProfessionDef def) {
        if (def == null || def.id() == null || !ID.matcher(def.id()).matches() || def.work() == null) {
            SimLife.LOGGER.error("SimLife API: неверная профессия: {}", def == null ? null : def.id());
            return;
        }
        if (professions.putIfAbsent(def.id(), def) != null) {
            SimLife.LOGGER.warn("SimLife API: профессия {} уже зарегистрирована", def.id());
        }
    }

    /**
     * Правило материала для блоков чужих модов: любой id блока, начинающийся с prefix
     * (например "create:" или "mymod:marble_"), считается деревом, камнем или бесплатным.
     * Блоки без правила определяются по названию (planks, log, stone, brick...), иначе бесплатны.
     */
    public void registerMaterial(String prefix, Material material) {
        if (prefix == null || prefix.isEmpty() || material == null) return;
        materialRules.add(new Object[]{prefix, material});
    }

    public static BuildingDef building(String id) { return INSTANCE.buildings.get(id); }

    public static ProfessionDef profession(String id) { return INSTANCE.professions.get(id); }

    public static Collection<BuildingDef> buildings() { return Collections.unmodifiableCollection(INSTANCE.buildings.values()); }

    /** Материал по правилам модов или null, если правила нет. blockId — "мод:блок" без свойств. */
    public static Material materialOf(String blockId) {
        for (Object[] r : INSTANCE.materialRules) {
            if (blockId.startsWith((String) r[0])) return (Material) r[1];
        }
        return null;
    }
}
