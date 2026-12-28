package moe.vitamin.minecraft.mcp.orchestrator.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.OptionalInt;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import moe.vitamin.minecraft.mcp.orchestrator.client.ClientLauncher.Phase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;

@EnabledIfSystemProperty(named = "vitaminmcp.systemTests", matches = "true")
@Timeout(120)
class DetachedStartTest {

    private static final Set<String> ADDED_BY_A_SHELL = Set.of("PWD", "OLDPWD", "SHLVL", "_");

    @TempDir
    Path temporary;

    private StandInStage stage;

    @BeforeEach
    void setUp() throws IOException {
        stage = new StandInStage(temporary, true, DetachedStart::start);
    }

    @AfterEach
    void tearDown() throws Exception {
        stage.close();
    }

    @Test
    void theLauncherRunsInItsOwnFolderAndStaysOpenAfterTheGame() throws Exception {
        stage.play();
        assertEquals(stage.stage.launcherFolder.toString(), stage.written("folder"));
        ProcessHandle open = stage.running("launcher.pid").orElseThrow();

        assertEquals(Phase.STOPPED, stage.launcher.stop().phase());

        stage.ends("game.pid");
        assertTrue(open.isAlive());
    }

    @Test
    void theLauncherGetsOnlyTheVariablesOnTheList() throws Exception {
        assertTrue(System.getenv().keySet().stream().anyMatch(name -> !DetachedStart.isPassedOn(name)));
        Files.writeString(stage.files.resolve("ignores"), "");

        DetachedStart.start(stage.program, List.of("--launch", "one", "--server", "two")).close();

        stage.written("launcher.parent");
        String addedByJavaOnMac = "JAVA_MAIN_CLASS_" + stage.written("launcher.pid").split(" ")[0];
        List<String> passed = stage.written("environment").lines()
                .filter(name -> !name.startsWith("=") && !ADDED_BY_A_SHELL.contains(name))
                .filter(name -> !name.equals(addedByJavaOnMac)).toList();
        assertFalse(passed.isEmpty());
        assertEquals(List.of(), passed.stream().filter(name -> !DetachedStart.isPassedOn(name)).toList());
        stage.ends("launcher.pid");
    }

    @Test
    void aFolderWithSpacesAndSignsArrivesWhole() throws Exception {
        Files.writeString(stage.files.resolve("ignores"), "");
        String folder = stage.stage.root.resolve("data & 100%PATH% (1) ^x").toString();

        ClientLauncher.Started started =
                DetachedStart.start(stage.program, List.of("--dir", folder, "--launch", "one", "--server", "two"));

        stage.written("launcher.parent");
        List<String> asked = stage.written("asked").lines().toList();
        assertTrue(asked.get(1).endsWith("data & 100%PATH% (1) ^x"), asked.toString());
        assertEquals(List.of("--launch", "one", "--server", "two"), asked.subList(2, 6));
        stage.ends("launcher.pid");
        assertEnds(0, started);
    }

    @Test
    void everyLetterOfThePathAndTheArgumentsArrivesAndTheCodeIsThatOfTheProgram() throws Exception {
        String signs = "it's $HOME 실행기" + (SystemTool.WINDOWS ? "" : " \"$HOME\" \\n");
        Path folder = Files.createDirectory(stage.stage.root.resolve(signs));
        Path program = StandIn.tellsWhatItWasGiven(folder);

        assertEnds(42, DetachedStart.start(program, List.of("--dir", folder.toString(), "--launch", signs)));

        assertEquals(List.of(program.toString(), "--dir", folder.toString(), "--launch", signs),
                Files.readAllLines(folder.resolve("given")));
    }

    private static void assertEnds(int code, ClientLauncher.Started started) throws InterruptedException {
        long until = System.nanoTime() + Duration.ofSeconds(20).toNanos();
        while (started.exit().isEmpty() && System.nanoTime() < until) {
            Thread.sleep(20);
        }
        assertEquals(OptionalInt.of(code), started.exit());
        started.close();
    }

    @Test
    void aKilledProcessTreeTakesTheGameAlongButNotTheLauncher() throws Exception {
        Process server = stage.start(StandIn.serverClassPath(), "server", "detached");
        stage.written("server.playing");
        ProcessHandle open = stage.running("launcher.pid").orElseThrow();
        ProcessHandle game = stage.running("game.pid").orElseThrow();
        CompletableFuture<Void> channelsClosed = CompletableFuture.allOf(
                end(server.getInputStream()), end(server.getErrorStream()));
        server.getOutputStream().close();

        killTree(server);

        channelsClosed.get(10, TimeUnit.SECONDS);
        game.onExit().get(10, TimeUnit.SECONDS);
        assertTrue(open.isAlive());
    }

    private static CompletableFuture<Void> end(InputStream channel) {
        return CompletableFuture.runAsync(() -> {
            try {
                channel.readAllBytes();
            } catch (IOException broken) {
                throw new UncheckedIOException(broken);
            }
        });
    }

    private static void killTree(Process server) throws Exception {
        if (SystemTool.WINDOWS) {
            Process taskkill = new ProcessBuilder(
                    SystemTool.path("taskkill"), "/T", "/F", "/PID", Long.toString(server.pid()))
                    .redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
            assertTrue(taskkill.waitFor(20, TimeUnit.SECONDS));
        } else {
            List<ProcessHandle> below = server.descendants().toList();
            server.toHandle().destroyForcibly();
            below.forEach(ProcessHandle::destroyForcibly);
        }
        assertTrue(server.waitFor(20, TimeUnit.SECONDS));
    }
}
