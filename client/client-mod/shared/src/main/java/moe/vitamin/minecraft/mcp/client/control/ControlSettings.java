package moe.vitamin.minecraft.mcp.client.control;

import java.nio.file.Path;
import java.util.function.UnaryOperator;

public record ControlSettings(int port, String token, Path out) {

    public static final String PORT = "vitaminmcp.client.port";
    public static final String TOKEN = "vitaminmcp.client.token";
    public static final String OUT = "vitaminmcp.client.out";

    private static final String DEFAULT_PORT = "25596";

    public static ControlSettings from(UnaryOperator<String> properties) {
        String token = required(properties, TOKEN);
        String out = required(properties, OUT);
        String port = properties.apply(PORT);
        return new ControlSettings(
                Integer.parseInt(port == null ? DEFAULT_PORT : port), token, Path.of(out).toAbsolutePath());
    }

    private static String required(UnaryOperator<String> properties, String name) {
        String value = properties.apply(name);
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " is not set");
        }
        return value;
    }
}
