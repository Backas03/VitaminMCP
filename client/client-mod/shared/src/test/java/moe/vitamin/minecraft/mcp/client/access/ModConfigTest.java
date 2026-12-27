package moe.vitamin.minecraft.mcp.client.access;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import moe.vitamin.minecraft.mcp.contract.client.ModConfigFile;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ModConfigTest {

    @TempDir
    Path game;

    private Path file;

    @BeforeEach
    void choosePath() {
        file = game.resolve("config").resolve(ModConfig.FILE_NAME);
    }

    @Test
    void writesTheDefaultsOnceAndReadsThemBack() throws IOException {
        ModConfig defaults = new ModConfig(AllowedServers.parse("localhost,127.0.0.1,[::1]"), false);
        ModConfig.createIfMissing(file);
        assertEquals(defaults, ModConfig.load(file));
        String written = Files.readString(file);
        assertTrue(written.contains("allowed-servers=localhost,127.0.0.1,[::1]\n"));
        assertTrue(written.contains("through a tunnel or proxy on this computer looks like localhost too"));
        assertTrue(written.contains("Add the line control=true"));
        assertFalse(written.toLowerCase(Locale.ROOT).contains("rejoin"));
        assertFalse(ModConfigFile.refusesControl(file.getParent()));
    }

    @Test
    void keepsWhatTheUserWrote() throws IOException {
        write("allowed-servers = 192.0.2.7:25565\ncontrol = true\n");
        ModConfig.createIfMissing(file);
        assertEquals(new ModConfig(AllowedServers.parse("192.0.2.7:25565"), true), ModConfig.load(file));
        assertEquals("allowed-servers = 192.0.2.7:25565\ncontrol = true\n", Files.readString(file));
    }

    @Test
    void allowsNothingWhenTheListIsEmpty() throws IOException {
        write("allowed-servers=\n");
        assertEquals(ModConfig.CLOSED, ModConfig.load(file));
    }

    @Test
    void allowsNothingWhenTheListIsMissing() throws IOException {
        for (String text : new String[] {"", "control=true\n"}) {
            write(text);
            assertEquals(ModConfig.CLOSED, ModConfig.load(file), text);
        }
    }

    @Test
    void allowsNothingWhenAnyValueIsMalformed() throws IOException {
        for (String text : new String[] {"allowed-servers=localhost,http://a", "allowed-servers=localhost\ncontrol=yes",
                "allowed-servers=\\u00zz"}) {
            write(text);
            assertEquals(ModConfig.CLOSED, ModConfig.load(file), text);
        }
        Files.write(file, new byte[] {(byte) 0xff, (byte) 0xfe, 0});
        assertEquals(ModConfig.CLOSED, ModConfig.load(file));
    }

    @Test
    void tellsAFileThatCannotBeReadFromOneThatIsWrong() throws IOException {
        assertThrows(IOException.class, () -> ModConfig.load(file));
        Files.createDirectories(file);
        assertThrows(IOException.class, () -> ModConfig.load(file));
    }

    private void write(String text) throws IOException {
        Files.createDirectories(file.getParent());
        Files.write(file, text.getBytes(StandardCharsets.UTF_8));
    }
}
