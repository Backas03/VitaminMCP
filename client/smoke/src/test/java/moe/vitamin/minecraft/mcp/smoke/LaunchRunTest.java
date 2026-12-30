package moe.vitamin.minecraft.mcp.smoke;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class LaunchRunTest {

    private static final String PLAYER = "MarkerClient";
    private static final LaunchRun.Limits SHORT = new LaunchRun.Limits(Duration.ofSeconds(2),
            Duration.ofMillis(300), Duration.ofMillis(200), Duration.ofMillis(300), Duration.ZERO,
            Duration.ofSeconds(1), Duration.ofSeconds(1), Duration.ofMillis(100));

    @TempDir
    Path folder;

    private final Set<String> online = new HashSet<>();
    private final List<String> commands = new ArrayList<>();
    private Runnable onTransfer = () -> {
    };
    private int transferPort;
    private String status = "ready";
    private final List<String> first = new ArrayList<>();
    private Path game;
    private Path minecraft;
    private Hands hands;

    private final Transport server = new Transport() {
        @Override
        public void run(List<String> run) {
            commands.addAll(run);
            for (String command : run) {
                if (command.startsWith("transfer ")) {
                    transferPort = Integer.parseInt(command.split(" ")[2]);
                    online.remove(PLAYER);
                    onTransfer.run();
                }
            }
        }

        @Override
        public void awaitPlayer(String name) {
            Checks.require(online.contains(name), name + " never joined");
        }

        @Override
        public void awaitPlayerAt(String name, double x, double y, double z) {
        }

        @Override
        public void awaitBlock(int x, int y, int z, String block) {
        }

        @Override
        public void awaitTicks(int ticks) {
        }

        @Override
        public boolean reaches(String condition, Duration within) {
            if (condition.startsWith("execute ") || !condition.startsWith("entity @a[name=")) {
                throw new SmokeException("syntax error after execute if: " + condition);
            }
            return online.contains(condition.substring("entity @a[name=".length()).split("[,\\]]")[0]);
        }

        @Override
        public void close() {
        }
    };

    private final Mcp mcp = new Mcp() {
        @Override
        public List<String> tools() {
            return List.of();
        }

        @Override
        public Mcp.Reply call(String tool, Map<String, Object> arguments) {
            if (tool.equals("bot_spawn")) {
                online.add((String) arguments.get("name"));
                return new Mcp.Reply(false, "{}", List.of());
            }
            if (tool.equals("session_reset")) {
                online.remove(PLAYER);
                return new Mcp.Reply(false, "{}", List.of());
            }
            if (!first.isEmpty()) {
                return new Mcp.Reply(false, "{\"status\":\"" + first.removeFirst() + "\"}", List.of());
            }
            if (status.equals("player_online")) {
                return new Mcp.Reply(true, "player_online: on the server", List.of());
            }
            return new Mcp.Reply(false, "{\"status\":\"" + status + "\"}", List.of());
        }

        @Override
        public void close() {
        }
    };

    private final LaunchCalls calls = new LaunchCalls(mcp, "marker");

    @BeforeEach
    void layOut() throws IOException {
        game = folder.resolve("instances/vitaminmcp-a/minecraft");
        Files.createDirectories(game.resolve("logs"));
        minecraft = folder.resolve("home/.minecraft");
    }

    private LaunchRun run() {
        Spec spec = new Spec(Map.of("server", Map.of("username", PLAYER), "clientOptions", Map.of("values", Map.of())));
        return new LaunchRun(spec, null, new StandInData(folder.resolve("MultiMC")),
                new LaunchRun.Site(server, 1, 2, null), folder, folder, hands, false, minecraft, SHORT);
    }

    private void games(String... lines) throws IOException {
        Files.write(folder.resolve("stand-in.games"), List.of(lines));
    }

    private void log(String... lines) throws IOException {
        Files.write(game.resolve("logs/latest.log"), List.of(lines));
    }

    private static final String ENDED = "VitaminMCP started this game and ends it now: refused";

    private void connect() {
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(InetAddress.getByAddress(new byte[] {127, 0, 0, 1}), transferPort));
        } catch (IOException e) {
            throw new SmokeException(e.toString());
        }
    }

    private void aliveGame() throws IOException {
        games("started " + ProcessHandle.current().pid());
    }

    @Test
    void asksForThePictureAgainWhenTheGameCouldNotBeConfirmed() throws IOException {
        first.add("not_confirmed");
        LaunchRun run = new LaunchRun(Spec.load(Path.of(System.getProperty("smoke.spec"))), null,
                new StandInData(folder.resolve("MultiMC")), new LaunchRun.Site(server, 1, 2, null), folder, folder,
                hands, false, minecraft, SHORT);

        SmokeException failed = assertThrows(SmokeException.class, () -> run.markers.show(calls));
        assertTrue(failed.getMessage().contains("no file"), failed.getMessage());
    }

    @Test
    void passesATransferThatLeavesTheGameAliveAndOffTheServer() throws IOException {
        online.add(PLAYER);
        aliveGame();
        status = "not_on_server";

        run().transfer(calls);
    }

    @Test
    void failsATransferAfterWhichTheGameDied() throws IOException {
        online.add(PLAYER);
        games("started 999999999", "ended 999999999 0");
        status = "not_on_server";

        SmokeException failed = assertThrows(SmokeException.class, () -> run().transfer(calls));
        assertTrue(failed.getMessage().contains("alive"), failed.getMessage());
    }

    @Test
    void failsATransferTheGameFollows() throws IOException {
        online.add(PLAYER);
        aliveGame();
        status = "not_on_server";
        onTransfer = this::connect;

        SmokeException failed = assertThrows(SmokeException.class, () -> run().transfer(calls));
        assertTrue(failed.getMessage().contains("connected"), failed.getMessage());
    }

    @Test
    void passesAKickAfterWhichThePlayerStaysAway() throws IOException {
        status = "not_on_server";

        run().kicked(calls);

        assertTrue(commands.contains("kick " + PLAYER), commands.toString());
    }

    @Test
    void failsAGameThatJoinsAgainAfterAKick() {
        online.add(PLAYER);
        status = "not_on_server";

        assertThrows(SmokeException.class, () -> run().kicked(calls));
    }

    private void refusedStart(String... logged) throws IOException {
        status = "player_online";
        games("started 999999999", "ended 999999999 0");
        log(logged);
    }

    @Test
    void passesARefusedStartWithoutAWindowThatLeavesTheBot() throws IOException {
        refusedStart(ENDED);
        LaunchRun run = run();
        run.forget = () -> {
        };

        run.playerOnline(mcp, calls);
    }

    @Test
    void failsARefusedStartThatHadOpenedItsWindow() throws IOException {
        refusedStart("Backend library: LWJGL version 3.3.3", ENDED);
        LaunchRun run = run();
        run.forget = () -> {
        };

        assertThrows(SmokeException.class, () -> run.playerOnline(mcp, calls));
    }

    @Test
    void failsAGameThatEndedWithoutTheModSayingSo() throws IOException {
        games("started 999999999", "ended 999999999 0");
        log("Stopping!");

        assertThrows(SmokeException.class, () -> run().endedByTheMod());
    }

    @Test
    void failsAGameThatLeftACrashReport() throws IOException {
        games("started 999999999", "ended 999999999 0");
        log(ENDED);
        Files.createDirectories(game.resolve("crash-reports"));
        Files.writeString(game.resolve("crash-reports/crash.txt"), "boom");

        SmokeException failed = assertThrows(SmokeException.class, () -> run().endedByTheMod());
        assertTrue(failed.getMessage().contains("crash"), failed.getMessage());
    }

    @Test
    void failsWhileAGameStillRuns() throws IOException {
        aliveGame();
        log(ENDED);

        assertThrows(SmokeException.class, () -> run().endedByTheMod());
    }

    @Test
    void failsWhenTheMinecraftFolderOfThePersonChanged() throws IOException {
        Files.createDirectories(minecraft);
        Files.writeString(minecraft.resolve("options.txt"), "a");
        LaunchRun run = run();
        Map<String, String> before = run.minecraftFolder();
        Files.writeString(minecraft.resolve("options.txt"), "b");

        assertThrows(SmokeException.class, () -> run.requireUntouched(before));
    }

    @Test
    void passesAMinecraftFolderThatIsStillNotThere() throws IOException {
        LaunchRun run = run();

        run.requireUntouched(run.minecraftFolder());

        assertEquals(Map.of(), run.minecraftFolder());
    }

    private Mcp acting(Mcp.Reply held, int tapsBeforeItEnds, int[] taps) {
        return new Mcp() {
            @Override
            public List<String> tools() {
                return List.of();
            }

            @Override
            public Mcp.Reply call(String tool, Map<String, Object> arguments) {
                return new Mcp.Reply(false, "{}", List.of());
            }

            @Override
            public Mcp.Pending begin(String tool, Map<String, Object> arguments) {
                return new Mcp.Pending() {
                    @Override
                    public boolean done() {
                        return taps[0] >= tapsBeforeItEnds;
                    }

                    @Override
                    public Mcp.Reply await() {
                        return held;
                    }

                    @Override
                    public void cancel() {
                    }
                };
            }

            @Override
            public void close() {
            }
        };
    }

    private Hands counting(int[] taps) {
        return new Hands() {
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
                taps[0]++;
            }

            @Override
            public void click(int x, int y) {
            }

            @Override
            public void resizeGame(int width, int height) {
            }
        };
    }

    @Test
    void pressesEscWhileTheLongActionRunsUntilItEnds() {
        online.add(PLAYER);
        int[] taps = {0};
        hands = counting(taps);

        run().escapeStops(acting(new Mcp.Reply(true, "cancelled: the person pressed Esc", List.of()), 3, taps));

        assertEquals(3, taps[0]);
    }

    @Test
    void failsWhenTheLongActionEndsAsIfNothingHadHappened() {
        online.add(PLAYER);
        int[] taps = {0};
        hands = counting(taps);
        Mcp mcp = acting(new Mcp.Reply(false, "{}", List.of()), 1, taps);

        assertThrows(SmokeException.class, () -> run().escapeStops(mcp));
    }

    @Test
    void tellsTheStandInTheNameItLooksFor() throws IOException {
        Files.writeString(folder.resolve("stand-in.json"), "{}");

        run().prepare();

        assertTrue(Files.readString(folder.resolve("stand-in.json")).contains(PLAYER));
    }

    @Test
    void failsACheckDuringWhichTheMinecraftFolderChanged() throws IOException {
        games();
        Files.createDirectories(minecraft);
        LaunchRun run = run();

        run.check("writes", () -> Files.writeString(minecraft.resolve("servers.dat"), "a"));

        assertEquals(List.of("writes"), run.checks().failed());
    }

    private LaunchCalls answering(Mcp.Reply reply) {
        return new LaunchCalls(new Mcp() {
            @Override
            public List<String> tools() {
                return List.of();
            }

            @Override
            public Mcp.Reply call(String tool, Map<String, Object> arguments) {
                return reply;
            }

            @Override
            public void close() {
            }
        }, "marker");
    }

    @Test
    void passesARefusalForWantOfADisplayThatStartsNothing() {
        run().noDisplay(answering(new Mcp.Reply(true, "launch_failed: neither DISPLAY nor WAYLAND_DISPLAY",
                List.of())));
    }

    @Test
    void failsAStartThatIsTakenWithoutADisplay() {
        LaunchCalls taken = answering(new Mcp.Reply(false, "{\"status\":\"waiting_for_launcher\"}", List.of()));

        assertThrows(SmokeException.class, () -> run().noDisplay(taken));
    }

    @Test
    void doesNotPressEscBeforeTheLongActionIsSeenToRun() {
        int[] taps = {0};
        hands = counting(taps);
        Mcp mcp = acting(new Mcp.Reply(true, "cancelled: the person pressed Esc", List.of()), 1, taps);

        SmokeException failed = assertThrows(SmokeException.class, () -> run().escapeStops(mcp));
        assertTrue(failed.getMessage().contains("not known to run"), failed.getMessage());
        assertEquals(0, taps[0]);
    }

    @Test
    void endsAGameThatAnEarlierCheckLeftAndSaysSo() throws IOException {
        aliveGame();
        LaunchRun run = run();
        List<Long> ended = new ArrayList<>();
        run.kill = ended::add;

        run.starting("next", () -> {
        });

        assertEquals(List.of(ProcessHandle.current().pid()), ended);
        assertTrue(run.checks().notes().toString().contains("next"), run.checks().notes().toString());
    }
}
