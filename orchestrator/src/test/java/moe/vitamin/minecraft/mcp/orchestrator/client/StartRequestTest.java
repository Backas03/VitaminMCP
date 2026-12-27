package moe.vitamin.minecraft.mcp.orchestrator.client;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URLDecoder;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.util.List;
import java.util.OptionalInt;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.jar.JarFile;
import java.util.stream.Collectors;
import java.util.stream.Stream;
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
        for (Class<?> part : List.of(StartAndLeave.class, StartAndTell.class)) {
            assertIsOurs(DetachedStart.helper(part), part.getSimpleName());
        }
    }

    private static void assertIsOurs(List<String> helper, String name) throws IOException {
        assertEquals(4, helper.size(), helper.toString());
        assertEquals(Path.of(System.getProperty("java.home"), "bin", SystemTool.WINDOWS ? "java.exe" : "java").toString(),
                helper.getFirst());
        assertTrue(Files.isRegularFile(Path.of(helper.getFirst())), helper.toString());
        assertEquals("-cp", helper.get(1));
        assertEquals("moe.vitamin.minecraft.mcp.orchestrator.client." + name, helper.get(3));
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
    void howAProgramEndedIsToldAfterItsStarterHasLeft() throws Exception {
        for (int code : new int[] {0, 7}) {
            List<String> command = StandIn.java(StandIn.gameClassPath(), "leave", Integer.toString(code));
            Path java = Path.of(DetachedStart.helper(StartAndTell.class).getFirst());
            StartReport told;
            try (StartReport report = (StartReport) DetachedStart.start(java, command.subList(1, command.size()))) {
                told = report;
                long until = System.nanoTime() + Duration.ofSeconds(40).toNanos();
                while (report.exit().isEmpty() && System.nanoTime() < until) {
                    Thread.sleep(20);
                }
                assertEquals(OptionalInt.of(code), report.exit());
            }
            assertFalse(told.isAwaited());
        }
    }

    @Test
    void theTellerLeavesWhenNobodyWaitsForItsWord() throws Exception {
        tellerLeaves(ProcessHandle.current(), StartReport::close);
    }

    @Test
    void theTellerLeavesAndCleansUpWhenItsServerIsGone() throws Exception {
        Process server = new ProcessBuilder(StandIn.java(StandIn.gameClassPath(), "sleep")).start();

        StartReport report = tellerLeaves(server.toHandle(), told -> server.destroyForcibly());

        assertFalse(report.isAwaited());
    }

    private StartReport tellerLeaves(ProcessHandle asker, Consumer<StartReport> goes) throws Exception {
        StartReport report = new StartReport(Files.createFile(folder.resolve("report")));
        Set<ProcessHandle> before = ProcessHandle.current().children().collect(Collectors.toSet());
        CompletableFuture<Void> teller = CompletableFuture.runAsync(() -> assertDoesNotThrow(
                () -> StartAndTell.tell(report, asker, StandIn.java(StandIn.gameClassPath(), "sleep"))));
        try {
            report.awaitStart(Duration.ofSeconds(20));
            assertEquals(OptionalInt.empty(), report.exit());
            assertTrue(report.isRunning());
            assertFalse(teller.isDone());

            goes.accept(report);

            teller.get(20, TimeUnit.SECONDS);
            return report;
        } finally {
            List<ProcessHandle> started = ProcessHandle.current().children().filter(child -> !before.contains(child)).toList();
            started.forEach(ProcessHandle::destroyForcibly);
            assertEquals(1, started.size());
        }
    }

    @Test
    void theTellerSaysWhyNothingWasStarted() throws Exception {
        StartReport report = new StartReport(Files.createFile(folder.resolve("report")));

        StartAndTell.tell(report, ProcessHandle.current(), List.of(folder.resolve("gone.exe").toString(), "--launch", "x"));

        IOException refused = assertThrows(IOException.class, () -> report.awaitStart(Duration.ofSeconds(1)));
        assertFalse(refused instanceof UnknownStartException);
        assertTrue(refused.getMessage().contains("gone.exe"), refused.getMessage());
        assertEquals(OptionalInt.empty(), report.exit());
    }

    @Test
    void theTellerIsGivenEverythingInPlainLetters() {
        List<String> command = List.of("C:\\실행기 R&D (é) %PATH%\\MultiMC.exe", "--dir", "a \"b\" + ^c*\\", "");

        List<String> given = StartAndTell.arguments(new StartReport(Path.of("보고 é")), command);

        assertTrue(given.stream().allMatch(arg -> arg.matches("[A-Za-z0-9%.*_+-]*")), given.toString());
        assertEquals(Stream.concat(Stream.of("보고 é", Long.toString(ProcessHandle.current().pid())), command.stream()).toList(),
                given.stream().map(arg -> URLDecoder.decode(arg, StandardCharsets.UTF_8)).toList());
    }

    @Test
    void onlyAWholeLineOfTheReportCounts() throws Exception {
        StartReport report = new StartReport(Files.createFile(folder.resolve("report")));
        assertThrows(UnknownStartException.class, () -> report.awaitStart(Duration.ofMillis(100)));
        Files.writeString(report.file(), "sh: 1: Segmentation fault\nended 1");
        assertEquals(OptionalInt.empty(), report.exit());

        Files.writeString(report.file(), "39\n", StandardOpenOption.APPEND);
        assertEquals(OptionalInt.of(139), report.exit());

        assertFalse(report.isRunning());
        report.close();
        assertEquals(OptionalInt.empty(), report.exit());
        assertFalse(report.isRunning());
        assertThrows(NoSuchFileException.class, () -> report.ended(1));
        assertFalse(report.isAwaited());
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
        assertEquals(refused.getMessage(), DetachedStart.refusal("CreateProcess error=740, elevation").getMessage());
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
