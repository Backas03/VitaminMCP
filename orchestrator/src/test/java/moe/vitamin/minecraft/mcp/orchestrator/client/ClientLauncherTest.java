package moe.vitamin.minecraft.mcp.orchestrator.client;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.EOFException;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.net.ConnectException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.FileTime;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import moe.vitamin.minecraft.mcp.contract.client.LaunchAddress;
import moe.vitamin.minecraft.mcp.contract.client.LaunchTicket;
import moe.vitamin.minecraft.mcp.contract.client.LifelineLine;
import moe.vitamin.minecraft.mcp.contract.client.PersonStop;
import moe.vitamin.minecraft.mcp.orchestrator.client.ClientLauncher.Limits;
import moe.vitamin.minecraft.mcp.orchestrator.client.ClientLauncher.Phase;
import moe.vitamin.minecraft.mcp.orchestrator.client.ClientLauncher.PlayerCheck;
import moe.vitamin.minecraft.mcp.orchestrator.client.ClientLauncher.Request;
import moe.vitamin.minecraft.mcp.orchestrator.client.ClientLauncher.Status;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

@Timeout(90)
class ClientLauncherTest {

    private static final Limits QUICK = new Limits(
            Duration.ofMillis(100), Duration.ofMillis(50), Duration.ofSeconds(60), Duration.ofSeconds(30),
            Duration.ofSeconds(30), Duration.ofSeconds(5), Duration.ofSeconds(5), Duration.ofMillis(300),
            Duration.ofMillis(400), Duration.ofSeconds(10));
    private static final Duration SOON = Duration.ofSeconds(20);
    private static final UUID PLAYER = UUID.fromString("0f9b7a52-3c41-4d8e-9a6b-1c2d3e4f5a6b");
    private static final PlayerCheck NOBODY = (player, name) -> false;

    @TempDir
    Path temporary;

    private final BlockingQueue<List<String>> asks = new LinkedBlockingQueue<>();
    private final List<ClientLauncher> launchers = new ArrayList<>();
    private final List<AutoCloseable> opened = new ArrayList<>();
    private volatile OptionalInt exit = OptionalInt.empty();
    private Stage stage;

    @BeforeEach
    void setUp() throws IOException {
        stage = new Stage(temporary);
    }

    @AfterEach
    void tearDown() throws Exception {
        launchers.forEach(ClientLauncher::close);
        for (AutoCloseable resource : opened) {
            resource.close();
        }
        stage.close();
    }

    private ClientLauncher launcher(Limits limits) {
        return launcher(() -> true, limits);
    }

    private ClientLauncher launcher(ClientLauncher.Rights rights, Limits limits) {
        return launcher(rights, this::ask, GameProcess::end, limits);
    }

    private ClientLauncher launcher(ClientLauncher.Rights rights, ClientLauncher.Starter starter,
            ClientLauncher.Ending ending, Limits limits) {
        ClientLauncher launcher = new ClientLauncher(
                stage.executable.toString(), null, rights, starter, ending, limits);
        launchers.add(launcher);
        return launcher;
    }

    private ClientLauncher.Started ask(Path executable, List<String> arguments) {
        assertEquals(stage.executable, executable);
        asks.add(arguments);
        return () -> exit;
    }

    private Request request(String session, boolean control, PlayerCheck check) {
        return new Request(session, 25565, "1.21.8", stage.modJar, control, check);
    }

    private LaunchTicket asked() throws Exception {
        List<String> arguments = asks.poll(SOON.toSeconds(), TimeUnit.SECONDS);
        assertEquals(List.of("--launch", "vitaminmcp-1.21.8-fabric-0.20.1", "--server"), arguments.subList(0, 3));
        assertEquals(4, arguments.size());
        return LaunchTicket.take(LaunchAddress.launchId(arguments.get(3)).orElseThrow());
    }

    private Process process(List<String> command) throws IOException {
        Process process = new ProcessBuilder(command).start();
        opened.add(() -> {
            process.destroyForcibly();
            assertTrue(process.waitFor(20, TimeUnit.SECONDS));
        });
        return process;
    }

    private Process javaProcess() throws IOException {
        return process(StandIn.java(StandIn.gameClassPath(), "sleep"));
    }

    private Game game(LaunchTicket ticket) throws IOException {
        Game game = new Game(ticket);
        opened.add(game);
        return game;
    }

    private Game joined(LaunchTicket ticket, Process process) throws IOException {
        Game game = game(ticket);
        game.introduce(process);
        assertEquals(new LifelineLine.Start(), game.hear());
        game.say(new LifelineLine.Joining());
        assertEquals(new LifelineLine.Join(), game.hear());
        return game;
    }

    private static Status until(ClientLauncher launcher, Phase phase) throws InterruptedException {
        long until = System.nanoTime() + SOON.toNanos();
        Status status = launcher.status();
        while (status.phase() != phase && System.nanoTime() < until) {
            status = launcher.await(Duration.ofMillis(100));
        }
        assertEquals(phase, status.phase(), status.message());
        return status;
    }

    private static LaunchException failure(ClientLauncher launcher, LaunchError error) throws InterruptedException {
        LaunchException failure = until(launcher, Phase.FAILED).failure().orElseThrow();
        assertEquals(error, failure.error(), failure.getMessage());
        return failure;
    }

    private static LaunchException refused(ClientLauncher launcher, Request request, LaunchError error) {
        LaunchException refused = assertThrows(LaunchException.class, () -> launcher.begin(request));
        assertEquals(error, refused.error(), refused.getMessage());
        return refused;
    }

    private static void gone(Process process) throws InterruptedException {
        assertTrue(process.waitFor(SOON.toSeconds(), TimeUnit.SECONDS), "the game is still there");
    }

    private static void assertClosed(Game game) {
        assertThrows(IOException.class, game::hear);
    }

    private void assertShut(LaunchTicket ticket) throws Exception {
        long end = System.nanoTime() + SOON.toNanos();
        while (true) {
            try {
                game(ticket).close();
            } catch (ConnectException refused) {
                return;
            }
            assertTrue(System.nanoTime() < end, "the port of the launcher is still open");
            Thread.sleep(20);
        }
    }

    @Test
    void theLimitsAreThoseOfTheDesign() {
        assertEquals(new Limits(Duration.ofSeconds(3), Duration.ofSeconds(1), Duration.ofSeconds(60),
                Duration.ofMinutes(15), Duration.ofMinutes(2), Duration.ofSeconds(5), Duration.ofSeconds(10),
                Duration.ofSeconds(8), Duration.ofSeconds(5), Duration.ofSeconds(15)), Limits.USUAL);
    }

