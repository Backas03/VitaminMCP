package moe.vitamin.minecraft.mcp.client.access;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.CharacterCodingException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Properties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public record ModConfig(AllowedServers allowedServers, boolean control) {

    public static final String FILE_NAME = "vitaminmcp-client.properties";
    public static final ModConfig CLOSED = new ModConfig(AllowedServers.NONE, false);

    private static final Logger LOGGER = LoggerFactory.getLogger("vitaminmcp-client");
    private static final String ALLOWED_SERVERS = "allowed-servers";
    private static final String CONTROL = "control";
    private static final String DEFAULTS = """
            # Servers VitaminMCP may see, as host or host:port separated by commas.
            # Without a port every port of that host is allowed.
            # A server joined through a tunnel or proxy on this computer looks like localhost too.
            # To keep those out, name the port, as in localhost:25565.
            %s=%s
            # Whether VitaminMCP may press keys, click, type and turn the player on those servers.
            # Press Esc in the game to stop it.
            %s=false
            """.formatted(ALLOWED_SERVERS, AllowedServers.DEFAULT, CONTROL);

    public static void createIfMissing(Path file) {
        if (Files.exists(file)) {
            return;
        }
        try {
            Files.createDirectories(file.getParent());
            Files.writeString(file, DEFAULTS, StandardOpenOption.CREATE_NEW);
        } catch (IOException failure) {
            LOGGER.warn("{} could not be created: {}", file, failure.toString());
        }
    }

    public static ModConfig load(Path file) throws IOException {
        try {
            Properties properties = new Properties();
            try (Reader in = Files.newBufferedReader(file)) {
                properties.load(in);
            }
            String servers = properties.getProperty(ALLOWED_SERVERS);
            if (servers == null) {
                throw new IllegalArgumentException(ALLOWED_SERVERS + " is missing");
            }
            return new ModConfig(
                    AllowedServers.parse(servers),
                    flag(properties.getProperty(CONTROL, "false").strip()));
        } catch (CharacterCodingException | IllegalArgumentException unusable) {
            LOGGER.error("No server is allowed because {} cannot be used: {}", file, unusable.toString());
            return CLOSED;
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
