package dev.simlife.api;

/**
 * Профессия.
 *
 * @param id   "мод:название"; подпись берётся из lang-ключа profession.<мод>.<название>
 * @param tool предмет в руке, например "minecraft:iron_pickaxe" (null = кирпичи)
 * @param work действие за рабочий цикл
 */
public record ProfessionDef(String id, String tool, ProfessionWork work) {}