    @Test
    void aGameGoesFromTheRequestToTheServerAndEndsWithStop() throws Exception {
        List<String> checked = new ArrayList<>();
        ClientLauncher launcher = launcher(QUICK);
        Status begun = launcher.begin(request("a", true, (player, name) -> {
            checked.add(name + " " + player);
            return false;
        }));
        assertEquals(Phase.WAITING_FOR_LAUNCHER, begun.phase());
        assertTrue(begun.control());

        LaunchTicket ticket = asked();
        assertEquals(25565, ticket.serverPort());
        assertTrue(ticket.control());
        assertEquals(stage.home.resolve(".vitaminmcp"), ticket.home());

        Process process = javaProcess();
        Game game = game(ticket);
        game.introduce(process);
        assertEquals(new LifelineLine.Start(), game.hear());
        Status starting = until(launcher, Phase.STARTING);
        assertEquals(Optional.of(new ClientLauncher.Player(PLAYER, "Some Player")), starting.player());

        UUID instanceId = UUID.randomUUID();
        game.say(new LifelineLine.Instance(instanceId));
        game.say(new LifelineLine.Joining());
        assertEquals(new LifelineLine.Join(), game.hear());
        Status joining = until(launcher, Phase.JOINING);
        assertEquals(Optional.of(instanceId), joining.instanceId());
        assertEquals(List.of("Some Player " + PLAYER, "Some Player " + PLAYER), checked);

        Status stopped = launcher.stop();

        assertEquals(Phase.STOPPED, stopped.phase());
        assertClosed(game);
        gone(process);
        assertEquals(Optional.empty(), PersonStop.last());
        assertEquals(0, asks.size());
        assertEquals(Phase.WAITING_FOR_LAUNCHER, launcher.begin(request("b", false, NOBODY)).phase());
    }

    @Test
    void theTicketBelongsToThisUserAlone() throws Exception {
        launcher(QUICK).begin(request("a", false, NOBODY));
        List<String> arguments = asks.poll(SOON.toSeconds(), TimeUnit.SECONDS);

        Stage.assertPrivate(LaunchTicket.fileFor(LaunchAddress.launchId(arguments.getLast()).orElseThrow()));
    }

    @Test
    void theStartOfTheProcessIsSeenBeforeTheModAnswers() throws Exception {
        ClientLauncher launcher = launcher(QUICK);
        launcher.begin(request("a", false, NOBODY));
        asked();
        startSign();

        assertEquals(Phase.STARTING, launcher.await(SOON).phase());
    }

    private void startSign() throws IOException {
        Path settings = stage.instances.resolve("vitaminmcp-1.21.8-fabric-0.20.1").resolve("instance.cfg");
        Files.writeString(settings, Files.readString(settings) + "lastLaunchTime=1766700000000\n");
        Files.setLastModifiedTime(settings, FileTime.fromMillis(System.currentTimeMillis() + 5000));
    }

    @Test
    void theGameSecretIsTakenOnceAndOnlyWhenItIsRight() throws Exception {
        ClientLauncher launcher = launcher(QUICK);
        launcher.begin(request("a", false, NOBODY));
        LaunchTicket ticket = asked();
        Game second = game(ticket);
        Game wrong = game(ticket);
        wrong.say(new LifelineLine.GameSecret(ticket.serverSecret()));
        assertClosed(wrong);
        Game other = game(ticket);
        other.say(new LifelineLine.Start());
        assertClosed(other);
        Game noise = game(ticket);
        noise.socket.getOutputStream().write("GET / HTTP/1.1\r\n\r\n".getBytes(StandardCharsets.UTF_8));
        assertClosed(noise);

        Game first = game(ticket);
        first.say(new LifelineLine.GameSecret(ticket.gameSecret()));
        assertEquals(new LifelineLine.ServerSecret(ticket.serverSecret()), first.hear());
        second.say(new LifelineLine.GameSecret(ticket.gameSecret()));
        assertClosed(second);
        assertShut(ticket);

        Process process = javaProcess();
        first.say(told(process));
        assertEquals(new LifelineLine.Start(), first.hear());
    }

    @Test
    void theSecretOfAnEarlierStartIsWorthNothing() throws Exception {
        ClientLauncher launcher = launcher(QUICK);
        launcher.begin(request("a", false, NOBODY));
        LaunchTicket earlier = asked();
        launcher.stop();
        assertShut(earlier);

        launcher.begin(request("a", false, NOBODY));
        LaunchTicket now = asked();
        assertFalse(earlier.launchId().equals(now.launchId()));
        Game late = game(now);
        late.say(new LifelineLine.GameSecret(earlier.gameSecret()));
        assertClosed(late);
        assertEquals(Phase.WAITING_FOR_LAUNCHER, launcher.status().phase());
    }

    @Test
    void aConnectionThatSaysTooLittleIsClosedAfterTheWholeTime() throws Exception {
        Limits limits = new Limits(QUICK.notice(), QUICK.poll(), QUICK.person(), QUICK.launcher(), QUICK.connection(),
                Duration.ofSeconds(1), QUICK.playerCheck(), QUICK.ending(), QUICK.handover(),
                QUICK.longestHandover());
        ClientLauncher launcher = launcher(limits);
        launcher.begin(request("a", false, NOBODY));
        LaunchTicket ticket = asked();

        Game silent = game(ticket);
        Game slow = game(ticket);
        long begun = System.nanoTime();
        CompletableFuture<Void> dripping = CompletableFuture.runAsync(() -> assertThrows(IOException.class, () -> {
            while (true) {
                slow.socket.getOutputStream().write('g');
                Thread.sleep(200);
            }
        }));
        assertClosed(silent);
        assertClosed(slow);
        Duration took = Duration.ofNanos(System.nanoTime() - begun);
        assertTrue(took.compareTo(Duration.ofSeconds(15)) < 0, took.toString());
        assertTrue(took.compareTo(Duration.ofMillis(500)) > 0, took.toString());
        dripping.get(20, TimeUnit.SECONDS);

        assertEquals(Phase.WAITING_FOR_LAUNCHER, launcher.status().phase());
    }

    @Test
    void afterTheSecretTheGameHasToNameItselfInTime() throws Exception {
        Limits limits = new Limits(QUICK.notice(), QUICK.poll(), QUICK.person(), QUICK.launcher(), QUICK.connection(),
                Duration.ofMillis(500), QUICK.playerCheck(), QUICK.ending(), QUICK.handover(),
                QUICK.longestHandover());
        ClientLauncher launcher = launcher(limits);
        launcher.begin(request("a", false, NOBODY));
        LaunchTicket ticket = asked();
        Game game = game(ticket);
        game.say(new LifelineLine.GameSecret(ticket.gameSecret()));
        assertEquals(new LifelineLine.ServerSecret(ticket.serverSecret()), game.hear());

        assertEquals(new LifelineLine.Refused("launch_failed"), game.hear());
        failure(launcher, LaunchError.LAUNCH_FAILED);
    }

