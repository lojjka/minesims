package dev.simlife.api;

/**
 * Здание, которое игрок сможет выбрать в меню строительства.
 *
 * @param id         "мод:название" (строчные буквы, цифры, _ . - /)
 * @param kind       HOUSE — по готовности появляется новый житель; WORKPLACE — даёт работу безработному;
 *                   DECOR — просто украшение
 * @param half       половина стороны основания: 2 = 5x5, 3 = 7x7 (от 1 до 6)
 * @param profession id профессии для WORKPLACE (своей или встроенной: farm, lumber, mine, builder), иначе null
 * @param generator  чертёж
 *
 * Название берётся из lang-ключа building.<мод>.<название> (для "mymod:smithy" это building.mymod.smithy).
 */
public record BuildingDef(String id, Kind kind, int half, String profession, BuildingGenerator generator) {
    public enum Kind { HOUSE, WORKPLACE, DECOR }

    public static BuildingDef house(String id, int half, BuildingGenerator g) {
        return new BuildingDef(id, Kind.HOUSE, half, null, g);
    }

    public static BuildingDef workplace(String id, int half, String professionId, BuildingGenerator g) {
        return new BuildingDef(id, Kind.WORKPLACE, half, professionId, g);
    }

    public static BuildingDef decor(String id, int half, BuildingGenerator g) {
        return new BuildingDef(id, Kind.DECOR, half, null, g);
    }
}
