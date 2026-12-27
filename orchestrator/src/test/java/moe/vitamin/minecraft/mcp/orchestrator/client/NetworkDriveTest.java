package moe.vitamin.minecraft.mcp.orchestrator.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

@EnabledOnOs(OS.WINDOWS)
@EnabledIfSystemProperty(named = "vitaminmcp.systemTests", matches = "true")
@Timeout(120)
class NetworkDriveTest {

    @TempDir
    Path temporary;

    private Stage stage;
    private String drive;

    @BeforeEach
    void setUp() throws IOException {
        stage = new Stage(temporary);
        List<File> taken = Arrays.asList(File.listRoots());
        drive = "ZYXWVUTSRQP".chars().mapToObj(letter -> (char) letter + ":")
                .filter(free -> !taken.contains(new File(free + "\\")))
                .findFirst().orElseThrow();
    }

    @AfterEach
    void tearDown() throws IOException {
        stage.close();
    }

    @Test
    void aLauncherOnAMappedShareIsRefused() throws IOException {
        String root = stage.root.getRoot().toString();
        run("net", "use", drive, "\\\\localhost\\" + root.charAt(0) + "$", "/persistent:no");
        try {
            assertRefused(Path.of(drive + "\\").resolve(stage.executable.toString().substring(root.length())));
        } finally {
            run("net", "use", drive, "/delete", "/y");
        }
    }

    @Test
    void aLetterThatStandsForAFolderIsRefused() throws IOException {
        run("subst", drive, stage.launcherFolder.toString());
        try {
            assertRefused(Path.of(drive + "\\").resolve(stage.executable.getFileName()));
        } finally {
            run("subst", drive, "/D");
        }
    }

    private static void assertRefused(Path executable) {
        assertTrue(Files.isRegularFile(executable), executable.toString());
        LaunchException refused = assertThrows(LaunchException.class, () -> MultiMc.find(executable.toString(), null));
        assertEquals(LaunchError.LAUNCHER_NOT_FOUND, refused.error());
        assertTrue(refused.getMessage().contains("no disk of this computer"), refused.getMessage());
    }

    private static void run(String tool, String... arguments) throws IOException {
        ProcessBuilder builder = new ProcessBuilder(SystemTool.path(tool));
        builder.command().addAll(List.of(arguments));
        SystemTool.Answer answer = SystemTool.run(builder, "", Duration.ofSeconds(60));
        assertEquals(0, answer.exit(), answer.text());
    }
}