    @Test
    void onlyAJavaProcessStartedAfterTheRequestIsTheGame() throws Exception {
        Process earlier = javaProcess();
        Process gone = javaProcess();
        gone.destroyForcibly();
        gone(gone);
        long now = Instant.now().toEpochMilli();
        List<Callable<LifelineLine.Game>> impostors = List.of(
                () -> told(earlier),
                () -> new LifelineLine.Game(gone.pid(), now, PLAYER, "Some Player"),
                () -> new LifelineLine.Game(ProcessHandle.current().pid(), now, PLAYER, "Some Player"),
                () -> told(process(List.of(SystemTool.path("sort")))),
                () -> {
                    LifelineLine.Game later = told(javaProcess());
                    return new LifelineLine.Game(later.pid(), later.started() - 3000, PLAYER, "Some Player");
                });
        for (Callable<LifelineLine.Game> impostor : impostors) {
            ClientLauncher launcher = launcher(QUICK);
            launcher.begin(request("a", false, NOBODY));
            LaunchTicket ticket = asked();
            Game game = game(ticket);
            game.say(new LifelineLine.GameSecret(ticket.gameSecret()));
            game.hear();
            LifelineLine.Game told = impostor.call();
            game.say(told);

            assertEquals(new LifelineLine.Refused("launch_failed"), game.hear(), told.toString());
            assertClosed(game);
            failure(launcher, LaunchError.LAUNCH_FAILED);
            assertEquals(Phase.STOPPED, launcher.stop().phase());
            assertEquals(Optional.empty(), PersonStop.last());
        }
        assertTrue(earlier.isAlive());
    }

    @Test
    void aPlayerWhoIsOnTheServerIsNeverPutOut() throws Exception {
        ClientLauncher launcher = launcher(QUICK);
        launcher.begin(request("a", false, (player, name) -> true));
        LaunchTicket ticket = asked();
        Process process = javaProcess();
        Game game = game(ticket);
        game.introduce(process);

        assertEquals(new LifelineLine.Refused("player_online"), game.hear());
        assertClosed(game);
        assertTrue(failure(launcher, LaunchError.PLAYER_ONLINE).getMessage().contains("Some Player"));
        gone(process);
        assertEquals(Optional.empty(), PersonStop.last());
    }

    @Test
    void aPlayerWhoCameWhileTheGameStartedIsNotPutOutEither() throws Exception {
        CountDownLatch came = new CountDownLatch(1);
        ClientLauncher launcher = launcher(QUICK);
        launcher.begin(request("a", false, (player, name) -> came.getCount() == 0));
        LaunchTicket ticket = asked();
        Process process = javaProcess();
        Game game = game(ticket);
        game.introduce(process);
        assertEquals(new LifelineLine.Start(), game.hear());

        came.countDown();
        game.say(new LifelineLine.Joining());

        assertEquals(new LifelineLine.Refused("player_online"), game.hear());
        failure(launcher, LaunchError.PLAYER_ONLINE);
        gone(process);
    }

    @Test
    void aServerThatDoesNotAnswerCountsAsARefusal() throws Exception {
        CountDownLatch never = new CountDownLatch(1);
        Limits limits = new Limits(QUICK.notice(), QUICK.poll(), QUICK.person(), QUICK.launcher(), QUICK.connection(),
                QUICK.line(), Duration.ofMillis(300), QUICK.ending(), QUICK.handover(),
                QUICK.longestHandover());
        List<PlayerCheck> checks = List.of(
                (player, name) -> {
                    throw new IOException("no answer");
                },
                (player, name) -> never.await(60, TimeUnit.SECONDS));
        for (PlayerCheck check : checks) {
            ClientLauncher launcher = launcher(limits);
            launcher.begin(request("a", false, check));
            LaunchTicket ticket = asked();
            Game game = game(ticket);
            game.introduce(javaProcess());

            assertEquals(new LifelineLine.Refused("launch_failed"), game.hear());
            assertTrue(failure(launcher, LaunchError.LAUNCH_FAILED).getMessage().contains("did not say"));
            launcher.stop();
        }
        never.countDown();
    }

    @Test
    void aGameThatEndsByItselfCountsAsStoppedByThePerson() throws Exception {
        ClientLauncher launcher = launcher(QUICK);
        launcher.begin(request("a", false, NOBODY));
        LaunchTicket ticket = asked();
        Process process = javaProcess();
        Game game = joined(ticket, process);

        game.close();

        failure(launcher, LaunchError.GAME_EXITED);
        launcher.stop();
        gone(process);
        assertTrue(PersonStop.left(Instant.now()).isPositive());
        refused(launcher, request("a", false, NOBODY), LaunchError.PERSON_STOPPED);
        LaunchException again = refused(launcher(QUICK), request("b", false, NOBODY), LaunchError.PERSON_STOPPED);
        assertTrue(again.getMessage().contains("Ask the person"), again.getMessage());

        PersonStop.write(Instant.now().minusSeconds(61));
        refused(launcher, request("a", false, NOBODY), LaunchError.PERSON_STOPPED);
        assertEquals(Phase.WAITING_FOR_LAUNCHER, launcher(QUICK).begin(request("a", false, NOBODY)).phase());
    }

    @Test
    void aStopThatCannotBeWrittenHoldsAsWell() throws Exception {
        ClientLauncher launcher = launcher(QUICK);
        launcher.begin(request("a", false, NOBODY));
        Game game = joined(asked(), javaProcess());

        System.setProperty("user.home", stage.modJar.toString());
        try {
            game.close();
            failure(launcher, LaunchError.GAME_EXITED);
            launcher.stop();
        } finally {
            System.setProperty("user.home", stage.home.toString());
        }

        assertEquals(Optional.empty(), PersonStop.last());
        refused(launcher, request("a", false, NOBODY), LaunchError.PERSON_STOPPED);
    }

    @Test
    void aStopThatComesWhileTheStartIsPreparedHolds() throws Exception {
        ClientLauncher launcher = launcher(() -> {
            PersonStop.write(Instant.now());
            return true;
        }, QUICK);

        refused(launcher, request("a", false, NOBODY), LaunchError.PERSON_STOPPED);

        assertEquals(List.of("My World"), Stage.names(stage.instances));
        PersonStop.write(Instant.EPOCH);
        assertEquals(Phase.WAITING_FOR_LAUNCHER, launcher(QUICK).begin(request("a", false, NOBODY)).phase());
    }

