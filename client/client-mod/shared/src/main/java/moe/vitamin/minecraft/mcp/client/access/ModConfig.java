package moe.vitamin.minecraft.mcp.client.access;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.CharacterCodingException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;
import java.util.Properties;
import java.util.stream.Stream;
import moe.vitamin.minecraft.mcp.contract.client.ActStep;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public record ModConfig(AllowedServers allowedServers, boolean control, List<String> proxyCommands) {

    public static final String FILE_NAME = "vitaminmcp-client.properties";
    public static final ModConfig CLOSED = new ModConfig(AllowedServers.NONE, false, List.of());

    private static final Logger LOGGER = LoggerFactory.getLogger("vitaminmcp-client");
    private static final String ALLOWED_SERVERS = "allowed-servers";
    private static final String CONTROL = "control";
    private static final String PROXY_COMMANDS = "proxy-commands";
    private static final String DEFAULTS = """
            # Servers VitaminMCP may see, as host or host:port separated by commas.
            # Without a port every port of that host is allowed.
            # A server joined through a tunnel or proxy on this computer looks like localhost too.
            # To keep those out, name the port, as in localhost:25565.
            %s=%s
            # Add the line %s=true to let VitaminMCP press keys, click, type and turn the player there.
            # Press Esc in the game to stop it.
            # Commands it may send on every server above, also when it cannot tell which one behind a proxy you
            # are on, as in: server survival, server lobby. A comma always ends a command.
            %s=
            """.formatted(ALLOWED_SERVERS, AllowedServers.DEFAULT, CONTROL, PROXY_COMMANDS);

    public ModConfig {
        proxyCommands = List.copyOf(proxyCommands);
    }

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
                    flag(properties.getProperty(CONTROL, "false").strip()),
                    commands(properties.getProperty(PROXY_COMMANDS, "")));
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

    private static List<String> commands(String list) {
        try {
            return list.isBlank() ? List.of() : Stream.of(list.split(",", -1))
                    .map(entry -> new ActStep.ProxyCommand(entry.strip()).command())
                    .toList();
        } catch (IllegalArgumentException wrong) {
            throw new IllegalArgumentException(PROXY_COMMANDS + " has an entry that is no command: "
                    + wrong.getMessage());
        }
    }
}
