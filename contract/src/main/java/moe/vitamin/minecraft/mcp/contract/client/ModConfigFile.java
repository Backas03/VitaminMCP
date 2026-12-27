package moe.vitamin.minecraft.mcp.contract.client;

import java.io.IOException;
import java.io.StringReader;
import java.nio.charset.CharacterCodingException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Properties;

public final class ModConfigFile {

    public static final String NAME = "vitaminmcp-client.properties";
    public static final String ALLOWED_SERVERS = "allowed-servers";
    public static final String CONTROL = "control";

    private static final String BYTE_ORDER_MARK = "\uFEFF";

    private ModConfigFile() {
    }

    public static void createWithoutControl(Path configDirectory, String allowedServers) throws IOException {
        Files.createDirectories(configDirectory);
        Files.writeString(configDirectory.resolve(NAME), """
                # Servers VitaminMCP may see, as host or host:port separated by commas.
                %s=%s
                # Write %s=false below and no VitaminMCP instance is controlled.
                """.formatted(ALLOWED_SERVERS, allowedServers, CONTROL), StandardOpenOption.CREATE_NEW);
    }

    public static boolean refusesControl(Path configDirectory) throws IOException {
        Properties properties = new Properties();
        try {
            String text = Files.readString(configDirectory.resolve(NAME));
            properties.load(new StringReader(text.startsWith(BYTE_ORDER_MARK) ? text.substring(1) : text));
        } catch (NoSuchFileException never) {
            return false;
        } catch (CharacterCodingException | IllegalArgumentException damaged) {
            return true;
        }
        return properties.stringPropertyNames().stream()
                .filter(name -> name.strip().equalsIgnoreCase(CONTROL))
                .anyMatch(name -> !properties.getProperty(name).strip().equals("true"));
    }
}
