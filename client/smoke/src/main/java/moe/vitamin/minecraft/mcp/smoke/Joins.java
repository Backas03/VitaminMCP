package moe.vitamin.minecraft.mcp.smoke;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class Joins {

    private static final Pattern IN_THE_WORLD =
            Pattern.compile("^\\[[^]]*]: (\\w+)\\[[^]]*] logged in with entity id ");
    private static final Pattern LOST =
            Pattern.compile("^\\[[^]]*]: (\\w+)(?: \\([\\da-f-]{36}\\))? lost connection: (.*)$");

    private final Set<String> inTheWorld = new HashSet<>();
    private final Map<String, String> stalled = new HashMap<>();

    synchronized void read(String line) {
        Matcher arrived = IN_THE_WORLD.matcher(line);
        if (arrived.find()) {
            inTheWorld.add(arrived.group(1));
            stalled.remove(arrived.group(1));
            return;
        }
        Matcher lost = LOST.matcher(line);
        if (!lost.find()) {
            return;
        }
        String player = lost.group(1);
        stalled.remove(player);
        if (!inTheWorld.remove(player) && Stall.ofTheServer(lost.group(2))) {
            stalled.put(player, line);
        }
    }

    synchronized void forget(String player) {
        stalled.remove(player);
    }

    synchronized String takeStall(String player) {
        return stalled.remove(player);
    }

    void requireNoStall(String player) {
        String line = takeStall(player);
        if (line != null) {
            throw new JoinStalled(player, line);
        }
    }
}
