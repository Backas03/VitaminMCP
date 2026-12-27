package moe.vitamin.minecraft.mcp.orchestrator.client;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.jar.JarFile;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class StartRequestTest {

    @TempDir
    Path folder;

    @Test
    void onlyTheVariablesOnTheListArePassedOn() {
        for (String kept : List.of("PATH", "Path", "HOME", "DISPLAY", "XDG_RUNTIME_DIR", "QT_SCALE_FACTOR", "https_proxy",
                "NO_PROXY", "SystemRoot", "APPDATA", "ProgramFiles(x86)", "LC_ALL")) {
            assertTrue(DetachedStart.isPassedOn(kept), kept);
        }
        for (String dropped : List.of("VITAMINMCP_TOKEN", "VITAMINMCP_HOME", "ANTHROPIC_API_KEY", "GITHUB_TOKEN",
                "JAVA_TOOL_OPTIONS", "_JAVA_OPTIONS", "JDK_JAVA_OPTIONS", "CLASSPATH", "LD_PRELOAD",
                "DYLD_INSERT_LIBRARIES", "AWS_SECRET_ACCESS_KEY")) {
            assertFalse(DetachedStart.isPassedOn(dropped), dropped);
        }
    }

    @Test
    void theHelperIsOurOwnClassInTheJavaThatRunsUs() throws Exception {
        List<String> helper = DetachedStart.helper();

        assertEquals(4, helper.size(), helper.toString());
        assertEquals(Path.of(System.getProperty("java.home"), "bin", SystemTool.WINDOWS ? "java.exe" : "java").toString(),
                helper.getFirst());
        assertTrue(Files.isRegularFile(Path.of(helper.getFirst())), helper.toString());
        assertEquals("-cp", helper.get(1));
        assertEquals("moe.vitamin.minecraft.mcp.orchestrator.client.StartAndLeave", helper.get(3));
        assertTrue(contains(Path.of(helper.get(2)), helper.get(3).replace('.', '/') + ".class"), helper.toString());
    }

    private static boolean contains(Path classes, String name) throws IOException {
        if (Files.isDirectory(classes)) {
            return Files.isRegularFile(classes.resolve(name));
        }
        try (JarFile jar = new JarFile(classes.toFile())) {
            return jar.getEntry(name) != null;
        }
    }

    @Test
    void aProgramThatIsGoneIsToldInWords() throws Exception {
        Path gone = folder.resolve("gone.exe");
        IOException refused = assertThrows(IOException.class, () -> DetachedStart.start(gone, List.of("--launch", "x")));
        assertTrue(refused.getMessage().contains("gone.exe"), refused.getMessage());

        ByteArrayOutputStream answer = new ByteArrayOutputStream();
        int exit = StartAndLeave.start(new ByteArrayInputStream(
                (gone + "\n--launch\nx").getBytes(StandardCharsets.UTF_8)), answer);
        assertEquals(StartAndLeave.REFUSED, exit);
        assertTrue(answer.toString(StandardCharsets.UTF_8).contains("gone.exe"), answer.toString(StandardCharsets.UTF_8));
    }

    @Test
    void onlyAClearRefusalMeansThatNothingWasStarted() {
        assertDoesNotThrow(() -> DetachedStart.judge(new SystemTool.Answer(0, "", true)));

        for (SystemTool.Answer unclear : List.of(
                new SystemTool.Answer(StartAndLeave.REFUSED, "cut off", false),
                new SystemTool.Answer(0, "", false),
                new SystemTool.Answer(1, "Error: Could not find or load main class", true),
                new SystemTool.Answer(137, "", true))) {
            assertThrows(UnknownStartException.class, () -> DetachedStart.judge(unclear), unclear.toString());
        }

        IOException refused = assertThrows(IOException.class,
                () -> DetachedStart.judge(new SystemTool.Answer(StartAndLeave.REFUSED, "CreateProcess error=5, denied", true)));
        assertFalse(refused instanceof UnknownStartException);
        assertEquals("CreateProcess error=5, denied", refused.getMessage());
    }

    @Test
    void aProgramThatDemandsAdministratorRightsIsRefused() {
        IOException refused = assertThrows(IOException.class, () -> DetachedStart.judge(new SystemTool.Answer(
                StartAndLeave.REFUSED, "Cannot run program \"C:\\MultiMC.exe\": CreateProcess error=740, elevation", true)));

        assertFalse(refused instanceof UnknownStartException);
        assertTrue(refused.getMessage().contains("only as administrator"), refused.getMessage());
    }

    @Test
    void aProgramThatHangsIsEndedInTime() throws Exception {
        long begun = System.nanoTime();

        SystemTool.Answer answer = SystemTool.run(new ProcessBuilder(StandIn.java(StandIn.gameClassPath(), "sleep")),
                "", Duration.ofSeconds(1));

        assertFalse(answer.ended());
        assertTrue(Duration.ofNanos(System.nanoTime() - begun).compareTo(Duration.ofSeconds(30)) < 0);
    }

    @Test
    void anAnswerWithoutAnEndIsCutOff() throws Exception {
        long begun = System.nanoTime();

        SystemTool.Answer answer = SystemTool.run(new ProcessBuilder(StandIn.java(StandIn.gameClassPath(), "talk")),
                "", Duration.ofSeconds(50));

        assertFalse(answer.ended());
        assertTrue(Duration.ofNanos(System.nanoTime() - begun).compareTo(Duration.ofSeconds(30)) < 0);
    }

    @Test
    void onlyTheHeaderOfAWindowsProgramWillDo() throws IOException {
        assertTrue(isWindowsProgram(Stage.windowsProgram()));

        byte[] dos = Stage.windowsProgram();
        dos[80] = 'N';
        byte[] script = "@echo off\r\nstart MultiMC\r\n".repeat(10).getBytes(StandardCharsets.UTF_8);
        byte[] zero = new byte[128];
        byte[] outside = Stage.windowsProgram();
        ByteBuffer.wrap(outside).order(ByteOrder.LITTLE_ENDIAN).putInt(60, 1_000_000);
        byte[] negative = Stage.windowsProgram();
        ByteBuffer.wrap(negative).order(ByteOrder.LITTLE_ENDIAN).putInt(60, -1);
        byte[] atTheEnd = Stage.windowsProgram();
        ByteBuffer.wrap(atTheEnd).order(ByteOrder.LITTLE_ENDIAN).putInt(60, 126);
        byte[] onlyMz = {'M', 'Z'};
        for (byte[] other : List.of(dos, script, zero, outside, negative, atTheEnd, onlyMz, new byte[0])) {
            assertFalse(isWindowsProgram(other));
        }
    }

    private boolean isWindowsProgram(byte[] content) throws IOException {
        return SystemTool.isWindowsProgram(Files.write(folder.resolve("program"), content));
    }
}
