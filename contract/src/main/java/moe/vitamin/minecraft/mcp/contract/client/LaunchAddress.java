package moe.vitamin.minecraft.mcp.contract.client;

import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

public final class LaunchAddress {

    public static final int PORT = 1;

    private static final String DOMAIN = "vitaminmcp.invalid";

    private LaunchAddress() {
    }

    public static String of(UUID launchId) {
        return Objects.requireNonNull(launchId, "launchId") + "." + DOMAIN + ":" + PORT;
    }

    public static boolean isOurs(String address) {
        String host = hostOf(address);
        return host.equals(DOMAIN) || host.endsWith("." + DOMAIN);
    }

    public static Optional<UUID> launchId(String address) {
        String host = hostOf(address);
        if (!host.endsWith("." + DOMAIN)) {
            return Optional.empty();
        }
        String id = host.substring(0, host.length() - DOMAIN.length() - 1);
        try {
            UUID launchId = UUID.fromString(id);
            return launchId.toString().equals(id) ? Optional.of(launchId) : Optional.empty();
        } catch (IllegalArgumentException notAnId) {
            return Optional.empty();
        }
    }

    private static String hostOf(String address) {
        if (address == null) {
            return "";
        }
        String host = address.strip().toLowerCase(Locale.ROOT);
        int colon = host.indexOf(':');
        if (colon >= 0) {
            host = host.substring(0, colon);
        }
        return host.endsWith(".") ? host.substring(0, host.length() - 1) : host;
    }
}
