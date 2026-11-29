package dev.simlife;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;

import java.io.Reader;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Оформление домов блоками из других модов (Macaw's Windows / Roads / Doors / Carpets и т.п.).
 * Для каждого «слота» в config/simlife/decor.json задан список кандидатов: берётся первый блок, который
 * реально есть в игре. Нет ни одного — используется ванильный блок, так что чужие моды не обязательны.
 */
public final class Decor {
    private Decor() {}

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final String[] SLOTS = {"window", "light", "road", "carpet", "door"};
    private static final Map<String, List<String>> DEFAULTS = new LinkedHashMap<>();
    private static final Map<String, List<String>> CONFIG = new HashMap<>();
    private static final Map<String, String> CACHE = new HashMap<>();

    static {
        // id чужих модов — предположения; настоящие id смотрите в JEI (F3+H показывает id в подсказке)
        DEFAULTS.put("window", List.of("mcwwindows:oak_window", "minecraft:glass"));
        DEFAULTS.put("light", List.of("minecraft:torch"));
        DEFAULTS.put("road", List.of("mcwroads:asphalt", "minecraft:dirt_path"));
        DEFAULTS.put("carpet", List.of());
        DEFAULTS.put("door", List.of());
    }

    private static String fallback(String slot) {
        return switch (slot) {
            case "window" -> "minecraft:glass";
            case "light" -> "minecraft:torch";
            case "road" -> "minecraft:dirt_path";
            default -> "";                       // carpet, door: по умолчанию не используются
        };
    }

    public static void reload() {
        CONFIG.clear();
        CACHE.clear();
        JsonObject root = new JsonObject();
        Path file = FabricLoader.getInstance().getConfigDir().resolve("simlife").resolve("decor.json");
        try {
            if (Files.exists(file)) {
                try (Reader r = Files.newBufferedReader(file)) {
                    root = JsonParser.parseReader(r).getAsJsonObject();
                }
            } else {
                Files.createDirectories(file.getParent());
                JsonObject def = new JsonObject();
                def.addProperty("_help", "Для каждого слота перечислите id блоков по порядку предпочтения; берётся первый существующий. "
                        + "window — окна, light — освещение, road — дороги вокруг участков (кладутся на землю), "
                        + "carpet — ковёр на полу внутри (пусто = нет), door — дверь вместо деревянных (пусто = по умолчанию).");
                for (String slot : SLOTS) {
                    JsonArray a = new JsonArray();
                    for (String s : DEFAULTS.get(slot)) a.add(s);
                    def.add(slot, a);
                }
                try (Writer w = Files.newBufferedWriter(file)) {
                    GSON.toJson(def, w);
                }
                root = def;
            }
        } catch (Exception e) {
            SimLife.LOGGER.error("SimLife: не удалось прочитать decor.json", e);
        }
        for (String slot : SLOTS) {
            List<String> list = new ArrayList<>();
            if (root.has(slot) && root.get(slot).isJsonArray()) {
                for (JsonElement el : root.getAsJsonArray(slot)) {
                    if (el.isJsonPrimitive()) list.add(el.getAsString());
                }
            } else {
                list.addAll(DEFAULTS.get(slot));
            }
            CONFIG.put(slot, list);
        }
        for (String slot : SLOTS) SimLife.LOGGER.info("SimLife decor: {} = {}", slot, get(slot).isEmpty() ? "(нет)" : get(slot));
    }

    private static boolean exists(String id) {
        Identifier rl = Identifier.tryParse(id);
        return rl != null && BuiltInRegistries.BLOCK.containsKey(rl);
    }

    private static String get(String slot) {
        String v = CACHE.get(slot);
        if (v != null) return v;
        v = fallback(slot);
        for (String id : CONFIG.getOrDefault(slot, DEFAULTS.get(slot))) {
            if (!id.isEmpty() && exists(id)) {
                v = id;
                break;
            }
        }
        CACHE.put(slot, v);
        return v;
    }

    public static String window() { return get("window"); }
    public static String light() { return get("light"); }
    public static String road() { return get("road"); }
    /** Пустая строка — ковёр не используется. */
    public static String carpet() { return get("carpet"); }
    /** Базовый id двери (без свойств): из конфига или ванильный vanillaBase. */
    public static String door(String vanillaBase) {
        String o = get("door");
        return o.isEmpty() ? vanillaBase : o;
    }
}
