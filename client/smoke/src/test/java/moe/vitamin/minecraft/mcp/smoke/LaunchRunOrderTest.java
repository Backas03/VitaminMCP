package moe.vitamin.minecraft.mcp.smoke;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Stream;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class LaunchRunOrderTest {

    private static final String PLAYER = "MarkerClient";
    private static final String ENDED = "VitaminMCP started this game and ends it now: the server ended\n";
    private static final String WINDOW = "Backend library: LWJGL version 3.3.3\n";
    private static final LaunchRun.Limits SHORT = new LaunchRun.Limits(Duration.ofSeconds(2),
            Duration.ofSeconds(10), Duration.ofMillis(100), Duration.ofSeconds(2), Duration.ZERO,
            Duration.ofMillis(400), Duration.ofMillis(1_500), Duration.ofMillis(100));

    @TempDir
    Path folder;

    private final Set<String> online = new HashSet<>();
    private final Map<Long, Long> endsAt = new LinkedHashMap<>();
    private final Set<Long> alive = new HashSet<>();
    private final List<String> packRequests = new ArrayList<>();
    private long nextPid = 1_000;
    private boolean packHeld;
    private boolean moved;
    private boolean bot;
    private boolean personStopped;
    private boolean unconfirmed;
    private boolean stalls;
    private long lingerMillis;
    private long closingMillis;
    private Runnable whileClosing = () -> {
    };
    private Path log;

    @BeforeEach
    void layOut() throws IOException {
        Path game = folder.resolve("instances/vitaminmcp-a/minecraft");
        Files.createDirectories(game.resolve("logs"));
        log = game.resolve("logs/latest.log");
        Files.writeString(folder.resolve("stand-in.json"), "{}");
    }

    private void write(Path file, String text) {
        try {
            Files.writeString(file, text, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private synchronized long startGame() {
        long pid = nextPid++;
        alive.add(pid);
        write(folder.resolve("stand-in.games"), "started " + pid + "\n");
        return pid;
    }

    private void record(long pid) {
        write(folder.resolve("stand-in.games"), "ended " + pid + " 0\n");
    }

    private synchronized void endByTheMod(long pid) {
        if (alive.contains(pid)) {
            write(log, ENDED);
            if (!bot) {
                online.remove(PLAYER);
            }
            endsAt.put(pid, System.nanoTime() + Duration.ofMillis(lingerMillis).toNanos());
            running(pid);
        }
    }

    private synchronized boolean running(long pid) {
        if (endsAt.containsKey(pid) && System.nanoTime() - endsAt.get(pid) >= 0 && alive.remove(pid)) {
            record(pid);
        }
        return alive.contains(pid);
    }

    private synchronized void kill(long pid) {
        if (alive.remove(pid)) {
            record(pid);
            online.remove(PLAYER);
        }
    }

    private final class Server implements Transport {
        @Override
        public void run(List<String> commands) {
            for (String command : commands) {
                if (command.startsWith("kick ") || command.startsWith("transfer ")) {
                    online.remove(PLAYER);
                }
                if (command.startsWith("tp ")) {
                    moved = false;
                }
            }
        }

        @Override
        public void awaitPlayer(String name) {
            Checks.require(online.contains(name), name + " never joined");
        }

        @Override
        public void awaitPlayerAt(String name, double x, double y, double z) {
            awaitPlayer(name);
        }

        @Override
        public void awaitBlock(int x, int y, int z, String block) {
        }

        @Override
        public void awaitTicks(int ticks) {
        }

        @Override
        public boolean reaches(String condition, Duration within) {
            Checks.require(condition.startsWith("entity @a[name=" + PLAYER), "syntax error: " + condition);
            return online.contains(PLAYER) && (!condition.contains("distance=") || moved);
        }

        @Override
        public void close() {
        }
    }

    private final class Launcher implements Mcp {
        private final boolean display;
        private long game = -1;
        private boolean told;
        private String state = "none";
        private CompletableFuture<Mcp.Reply> action;

        private Launcher(boolean display) {
            this.display = display;
        }

        @Override
        public List<String> tools() {
            return List.of("client_inspect");
        }

        @Override
        public Mcp.Reply call(String tool, Map<String, Object> arguments) {
            return switch (tool) {
                case "bot_spawn" -> {
                    online.add(PLAYER);
                    bot = true;
                    yield said("{}");
                }
                case "session_reset" -> {
                    online.remove(PLAYER);
                    bot = false;
                    yield said("{}");
                }
                case "client_launch" -> arguments.containsKey("stop") ? stop() : launch();
                case "client_inspect" -> said("{\"disconnect\":\"Pipeline has no outbound protocol configured\\n"
                        + "can't process packet ServerboundKeepAlivePacket 100%\"}");
                default -> said("{}");
            };
        }

        private Mcp.Reply stop() {
            endByTheMod(game);
            state = "none";
            return said("{\"status\":\"stopped\"}");
        }

        private Mcp.Reply launch() {
            if (!display) {
                return refused("launch_failed: neither DISPLAY nor WAYLAND_DISPLAY");
            }
            told = unconfirmed && !told;
            if (told) {
                return said("{\"status\":\"not_confirmed\"}");
            }
            if (stalls && state.equals("joining")) {
                stalls = false;
                return said("{\"status\":\"not_on_server\",\"client\":\"abc\"}");
            }
            if (state.equals("none") || state.equals("failed")) {
                return start();
            }
            if (!state.equals("waiting_for_launcher") && !running(game)) {
                personStopped = true;
                return refused("game_exited: the game is not there any more");
            }
            switch (state) {
                case "waiting_for_launcher" -> state = "starting";
                case "starting" -> {
                    state = "joining";
                    write(log, WINDOW);
                    if (packHeld) {
                        packRequests.add("pack");
                    }
                }
                case "joining" -> {
                    if (!packHeld) {
                        state = "ready";
                        online.add(PLAYER);
                    }
                }
                default -> state = online.contains(PLAYER) ? "ready" : "not_on_server";
            }
            return status();
        }

        private Mcp.Reply start() {
            if (personStopped) {
                return refused("person_stopped: the person stopped the game");
            }
            if (online.contains(PLAYER)) {
                game = startGame();
                endByTheMod(game);
                state = "failed";
                return refused("player_online: the player is on the server");
            }
            state = "waiting_for_launcher";
            if (!Files.exists(folder.resolve("stand-in.hold"))) {
                game = startGame();
            }
            return status();
        }

        private Mcp.Reply status() {
            if (!state.equals("ready")) {
                return said("{\"status\":\"" + state + "\"}");
            }
            return new Mcp.Reply(false, "{\"status\":\"ready\",\"control\":true}",
                    List.of(new Mcp.Image("image/png", picture())));
        }

        @Override
        public Mcp.Pending begin(String tool, Map<String, Object> arguments) {
            action = new CompletableFuture<>();
            moved = true;
            CompletableFuture<Mcp.Reply> held = action;
            return new Mcp.Pending() {
                @Override
                public boolean done() {
                    return held.isDone();
                }

                @Override
                public Mcp.Reply await() {
                    return held.join();
                }

                @Override
                public void cancel() {
                }
            };
        }

        @Override
        public List<ProcessHandle> processes() {
            return List.of(gone("java"));
        }

        @Override
        public void close() {
            if (state.equals("waiting_for_launcher") && Files.exists(folder.resolve("stand-in.hold"))) {
                long late = startGame();
                endByTheMod(late);
            } else {
                endByTheMod(game);
            }
            try {
                Thread.sleep(closingMillis);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            whileClosing.run();
        }
    }

    private static Mcp.Reply said(String text) {
        return new Mcp.Reply(false, text, List.of());
    }

    private static Mcp.Reply refused(String text) {
        return new Mcp.Reply(true, text, List.of());
    }

    private static byte[] picture() {
        try (ByteArrayOutputStream bytes = new ByteArrayOutputStream()) {
            ImageIO.write(new BufferedImage(1, 1, BufferedImage.TYPE_INT_RGB), "png", bytes);
            return bytes.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static ProcessHandle gone(String command) {
        ProcessHandle.Info info = new ProcessHandle.Info() {
            @Override
            public Optional<String> command() {
                return Optional.of(command);
            }

            @Override
            public Optional<String> commandLine() {
                return Optional.empty();
            }

            @Override
            public Optional<String[]> arguments() {
                return Optional.empty();
            }

            @Override
            public Optional<Instant> startInstant() {
                return Optional.empty();
            }

            @Override
            public Optional<Duration> totalCpuDuration() {
                return Optional.empty();
            }

            @Override
            public Optional<String> user() {
                return Optional.empty();
            }
        };
        return new ProcessHandle() {
            @Override
            public long pid() {
                return 1;
            }

            @Override
            public Optional<ProcessHandle> parent() {
                return Optional.empty();
            }

            @Override
            public Stream<ProcessHandle> children() {
                return Stream.empty();
            }

            @Override
            public Stream<ProcessHandle> descendants() {
                return Stream.empty();
            }

            @Override
            public ProcessHandle.Info info() {
                return info;
            }

            @Override
            public CompletableFuture<ProcessHandle> onExit() {
                return CompletableFuture.completedFuture(this);
            }

            @Override
            public boolean supportsNormalTermination() {
                return false;
            }

            @Override
            public boolean destroy() {
                return false;
            }

            @Override
            public boolean destroyForcibly() {
                return false;
            }

            @Override
            public boolean isAlive() {
                return false;
            }

            @Override
            public int compareTo(ProcessHandle other) {
                return Long.compare(pid(), other.pid());
            }
        };
    }

    private final class Held implements LaunchRun.Pack {
        @Override
        public void hold() {
            packHeld = true;
        }

        @Override
        public void release() {
            packHeld = false;
        }

        @Override
        public List<String> requests() {
            return packRequests;
        }
    }

    private final List<Launcher> launchers = new ArrayList<>();

    private Mcp server(boolean display) {
        Launcher launcher = new Launcher(display);
        launchers.add(launcher);
        return launcher;
    }

    private LaunchRun run() {
        Spec spec = new Spec(Map.of("server", Map.of("username", PLAYER), "clientOptions", Map.of("values", Map.of())));
        Hands hands = new Hands() {
            @Override
            public void focusGame() {
            }

            @Override
            public void down(String key) {
            }

            @Override
            public void up(String key) {
            }

            @Override
            public void tap(String key) {
                launchers.forEach(launcher -> {
                    if (launcher.action != null) {
                        launcher.action.complete(refused("cancelled: the person pressed Esc"));
                    }
                });
            }

            @Override
            public void click(int x, int y) {
            }

            @Override
            public void resizeGame(int width, int height) {
            }
        };
        LaunchRun run = new LaunchRun(spec,
                new LaunchRun.Servers(() -> server(true), () -> server(true), () -> server(false)),
                new StandInData(folder.resolve("MultiMC")), new LaunchRun.Site(new Server(), 1, 2, new Held()),
                folder, folder, hands, false, folder.resolve("home/.minecraft"), SHORT);
        run.running = this::running;
        run.kill = this::kill;
        run.markers = calls -> calls.confirmed(SHORT.answers());
        run.byHandUntilItEnds = more -> endByTheMod(startGame());
        run.personsGame = () -> {
        };
        return run;
    }

    @Test
    void passesEveryPartOfPlayInTheOrderOfTheJob() {
        LaunchRun run = run();

        run.play();

        assertEquals(List.of(), run.checks().failed(), run.checks().results().toString());
    }

    @Test
    void warnsInTheRunsSummaryWhenItStartsTheGameOnceMore() {
        stalls = true;
        LaunchRun run = run();
        PrintStream before = System.out;
        ByteArrayOutputStream printed = new ByteArrayOutputStream();
        System.setOut(new PrintStream(printed, true, StandardCharsets.UTF_8));
        try {
            run.ends();
        } finally {
            System.setOut(before);
        }

        assertEquals(List.of(), run.checks().failed(), run.checks().results().toString());
        List<String> warnings = printed.toString(StandardCharsets.UTF_8).lines()
                .filter(line -> line.startsWith("::warning::")).toList();
        assertEquals(1, warnings.size(), warnings.toString());
        assertTrue(warnings.getFirst().contains("serverIsClosedWhileTheGameIsPlayed")
                || warnings.getFirst().contains("serverIs"), warnings.getFirst());
        assertTrue(warnings.getFirst().contains("configured%0Acan't process packet ServerboundKeepAlivePacket 100%25"),
                warnings.getFirst());
    }

    @Test
    void passesPlayWhenEveryOtherAnswerIsNotConfirmed() {
        unconfirmed = true;
        LaunchRun run = run();

        run.play();

        assertEquals(List.of(), run.checks().failed(), run.checks().results().toString());
    }

    @Test
    void passesTheEndsWhenEveryOtherAnswerIsNotConfirmed() {
        unconfirmed = true;
        LaunchRun run = run();

        run.ends();

        assertEquals(List.of(), run.checks().failed(), run.checks().results().toString());
    }

    @Test
    void passesEveryPartOfTheEndsInTheOrderOfTheJob() {
        LaunchRun run = run();

        run.ends();

        assertEquals(List.of(), run.checks().failed(), run.checks().results().toString());
        assertTrue(run.checks().notes().containsKey("longestSecondsFromTheEndToTheGameGone"));
    }

    @Test
    void passesEveryPartOfAPersonsGamesInTheOrderOfTheJob() {
        LaunchRun run = run();

        run.persons();

        assertEquals(List.of(), run.checks().failed(), run.checks().results().toString());
    }

    @Test
    void failsAGameThatStaysLongerThanTheLimitAfterTheServerEnded() {
        lingerMillis = 700;
        LaunchRun run = run();

        run.ends();

        assertTrue(run.checks().failed().contains("serverIsClosedWhileTheGameIsPlayed"),
                run.checks().results().toString());
    }

    @Test
    void doesNotCountTheTimeTheServerTakesToCloseAsTimeOfTheGame() {
        closingMillis = 600;
        LaunchRun run = run();

        run.ends();

        assertEquals(List.of(), run.checks().failed(), run.checks().results().toString());
        Map<String, Object> notes = run.checks().notes();
        assertTrue((double) notes.get("longestSecondsFromTheEndToTheGameGone") < 0.4, notes.toString());
        assertTrue((double) notes.get("longestSecondsToEndTheServer") >= 0.6, notes.toString());
    }

    @Test
    void failsAServerThatTakesLongerThanTheLimitToEnd() {
        closingMillis = 1_700;
        LaunchRun run = run();
        Mcp server = server(true);

        SmokeException failed = assertThrows(SmokeException.class, () -> run.endAndTime(server, false));

        assertTrue(failed.getMessage().startsWith("the MCP server took "), failed.getMessage());
    }

    @Test
    void timesAGameThatStartsWhileTheServerEnds() {
        closingMillis = 200;
        lingerMillis = 700;
        whileClosing = () -> endByTheMod(startGame());
        LaunchRun run = run();
        Mcp server = server(true);

        SmokeException failed = assertThrows(SmokeException.class, () -> run.endAndTime(server, false));

        assertTrue(failed.getMessage().startsWith("the game was gone only "), failed.getMessage());
    }
}
