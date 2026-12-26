package moe.vitamin.minecraft.mcp.smoke;

import java.util.Arrays;

final class McVersion {

    private McVersion() {
    }

    static boolean atLeast(String version, String least) {
        return Arrays.compare(parts(version), parts(least)) >= 0;
    }

    private static int[] parts(String version) {
        return Arrays.stream(version.split("\\.")).mapToInt(Integer::parseInt).toArray();
    }
}
