package moe.vitamin.minecraft.mcp.client.input;

import java.util.Collection;
import java.util.Map;

public final class Modifiers {

    private static final Map<String, String> KEYS = Map.of(
            "shift", "key.keyboard.left.shift",
            "control", "key.keyboard.left.control",
            "alt", "key.keyboard.left.alt");

    private static final Map<String, Integer> BITS = Map.of(
            "key.keyboard.left.shift", 1,
            "key.keyboard.right.shift", 1,
            "key.keyboard.left.control", 2,
            "key.keyboard.right.control", 2,
            "key.keyboard.left.alt", 4,
            "key.keyboard.right.alt", 4,
            "key.keyboard.left.win", 8,
            "key.keyboard.right.win", 8);

    private Modifiers() {
    }

    public static String keyFor(String modifier) {
        return KEYS.get(modifier);
    }

    static int of(Collection<String> held) {
        int modifiers = 0;
        for (String key : held) {
            modifiers |= BITS.getOrDefault(key, 0);
        }
        return modifiers;
    }
}
