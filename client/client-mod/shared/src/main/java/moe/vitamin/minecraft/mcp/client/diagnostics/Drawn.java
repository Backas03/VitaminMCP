package moe.vitamin.minecraft.mcp.client.diagnostics;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

final class Drawn {

    static final int MOST_LETTERS = 1_000_000;

    private final Map<Object, Set<Integer>> seen = new HashMap<>();

    private int sights;
    private int letters;

    boolean isNew(Object id, int character) {
        if (sights == Problems.MOST_KEPT || letters >= MOST_LETTERS) {
            return false;
        }
        Set<Integer> characters = seen.get(id);
        return characters == null || !characters.contains(character);
    }

    void add(Object id, int character, int length) {
        seen.computeIfAbsent(id, first -> new HashSet<>()).add(character);
        sights++;
        letters += length;
    }
}
