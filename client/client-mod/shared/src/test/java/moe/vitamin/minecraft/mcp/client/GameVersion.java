package moe.vitamin.minecraft.mcp.client;

public final class GameVersion {

    private static final Runtime.Version NOW = Runtime.Version.parse(System.getProperty("client.minecraft.version"));

    private GameVersion() {
    }

    public static boolean atLeast(String version) {
        return NOW.compareTo(Runtime.Version.parse(version)) >= 0;
    }
}
