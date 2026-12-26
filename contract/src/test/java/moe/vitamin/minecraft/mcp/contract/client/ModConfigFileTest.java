package moe.vitamin.minecraft.mcp.contract.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ModConfigFileTest {

    @TempDir
    Path folder;

    @Test
    void ourFileLeavesTheChoiceOfControlOpen() throws IOException {
        Path config = folder.resolve("config");
        assertFalse(ModConfigFile.refusesControl(config));

        ModConfigFile.createWithoutControl(config, "localhost,127.0.0.1");

        String written = Files.readString(config.resolve(ModConfigFile.NAME));
        assertTrue(written.contains("\nallowed-servers=localhost,127.0.0.1\n"), written);
        assertFalse(ModConfigFile.refusesControl(config));
        assertThrows(FileAlreadyExistsException.class, () -> ModConfigFile.createWithoutControl(config, "localhost"));
        assertEquals(written, Files.readString(config.resolve(ModConfigFile.NAME)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"control=false", "control = no", "control=", "control", "control=\\u00zz",
        "Control=false", "CONTROL=true\ncontrol=false", "control=TRUE"})
    void whateverThePersonWroteOtherThanTrueRefusesControl(String line) throws IOException {
        Files.writeString(folder.resolve(ModConfigFile.NAME), "allowed-servers=localhost\n" + line + "\n");

        assertTrue(ModConfigFile.refusesControl(folder));
    }

    @Test
    void aFileSavedWithAByteOrderMarkIsReadAsWell() throws IOException {
        Files.writeString(folder.resolve(ModConfigFile.NAME), "\uFEFFcontrol=false\n");
        assertTrue(ModConfigFile.refusesControl(folder));

        Files.writeString(folder.resolve(ModConfigFile.NAME), "\uFEFFcontrol=true\n");
        assertFalse(ModConfigFile.refusesControl(folder));
    }

    @Test
    void trueDoesNotRefuseIt() throws IOException {
        Files.writeString(folder.resolve(ModConfigFile.NAME), "control=true\n");

        assertFalse(ModConfigFile.refusesControl(folder));
    }
}
