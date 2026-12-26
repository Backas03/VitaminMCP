package moe.vitamin.minecraft.mcp.contract.client;

import java.io.IOException;
import java.io.Reader;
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
        try (Reader in = Files.newBufferedReader(configDirectory.resolve(NAME))) {
            properties.load(in);
        } catch (NoSuchFileException never) {
            return false;
        } catch (CharacterCodingException | IllegalArgumentException damaged) {
            return true;
        }
        String control = properties.getProperty(CONTROL);
        return control != null && !control.strip().equals("true");
    }
}