    @Test
    void aGameThatCannotBeEndedIsNotToldAsClosedAndKeepsTheLock() throws Exception {
        List<String> meanwhile = new ArrayList<>();
        ClientLauncher[] itself = new ClientLauncher[1];
        ClientLauncher launcher = launcher(() -> true, this::ask, (game, patience) -> {
            meanwhile.add(itself[0].status().message());
            return false;
        }, QUICK);
        itself[0] = launcher;
        launcher.begin(request("a", false, NOBODY));
        LaunchTicket ticket = asked();
        Process process = javaProcess();
        joined(ticket, process);

        Status stopped = launcher.stop();
        assertEquals(List.of("The game is being closed."), meanwhile);

        assertEquals(Phase.STOPPED, stopped.phase());
        assertTrue(stopped.message().contains("may still be open"), stopped.message());
        assertFalse(stopped.message().contains("was closed"), stopped.message());
        assertEquals(stopped.message(), launcher.stop().message());
        assertTrue(refused(launcher, request("a", false, NOBODY), LaunchError.BUSY).getMessage()
                .contains("may still be open"));
        refused(launcher(QUICK), request("b", false, NOBODY), LaunchError.BUSY);

        process.destroyForcibly();
        gone(process);
        assertEquals("The game was closed. MultiMC stays open.", launcher.status().message());
        assertEquals(Phase.WAITING_FOR_LAUNCHER, beginWhenFree(launcher).phase());
    }

    @Test
    void aRefusedGameThatCannotBeEndedIsToldAsWell() throws Exception {
        ClientLauncher launcher = launcher(() -> true, this::ask, (game, patience) -> false, QUICK);
        launcher.begin(request("a", false, (player, name) -> true));
        Game game = game(asked());
        Process process = javaProcess();
        game.introduce(process);
        assertEquals(new LifelineLine.Refused("player_online"), game.hear());

        Status stopped = launcher.stop();

        assertEquals(LaunchError.PLAYER_ONLINE, stopped.failure().orElseThrow().error());
        for (String message : List.of(stopped.message(), stopped.failure().orElseThrow().getMessage())) {
            assertTrue(message.contains("may still be open"), message);
            assertFalse(message.contains("was closed"), message);
        }

        process.destroyForcibly();
        gone(process);
        Status later = launcher.status();
        assertEquals(LaunchError.PLAYER_ONLINE, later.failure().orElseThrow().error());
        for (String message : List.of(later.message(), later.failure().orElseThrow().getMessage())) {
            assertTrue(message.contains("Some Player"), message);
            assertFalse(message.contains("may still be open"), message);
        }
    }

    private Status beginWhenFree(ClientLauncher launcher) throws Exception {
        long until = System.nanoTime() + SOON.toNanos();
        while (true) {
            try {
                return launcher.begin(request("a", false, NOBODY));
            } catch (LaunchException refused) {
                assertEquals(LaunchError.BUSY, refused.error());
                assertTrue(System.nanoTime() < until, refused.getMessage());
                Thread.sleep(20);
            }
        }
    }

