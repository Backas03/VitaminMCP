package moe.vitamin.minecraft.mcp.client.access;

import java.io.IOException;
import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Properties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public record ModConfig(AllowedServers allowedServers, boolean control) {

    public static final String FILE_NAME = "vitaminmcp-client.properties";

    private static final Logger LOGGER = LoggerFactory.getLogger("vitaminmcp-client");
    private static final String ALLOWED_SERVERS = "allowed-servers";
    private static final String CONTROL = "control";
    private static final String DEFAULTS = """
            # Servers VitaminMCP may see, as host or host:port separated by commas.
            # Without a port every port of that host is allowed. Rejoin the server after a change.
            %s=%s
            # Whether VitaminMCP may press keys and buttons. This version never does.
            %s=false
            """.formatted(ALLOWED_SERVERS, AllowedServers.DEFAULT, CONTROL);

    public static ModConfig load(Path file) {
        try {
            if (Files.notExists(file)) {
                Files.createDirectories(file.getParent());
                Files.writeString(file, DEFAULTS, StandardOpenOption.CREATE_NEW);
            }
            Properties properties = new Properties();
            try (Reader in = Files.newBufferedReader(file)) {
                properties.load(in);
            }
            return new ModConfig(
                    AllowedServers.parse(properties.getProperty(ALLOWED_SERVERS, AllowedServers.DEFAULT)),
                    flag(properties.getProperty(CONTROL, "false").strip()));
        } catch (IOException | IllegalArgumentException unusable) {
            LOGGER.error("No server is allowed because {} cannot be used: {}", file, unusable.toString());
            return new ModConfig(AllowedServers.NONE, false);
        }
    }

    private static boolean flag(String value) {
        return switch (value) {
            case "true" -> true;
            case "false" -> false;
            default -> throw new IllegalArgumentException(CONTROL + " must be true or false but was: " + value);
        };
    }
}
