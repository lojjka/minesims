package dev.simlife;

import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;

/** Lang-ключи и подписи для зданий и профессий, в том числе добавленных другими модами. */
public final class Ids {
    private Ids() {}

    /** "farm" -> prefix.simlife.farm; "mymod:smithy" -> prefix.mymod.smithy */
    public static String key(String prefix, String id) {
        int c = id.indexOf(':');
        if (c < 0) return prefix + ".simlife." + id;
        return prefix + "." + id.substring(0, c) + "." + id.substring(c + 1).replace('/', '.');
    }

    /** Запасной текст, если перевода нет: "mymod:big_smithy" -> "Big smithy". */
    public static String pretty(String id) {
        String p = id.substring(id.indexOf(':') + 1).replace('_', ' ').replace('/', ' ');
        return p.isEmpty() ? id : Character.toUpperCase(p.charAt(0)) + p.substring(1);
    }

    public static MutableComponent building(String id) {
        return Component.translatableWithFallback(key("building", id), pretty(id));
    }

    public static MutableComponent profession(String id) {
        return Component.translatableWithFallback(key("profession", id), pretty(id));
    }
}