    @Test
    void aStarterWithoutAnAnswerDoesNotEndAGameThatIsThere() throws Exception {
        CountDownLatch joined = new CountDownLatch(1);
        CountDownLatch given = new CountDownLatch(1);
        ClientLauncher launcher = launcher(() -> true, (executable, arguments) -> {
            ask(executable, arguments);
            try {
                joined.await(60, TimeUnit.SECONDS);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
            given.countDown();
            throw new UnknownStartException("no answer");
        }, GameProcess::end, QUICK);
        launcher.begin(request("a", false, NOBODY));
        LaunchTicket ticket = asked();
        Process process = javaProcess();
        Game game = joined(ticket, process);
        until(launcher, Phase.JOINING);
        launcher.await(Duration.ZERO);

        joined.countDown();
        assertTrue(given.await(20, TimeUnit.SECONDS));

        Status later = launcher.await(Duration.ofSeconds(1));
        assertEquals(Phase.JOINING, later.phase(), later.message());
        assertTrue(process.isAlive());
        UUID instanceId = UUID.randomUUID();
        game.say(new LifelineLine.Instance(instanceId));
        assertEquals(Optional.of(instanceId), launcher.await(SOON).instanceId());
    }

    @Test
    void anUnfinishedInstanceIsToldToThePerson() throws Exception {
        String left = "vitaminmcp-1.21.8-fabric-0.20.1.0f9b7a52-3c41-4d8e-9a6b-1c2d3e4f5a6b.tmp";
        Files.createDirectory(stage.instances.resolve(left));
        Files.createDirectory(stage.instances.resolve("vitaminmcp-notes.tmp"));

        Status begun = launcher(QUICK).begin(request("a", false, NOBODY));

        assertTrue(begun.message().contains(left), begun.message());
        assertFalse(begun.message().contains("notes"), begun.message());
        assertTrue(Files.exists(stage.instances.resolve(left)));
    }

    @Test
    void aCrowdOfSilentConnectionsTakesFewThreadsAndKeepsNoGameOut() throws Exception {
        ClientLauncher launcher = launcher(Limits.USUAL);
        launcher.begin(request("a", false, NOBODY));
        LaunchTicket ticket = asked();
        for (int i = 0; i < 30; i++) {
            game(ticket);
        }
        long most = 0;
        for (int i = 0; i < 20; i++) {
            most = Math.max(most, Thread.getAllStackTraces().keySet().stream()
                    .filter(thread -> thread.getName().equals("client-launch-lifeline")).count());
            Thread.sleep(20);
        }
        assertTrue(most > 0 && most < 16, most + " threads");

        CompletableFuture<Integer> crowd = CompletableFuture.supplyAsync(() -> connectAgainAndAgain(ticket));
        Process process = javaProcess();
        long begun = System.nanoTime();
        Game game = game(ticket);
        game.introduce(process);
        assertEquals(new LifelineLine.Start(), game.hear());
        Duration took = Duration.ofNanos(System.nanoTime() - begun);

        assertTrue(took.compareTo(Duration.ofSeconds(5)) < 0, took.toString());
        process.destroyForcibly();
        assertTrue(crowd.get(60, TimeUnit.SECONDS) > 0);
    }

    private static int connectAgainAndAgain(LaunchTicket ticket) {
        List<Game> crowd = new ArrayList<>();
        try {
            while (true) {
                crowd.add(new Game(ticket));
                Thread.sleep(50);
            }
        } catch (IOException closed) {
            crowd.forEach(silent -> assertDoesNotThrow(silent::close));
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
        return crowd.size();
    }

    private FileChannel lock() throws IOException {
        return FileChannel.open(stage.root.resolve("lock"), StandardOpenOption.CREATE, StandardOpenOption.WRITE);
    }

    private Launch launch(ServerSocket door, LaunchTicket ticket, FileChannel lock, ClientLauncher.Ending ending)
            throws Exception {
        Launch launch = new Launch(request("a", false, NOBODY), MultiMc.find(stage.executable.toString(), null),
                OwnInstance.prepare(stage.instances, "1.21.8"), Optional.empty(), ticket, door, lock,
                this::ask, ending, QUICK, Optional.empty());
        opened.add(launch::stop);
        launch.begin();
        assertFalse(asks.poll(SOON.toSeconds(), TimeUnit.SECONDS).isEmpty());
        return launch;
    }

    @Test
    void aGameThatNamesItselfWhileItIsStoppedIsEndedAndToldAsWell() throws Exception {
        ServerSocket door = new ServerSocket(0, 5, InetAddress.getByAddress(new byte[] {127, 0, 0, 1}));
        LaunchTicket ticket = LaunchTicket.create(door.getLocalPort(), 25565, false, stage.home);
        FileChannel lock = lock();
        BlockingQueue<Long> ended = new LinkedBlockingQueue<>();
        Launch launch = launch(door, ticket, lock, (game, patience) -> {
            ended.add(game.pid());
            return false;
        });
        Game game = game(ticket);
        game.say(new LifelineLine.GameSecret(ticket.gameSecret()));
        game.hear();
        Process process = javaProcess();

        Status stopped;
        synchronized (launch) {
            game.say(told(process));
            Thread.sleep(1000);
            stopped = launch.stop();
        }

        assertTrue(stopped.message().contains("may still be open"), stopped.message());
        assertEquals(List.of(process.pid()), List.copyOf(ended));
        assertTrue(lock.isOpen());
        process.destroyForcibly();
        gone(process);
        long until = System.nanoTime() + SOON.toNanos();
        while (lock.isOpen() && System.nanoTime() < until) {
            Thread.sleep(20);
        }
        assertFalse(lock.isOpen());
    }

    @Test
    void oneFailedAcceptDoesNotCloseTheDoor() throws Exception {
        ServerSocket door = new ServerSocket(0, 5, InetAddress.getByAddress(new byte[] {127, 0, 0, 1})) {
            private boolean failed;

            @Override
            public Socket accept() throws IOException {
                if (!failed) {
                    failed = true;
                    throw new SocketException("No buffer space available");
                }
                return super.accept();
            }
        };
        LaunchTicket ticket = LaunchTicket.create(door.getLocalPort(), 25565, false, stage.home);
        launch(door, ticket, lock(), GameProcess::end);
        Thread.sleep(300);

        Game game = game(ticket);
        game.introduce(javaProcess());

        assertEquals(new LifelineLine.Start(), game.hear());
    }

    @Test
    void aStopThatCannotBeReadHoldsAsWell() throws Exception {
        PersonStop.write(Instant.EPOCH);
        stage.unreadable(PersonStop.file());

        refused(launcher(QUICK), request("a", false, NOBODY), LaunchError.PERSON_STOPPED);
    }

    @Test
    void aGameThatEndsBeforeItWasAllowedToStartIsAFailedLaunch() throws Exception {
        ClientLauncher launcher = launcher(QUICK);
        launcher.begin(request("a", false, NOBODY));
        LaunchTicket ticket = asked();
        Game game = game(ticket);
        game.say(new LifelineLine.GameSecret(ticket.gameSecret()));
        game.hear();
        game.close();

        failure(launcher, LaunchError.LAUNCH_FAILED);
        assertEquals(Optional.empty(), PersonStop.last());
    }

    @Test
    void linesOutOfOrderEndTheGame() throws Exception {
        List<List<LifelineLine>> wrong = List.of(
                List.of(new LifelineLine.Start()),
                List.of(new LifelineLine.Joining(), new LifelineLine.Joining()),
                List.of(new LifelineLine.Instance(UUID.randomUUID()), new LifelineLine.Instance(UUID.randomUUID())));
        for (List<LifelineLine> lines : wrong) {
            ClientLauncher launcher = launcher(QUICK);
            launcher.begin(request("a", false, NOBODY));
            LaunchTicket ticket = asked();
            Process process = javaProcess();
            Game game = game(ticket);
            game.introduce(process);
            assertEquals(new LifelineLine.Start(), game.hear());
            for (LifelineLine line : lines) {
                game.say(line);
            }

            LifelineLine answer = game.hear();
            if (answer instanceof LifelineLine.Join) {
                answer = game.hear();
            }
            assertEquals(new LifelineLine.Refused("launch_failed"), answer);
            failure(launcher, LaunchError.LAUNCH_FAILED);
            gone(process);
            launcher.stop();
            assertEquals(Optional.empty(), PersonStop.last());
        }
    }

    @Test
    void aModThatGivesUpIsToldAsThat() throws Exception {
        for (boolean named : new boolean[] {true, false}) {
            ClientLauncher launcher = launcher(QUICK);
            launcher.begin(request("a", false, NOBODY));
            LaunchTicket ticket = asked();
            Game game = game(ticket);
            if (named) {
                game.introduce(javaProcess());
                assertEquals(new LifelineLine.Start(), game.hear());
            } else {
                game.say(new LifelineLine.GameSecret(ticket.gameSecret()));
                game.hear();
            }
            game.say(new LifelineLine.Refused("mod_failed"));

            String message = failure(launcher, LaunchError.LAUNCH_FAILED).getMessage();
            assertTrue(message.contains("gave up") && message.contains("mod_failed"), message);
            assertFalse(message.contains("versions"), message);
            launcher.stop();
            assertEquals(Optional.empty(), PersonStop.last());
        }
    }

    @Test
    void stopBeforeTheGameIsThereFreesEverythingAtOnce() throws Exception {
        ClientLauncher launcher = launcher(QUICK);
        launcher.begin(request("a", false, NOBODY));
        UUID launchId = LaunchAddress.launchId(asks.poll(20, TimeUnit.SECONDS).getLast()).orElseThrow();
        assertTrue(Files.exists(LaunchTicket.fileFor(launchId)));

        Status stopped = launcher.stop();

        assertEquals(Phase.STOPPED, stopped.phase());
        assertTrue(stopped.message().contains("login window"), stopped.message());
        assertThrows(NoSuchFileException.class, () -> LaunchTicket.take(launchId));
        assertEquals(Phase.WAITING_FOR_LAUNCHER, launcher(QUICK).begin(request("b", false, NOBODY)).phase());
        assertEquals(Phase.STOPPED, launcher.status().phase());
        assertEquals(Optional.empty(), PersonStop.last());
    }

    @Test
    void stopBeforeTheRequestWentOutKeepsItFromGoingOut() throws Exception {
        Limits limits = new Limits(Duration.ofSeconds(2), QUICK.poll(), QUICK.person(), QUICK.launcher(),
                QUICK.connection(), QUICK.line(), QUICK.playerCheck(), QUICK.ending(), QUICK.handover(),
                QUICK.longestHandover());
        ClientLauncher launcher = launcher(limits);
        launcher.begin(request("a", false, NOBODY));

        launcher.stop();

        assertEquals(null, asks.poll(3, TimeUnit.SECONDS));
    }

    @Test
    void aLauncherThatIgnoresTheRequestFailsAfterTheWholeTime() throws Exception {
        Limits limits = new Limits(QUICK.notice(), QUICK.poll(), Duration.ofMillis(500), Duration.ofSeconds(4),
                QUICK.connection(), QUICK.line(), QUICK.playerCheck(), QUICK.ending(), QUICK.handover(),
                QUICK.longestHandover());
        ClientLauncher launcher = launcher(limits);
        Status begun = launcher.begin(request("a", false, NOBODY));
        assertTrue(begun.message().contains("Ask the person to look at MultiMC"), begun.message());
        UUID launchId = LaunchAddress.launchId(asks.poll(20, TimeUnit.SECONDS).getLast()).orElseThrow();
        Status waiting = launcher.await(Duration.ofMillis(900));
        assertEquals(Phase.WAITING_FOR_LAUNCHER, waiting.phase());
        assertTrue(waiting.message().contains("Tell the person to look at the MultiMC window"), waiting.message());

        String failed = failure(launcher, LaunchError.LAUNCH_FAILED).getMessage();
        assertTrue(failed.contains("login window"), failed);
        assertThrows(NoSuchFileException.class, () -> LaunchTicket.take(launchId));
        assertEquals(Phase.WAITING_FOR_LAUNCHER, launcher.begin(request("a", false, NOBODY)).phase());
    }

    @Test
    void aGameWithoutOurModFailsAfterItsOwnTime() throws Exception {
        Limits limits = new Limits(QUICK.notice(), QUICK.poll(), QUICK.person(), QUICK.launcher(),
                Duration.ofMillis(500), QUICK.line(), QUICK.playerCheck(), QUICK.ending(), QUICK.handover(),
                QUICK.longestHandover());
        ClientLauncher launcher = launcher(limits);
        launcher.begin(request("a", false, NOBODY));
        asked();
        startSign();

        String failed = failure(launcher, LaunchError.LAUNCH_FAILED).getMessage();
        assertTrue(failed.contains("ask the person to close it"), failed);
    }

    @Test
    void aLauncherThatEndsWithAnErrorIsAFailedStartAtOnce() throws Exception {
        for (int code : new int[] {127, 1, 0xC0000135}) {
            exit = OptionalInt.of(code);
            ClientLauncher launcher = launcher(QUICK);
            launcher.begin(request("a", false, NOBODY));

            String failed = failure(launcher, LaunchError.LAUNCH_FAILED).getMessage();

            for (String told : List.of("ended with code " + (code < 0 ? "0xC0000135" : code) + " ",
                    "start MultiMC by hand", "in a terminal")) {
                assertTrue(failed.contains(told), failed);
            }
            UUID launchId = LaunchAddress.launchId(asks.poll(20, TimeUnit.SECONDS).getLast()).orElseThrow();
            assertThrows(NoSuchFileException.class, () -> LaunchTicket.take(launchId));
            assertEquals(Phase.WAITING_FOR_LAUNCHER, launcher.begin(request("a", false, NOBODY)).phase());
            asks.poll(20, TimeUnit.SECONDS);
            launcher.stop();
        }
        exit = OptionalInt.empty();
        assertEquals(Phase.WAITING_FOR_LAUNCHER, launcher(QUICK).begin(request("a", false, NOBODY)).phase());
    }

    @Test
    void howTheLauncherEndsAfterItStartedTheGameDoesNotMatter() throws Exception {
        ClientLauncher launcher = launcher(QUICK);
        launcher.begin(request("a", false, NOBODY));
        LaunchTicket ticket = asked();
        startSign();
        exit = OptionalInt.of(1);
        until(launcher, Phase.STARTING);
        launcher.await(Duration.ZERO);

        assertEquals(Phase.STARTING, launcher.await(Duration.ofMillis(500)).phase());
        joined(ticket, javaProcess());
        until(launcher, Phase.JOINING);
    }

    @Test
    void aLauncherThatHandsTheRequestOverIsWaitedFor() throws Exception {
        exit = OptionalInt.of(0);
        ClientLauncher launcher = launcher(QUICK);
        launcher.begin(request("a", false, NOBODY));
        asked();

        Status later = launcher.await(QUICK.handover().multipliedBy(3));

        assertEquals(Phase.WAITING_FOR_LAUNCHER, later.phase(), later.message());
    }

    private ClientLauncher onAMac() throws IOException {
        return onAMac(QUICK);
    }

    private ClientLauncher onAMac(Limits limits) throws IOException {
        return onAMac((executable, arguments) -> () -> exit, limits);
    }

    private ClientLauncher onAMac(ClientLauncher.Starter starter, Limits limits) throws IOException {
        Path app = stage.root.resolve("MultiMC.app");
        Path program = Stage.program(Files.createDirectories(app.resolve("Contents").resolve("MacOS")).resolve("MultiMC"),
                Stage.windowsProgram());
        Files.writeString(Files.createDirectory(app.resolve("Data")).resolve("multimc.cfg"),
                "InstanceDir=" + stage.instances.toString().replace("\\", "\\\\") + "\n");
        ClientLauncher launcher = new ClientLauncher(program.toString(), null, () -> true, (executable, arguments) -> {
            asks.add(arguments);
            return starter.start(executable, arguments);
        }, GameProcess::end, limits);
        launchers.add(launcher);
        return launcher;
    }

    private static final class Told implements ClientLauncher.Started {

        private volatile OptionalInt exit = OptionalInt.empty();
        private volatile boolean closed;

        @Override
        public OptionalInt exit() {
            return exit;
        }

        @Override
        public void close() {
            closed = true;
        }
    }

    @Test
    void aMultiMcOfOursThatIsStillOpenIsSaidToBeOurs() throws Exception {
        BlockingQueue<Told> started = new LinkedBlockingQueue<>();
        ClientLauncher launcher = onAMac((executable, arguments) -> {
            Told told = new Told();
            told.exit = exit;
            started.add(told);
            return told;
        }, QUICK);
        launcher.begin(request("a", false, NOBODY));
        Told ours = started.poll(20, TimeUnit.SECONDS);
        launcher.stop();
        for (int calls = 0; calls < 2; calls++) {
            exit = OptionalInt.of(0);
            launcher.begin(request("a", false, NOBODY));
            String message = until(launcher, Phase.NOT_TAKEN).message();
            assertTrue(message.contains("the one that VitaminMCP started earlier") && message.contains("Cmd+Q"), message);
        }
        assertFalse(ours.closed);

        ours.exit = OptionalInt.of(0);
        launcher.begin(request("a", false, NOBODY));

        String message = until(launcher, Phase.NOT_TAKEN).message();
        assertTrue(message.contains("Cmd+Q"), message);
        assertFalse(message.contains("VitaminMCP started earlier"), message);
        assertTrue(ours.closed);
    }

    @Test
    void nothingIsKeptOfAStartOnceNobodyNeedsIt() throws Exception {
        Told elsewhere = new Told();
        ClientLauncher launcher = launcher(() -> true, (executable, arguments) -> {
            ask(executable, arguments);
            return elsewhere;
        }, GameProcess::end, QUICK);
        launcher.begin(request("a", false, NOBODY));
        asked();
        launcher.stop();
        until(() -> elsewhere.closed);

        Told onAMac = new Told();
        ClientLauncher mac = onAMac((executable, arguments) -> onAMac, QUICK);
        mac.begin(request("a", false, NOBODY));
        asked();
        mac.stop();
        assertFalse(onAMac.closed);
        mac.close();
        until(() -> onAMac.closed);
    }

    private static void until(BooleanSupplier reached) throws InterruptedException {
        long until = System.nanoTime() + SOON.toNanos();
        while (!reached.getAsBoolean()) {
            assertTrue(System.nanoTime() < until);
            Thread.sleep(10);
        }
    }

    private LaunchTicket notTaken(ClientLauncher launcher) throws Exception {
        exit = OptionalInt.of(0);
        launcher.begin(request("a", false, NOBODY));
        LaunchTicket ticket = asked();
        Status told = until(launcher, Phase.NOT_TAKEN);
        assertTrue(told.failure().isEmpty());
        assertTrue(told.message().contains("quit MultiMC with Cmd+Q") && told.message().contains("call again"),
                told.message());
        launcher.await(Duration.ZERO);
        return ticket;
    }

    @Test
    void theCallAfterARequestThatNobodyTookMakesANewOne() throws Exception {
        ClientLauncher launcher = onAMac();
        LaunchTicket lost = notTaken(launcher);
        refused(launcher, request("b", false, NOBODY), LaunchError.BUSY);
        assertEquals(null, asks.poll(300, TimeUnit.MILLISECONDS));
        exit = OptionalInt.empty();

        Status again = launcher.begin(request("a", false, NOBODY));

        assertEquals(Phase.WAITING_FOR_LAUNCHER, again.phase());
        LaunchTicket ticket = asked();
        assertFalse(lost.launchId().equals(ticket.launchId()));
        assertShut(lost);
        joined(ticket, javaProcess());
        until(launcher, Phase.JOINING);
    }

    @Test
    void aRequestThatNobodyTookInTheWholeTimeIsNoFailureAndTheNextCallMakesANewOne() throws Exception {
        ClientLauncher launcher = onAMac(new Limits(QUICK.notice(), QUICK.poll(), QUICK.person(), Duration.ofSeconds(4),
                QUICK.connection(), QUICK.line(), QUICK.playerCheck(), QUICK.ending(), QUICK.handover(),
                QUICK.longestHandover()));
        LaunchTicket lost = notTaken(launcher);

        assertTrue(until(launcher, Phase.STOPPED).failure().isEmpty());

        assertShut(lost);
        exit = OptionalInt.empty();
        assertEquals(Phase.WAITING_FOR_LAUNCHER, launcher.begin(request("a", false, NOBODY)).phase());
        assertFalse(lost.launchId().equals(asked().launchId()));
    }

    @Test
    void aMultiMcThatRanForAWhileAndWasClosedIsNotSaidToBeOpen() throws Exception {
        ClientLauncher launcher = onAMac(new Limits(QUICK.notice(), QUICK.poll(), QUICK.person(), QUICK.launcher(),
                QUICK.connection(), QUICK.line(), QUICK.playerCheck(), QUICK.ending(), QUICK.handover(),
                Duration.ofMillis(200)));
        launcher.begin(request("a", false, NOBODY));
        asked();
        launcher.await(Duration.ZERO);
        assertEquals(Phase.WAITING_FOR_LAUNCHER, launcher.await(Duration.ofSeconds(1)).phase());
        exit = OptionalInt.of(0);

        String message = until(launcher, Phase.NOT_TAKEN).message();

        assertEquals("MultiMC was closed before it started the game. If the person still wants the game, call again: that "
                + "makes a new request.", message);
        exit = OptionalInt.empty();
        assertEquals(Phase.WAITING_FOR_LAUNCHER, launcher.begin(request("a", false, NOBODY)).phase());
        asked();
    }

    @Test
    void aRequestThatNobodyTookCanBeStopped() throws Exception {
        ClientLauncher launcher = onAMac();
        notTaken(launcher);

        assertEquals(Phase.STOPPED, launcher.stop().phase());

        exit = OptionalInt.empty();
        assertEquals(Phase.WAITING_FOR_LAUNCHER, launcher.begin(request("b", false, NOBODY)).phase());
        asked();
        assertEquals(Phase.WAITING_FOR_LAUNCHER, launcher.await(QUICK.handover().multipliedBy(3)).phase());
    }

    @Test
    void aGameThatComesAllTheSameIsLetInAndNoOtherIsAskedFor() throws Exception {
        ClientLauncher launcher = onAMac();
        LaunchTicket ticket = notTaken(launcher);
        startSign();
        until(launcher, Phase.STARTING);
        assertEquals(Phase.STARTING, launcher.begin(request("a", false, NOBODY)).phase());

        joined(ticket, javaProcess());

        until(launcher, Phase.JOINING);
        assertEquals(Phase.JOINING, launcher.begin(request("a", false, NOBODY)).phase());
        assertEquals(null, asks.poll(300, TimeUnit.MILLISECONDS));
    }

    @Test
    void aGameThatComesWithoutAStartSignIsLetInToo() throws Exception {
        ClientLauncher launcher = onAMac();

        joined(notTaken(launcher), javaProcess());

        until(launcher, Phase.JOINING);
    }

    private String failedStart(ClientLauncher.Starter starter) throws Exception {
        ClientLauncher launcher = launcher(() -> true, starter, GameProcess::end, QUICK);
        launcher.begin(request("a", false, NOBODY));
        String message = failure(launcher, LaunchError.LAUNCH_FAILED).getMessage();
        launcher.stop();
        return message;
    }

    @Test
    void aLauncherThatCannotBeStartedIsAFailedLaunch() throws Exception {
        String message = failedStart((executable, arguments) -> {
            throw new IOException("not for this computer");
        });

        assertTrue(message.contains("MultiMC was not started") && message.contains("not for this computer"), message);
    }

    @Test
    void aStartWithoutAClearAnswerIsNotToldAsNoStart() throws Exception {
        for (ClientLauncher.Starter starter : List.<ClientLauncher.Starter>of((executable, arguments) -> {
            throw new UnknownStartException("no answer");
        }, (executable, arguments) -> {
            throw new IllegalStateException("no answer");
        })) {
            String message = failedStart(starter);
            assertTrue(message.contains("not known whether MultiMC was started"), message);
        }
    }

    @Test
    void theSameSessionJoinsAndAnotherOneWaits() throws Exception {
        ClientLauncher launcher = launcher(QUICK);
        launcher.begin(request("a", false, NOBODY));
        asked();

        assertEquals(Phase.WAITING_FOR_LAUNCHER, launcher.begin(request("a", false, NOBODY)).phase());
        refused(launcher, request("b", false, NOBODY), LaunchError.BUSY);
        refused(launcher(QUICK), request("a", false, NOBODY), LaunchError.BUSY);
        assertEquals(null, asks.poll(500, TimeUnit.MILLISECONDS));
    }

    @Test
    void administratorRightsAreRefusedBeforeAnythingIsMade() throws Exception {
        for (ClientLauncher.Rights rights : List.<ClientLauncher.Rights>of(() -> false, () -> {
            throw new IOException("unknown");
        })) {
            LaunchException refused = refused(launcher(rights, QUICK), request("a", false, NOBODY),
                    LaunchError.LAUNCH_FAILED);
            assertTrue(refused.getMessage().contains("administrator rights"), refused.getMessage());
        }
        assertEquals(List.of("My World"), Stage.names(stage.instances));
        assertEquals(List.of(), Stage.names(stage.home));
    }

    @Test
    void controlNeedsTheRequestAndEveryInstance() throws Exception {
        ClientLauncher launcher = launcher(QUICK);
        assertFalse(launcher.begin(request("a", false, NOBODY)).control());
        assertFalse(asked().control());
        launcher.stop();

        Path other = OwnInstance.prepare(stage.instances, "26.1.2").folder();
        Files.writeString(other.resolve("minecraft/config/vitaminmcp-client.properties"), "control=false\n");
        Status refused = launcher.begin(request("a", true, NOBODY));
        assertFalse(refused.control());
        assertEquals(Optional.of(other.getFileName().toString()), refused.controlRefusedBy());
        assertFalse(asked().control());
    }

    @Test
    void awaitAnswersOnAChangeOrWhenTheTimeIsUp() throws Exception {
        ClientLauncher launcher = launcher(QUICK);
        assertEquals(Phase.STOPPED, launcher.await(SOON).phase());
        launcher.begin(request("a", false, NOBODY));
        asked();
        long begun = System.nanoTime();
        assertEquals(Phase.WAITING_FOR_LAUNCHER, launcher.await(Duration.ofMillis(300)).phase());
        assertTrue(System.nanoTime() - begun >= Duration.ofMillis(250).toNanos());

        CompletableFuture<Status> waiting = CompletableFuture.supplyAsync(
                () -> assertDoesNotThrow(() -> launcher.await(Duration.ofSeconds(60))));
        launcher.close();

        assertEquals(Phase.STOPPED, waiting.get(20, TimeUnit.SECONDS).phase());
        assertEquals(Phase.STOPPED, launcher.await(Duration.ofSeconds(60)).phase());
        refused(launcher, request("a", false, NOBODY), LaunchError.LAUNCH_FAILED);
    }

    @Test
    void closeEndsTheGameAndIsNotAStopByThePerson() throws Exception {
        ClientLauncher launcher = launcher(QUICK);
        launcher.begin(request("a", false, NOBODY));
        LaunchTicket ticket = asked();
        Process process = javaProcess();
        Game game = joined(ticket, process);

        launcher.close();

        assertClosed(game);
        gone(process);
        assertEquals(Optional.empty(), PersonStop.last());
        launcher.close();
    }

    @Test
    void ticketsLeftByAKilledServerAreCleared() throws Exception {
        LaunchTicket left = LaunchTicket.create(50123, 25565, true, stage.home);
        left.write();
        PersonStop.write(Instant.EPOCH);

        launcher(QUICK).begin(request("a", false, NOBODY));

        assertThrows(NoSuchFileException.class, () -> LaunchTicket.take(left.launchId()));
        assertEquals(Optional.of(Instant.EPOCH), PersonStop.last());
    }

    @Test
    void aFailedPreparationFreesTheLock() throws Exception {
        ClientLauncher launcher = launcher(QUICK);
        Request withoutMod = new Request("a", 25565, "1.21.8", stage.root.resolve("no.jar"), false, NOBODY);
        refused(launcher, withoutMod, LaunchError.LAUNCH_FAILED);

        assertEquals(Phase.WAITING_FOR_LAUNCHER, launcher(QUICK).begin(request("a", false, NOBODY)).phase());
    }

    @Test
    void noAnswerCarriesASecret() throws Exception {
        ClientLauncher launcher = launcher(QUICK);
        launcher.begin(request("a", false, NOBODY));
        LaunchTicket ticket = asked();
        Game game = game(ticket);
        game.say(new LifelineLine.GameSecret(ticket.gameSecret()));
        game.hear();
        game.say(new LifelineLine.GameSecret(ticket.gameSecret()));
        LaunchException failure = failure(launcher, LaunchError.LAUNCH_FAILED);

        StringWriter trace = new StringWriter();
        failure.printStackTrace(new PrintWriter(trace));
        String all = trace + launcher.status().toString();
        assertFalse(all.contains(ticket.gameSecret()), all);
        assertFalse(all.contains(ticket.serverSecret()), all);
    }

    @Test
    void aRequestNamesAGameVersionAndAPort() {
        for (String version : List.of("", "1", "1.21.8/..", "1.21.8\n", "latest", "1.21.8-rc1")) {
            assertThrows(IllegalArgumentException.class,
                    () -> new Request("a", 25565, version, stage.modJar, false, NOBODY), version);
        }
        assertThrows(IllegalArgumentException.class,
                () -> new Request("a", 0, "1.21.8", stage.modJar, false, NOBODY));
    }

    private static LifelineLine.Game told(Process process) {
        return new LifelineLine.Game(process.pid(),
                process.info().startInstant().orElseThrow().toEpochMilli(), PLAYER, "Some Player");
    }

    private static final class Game implements AutoCloseable {

        private final LaunchTicket ticket;
        private final Socket socket;

        private Game(LaunchTicket ticket) throws IOException {
            this.ticket = ticket;
            this.socket = new Socket(InetAddress.getByAddress(new byte[] {127, 0, 0, 1}), ticket.lifelinePort());
            socket.setSoTimeout((int) SOON.toMillis());
        }

        private void introduce(Process process) throws IOException {
            say(new LifelineLine.GameSecret(ticket.gameSecret()));
            assertTrue(ticket.isServerSecret(assertInstanceOf(LifelineLine.ServerSecret.class, hear()).secret()));
            say(told(process));
        }

        private void say(LifelineLine line) throws IOException {
            line.write(socket.getOutputStream());
        }

        private LifelineLine hear() throws IOException {
            return LifelineLine.read(socket.getInputStream());
        }

        @Override
        public void close() throws IOException {
            socket.close();
        }
    }
}
