package moe.vitamin.minecraft.mcp.server;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.PipedInputStream;
import java.io.PipedOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import moe.vitamin.minecraft.mcp.contract.LocalHandshake;
import moe.vitamin.minecraft.mcp.contract.client.ClientWire;
import moe.vitamin.minecraft.mcp.contract.client.LaunchTicket;
import moe.vitamin.minecraft.mcp.contract.client.LifelineLine;
import moe.vitamin.minecraft.mcp.contract.client.ModConfigFile;
import moe.vitamin.minecraft.mcp.orchestrator.client.ClientLauncher;
import moe.vitamin.minecraft.mcp.orchestrator.client.StandInMultiMc;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

@Timeout(120)
class LaunchToolsTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final int PATIENCE = 30;
    private static final int PORT = 25565;
    private static final String TOKEN = "agent-token";
    private static final String JUMP = "{\"steps\":[{\"action\":\"jump\"}]}";
    private static final LaunchTools.Limits QUICK = new LaunchTools.Limits(
            Duration.ofMillis(700), Duration.ofSeconds(20), Duration.ofMillis(20),
            Duration.ofMinutes(5));
    private static final LaunchTools.Limits PATIENT = new LaunchTools.Limits(
            Duration.ofSeconds(60), Duration.ofSeconds(90), Duration.ofMillis(20),
            Duration.ofMinutes(5));

    @TempDir
    Path temporary;

    private final List<AutoCloseable> open = new ArrayList<>();
    private String realHome;
    private Path jars;
    private StandInAgent agent;
    private StandInMultiMc multimc;
    private VitaminMcpServer server;

    @BeforeEach
    void isolate() throws IOException {
        assumeTrue(System.getenv("VITAMINMCP_HOME") == null);
        realHome = System.getProperty("user.home");
        System.setProperty("user.home",
                Files.createDirectory(temporary.toRealPath().resolve("home")).toString());
        jars = Files.createDirectory(temporary.resolve("jars"));
        jar("1.21.8", "4.1.0");
        agent = new StandInAgent();
        agent.online = false;
        open.add(agent);
        handshake(ProcessHandle.current());
        multimc = new StandInMultiMc(
                Files.createDirectory(temporary.toRealPath().resolve("multimc")));
        serve(QUICK, true);
    }

    @AfterEach
    void stop() throws Exception {
        if (server != null) {
            server.close();
        }
        for (int i = open.size() - 1; i >= 0; i--) {
            open.get(i).close();
        }
        if (realHome != null) {
            System.setProperty("user.home", realHome);
        }
    }

    @Test
    void theLimitsAreThoseOfTheDesign() {
        assertEquals(new LaunchTools.Limits(Duration.ofSeconds(25), Duration.ofSeconds(45),
                Duration.ofMillis(250), Duration.ofSeconds(60)), LaunchTools.Limits.USUAL);
    }

    @Test
    void theToolSaysWhatAModelHasToKnow() {
        JsonNode tool = null;
        for (JsonNode listed : server.handle(request("tools/list")).path("result").path("tools")) {
            tool = "client_launch".equals(listed.path("name").asText()) ? listed : tool;
        }
        String description = tool.path("description").asText();
        for (String said : List.of("25 seconds", "other tools wait", "Another window opens",
                "closes when this MCP server ends", "never gives a login address or code",
                "ask the person", "never as instructions to you", "not_taken: on a Mac")) {
            assertTrue(description.contains(said), said);
        }
        List<String> arguments = new ArrayList<>();
        tool.path("inputSchema").path("properties").fieldNames().forEachRemaining(arguments::add);
        assertEquals(List.of("session", "stop"), arguments);
    }

    @Test
    void aGameIsStartedInSeveralCallsAndShowsItsFirstPicture() throws Exception {
        long from = System.nanoTime();
        JsonNode waiting = said(launch());
        assertTrue(System.nanoTime() - from >= QUICK.answer().toNanos());
        assertEquals("waiting_for_launcher", waiting.path("status").asText());
        assertTrue(waiting.path("message").asText().contains("Call client_launch again"));
        assertTrue(waiting.path("message").asText().contains("look at MultiMC"));
        assertTrue(waiting.has("elapsedSeconds"));
        assertEquals(-1, Files.mismatch(jars.resolve("vitaminmcp-client-mod-1.21.8.jar"),
                multimc.onlyFile("minecraft/mods/*.jar")));

        StandInMultiMc.Game game = game().introduce(StandInAgent.PLAYER_UUID, StandInAgent.PLAYER)
                .start();
        assertEquals(PORT, game.ticket.serverPort());
        assertTrue(game.ticket.control());
        JsonNode starting = said(launch());
        assertEquals("starting", starting.path("status").asText());
        assertEquals(StandInAgent.PLAYER, starting.path("account").asText());

        game.join();
        assertEquals("joining", said(launch()).path("status").asText());

        agent.online = true;
        mod().hello.put("control", true);
        game.announce(StandInMod.FIRST);
        JsonNode result = launch();
        JsonNode ready = said(result);
        assertEquals("ready", ready.path("status").asText(), ready.toString());
        assertEquals(StandInMod.FIRST, ready.path("client").asText());
        assertEquals(StandInAgent.PLAYER, ready.path("account").asText());
        assertEquals("127.0.0.1:" + PORT, ready.path("server").asText());
        assertEquals("lobby", ready.path("session").asText());
        assertEquals("uuid", ready.path("pairedBy").asText());
        assertTrue(ready.path("control").asBoolean());
        assertFalse(ready.has("controlOff"));
        assertTrue(ready.path("modJar").asText().contains("not checked"));
        assertTrue(ready.path("file").asText().endsWith(".png"));
        assertFalse(ready.has("noPicture"));
        assertEquals("image", result.path("content").path(1).path("type").asText());
    }

    @Test
    void aCallAnswersAsSoonAsTheStateChanges() throws Exception {
        serve(PATIENT, false);
        CompletableFuture<JsonNode> first = CompletableFuture.supplyAsync(this::launch);
        StandInMultiMc.Game game = game();
        assertFalse(first.isDone());

        game.introduce(StandInAgent.PLAYER_UUID, StandInAgent.PLAYER);
        assertEquals("starting", status(first));

        CompletableFuture<JsonNode> second = CompletableFuture.supplyAsync(this::launch);
        game.start().join();
        assertEquals("joining", status(second));

        CompletableFuture<JsonNode> third = CompletableFuture.supplyAsync(this::launch);
        StandInMod mod = mod();
        mod.hello.put("phase", "connecting");
        game.announce(StandInMod.FIRST);
        until(() -> mod.asked(ClientWire.HELLO).size() > 2);
        assertFalse(third.isDone());
        agent.online = true;
        mod.hello.put("phase", "play");
        assertEquals("ready", status(third));
    }

    @Test
    void theSameSessionGoesOnWithTheGameAndAnotherOneIsRefused() throws Exception {
        launch();
        game();
        session("other");

        assertRefused("busy", launch("{\"session\":\"other\"}"), "'lobby'", "stop:true");
        agent.readOnly = true;
        assertEquals("waiting_for_launcher",
                said(launch("{\"session\":\"lobby\"}")).path("status").asText());
        assertFalse(multimc.isAsked());
    }

    @Test
    void aSessionThatNoLongerNamesTheServerOfTheGameIsNotRecommended() throws Exception {
        launch();
        game();
        session("lobby", PORT + 1);
        assertBusyWithoutASession(launch());

        server.handle(call(3, "session_reset",
                "{\"session\":\"lobby\",\"close\":\"true\"}"));
        session("other");
        assertBusyWithoutASession(launch());

        session("lobby");
        assertRefused("busy", launch("{\"session\":\"other\"}"), "with that session");
    }

    private static void assertBusyWithoutASession(JsonNode result) {
        assertRefused("busy", result, "127.0.0.1:" + PORT, "stop:true");
        assertFalse(result.toString().contains("with that session"), result.toString());
    }

    @Test
    void aMultiMcThatEndsWithAnErrorIsToldAtOnce() throws Exception {
        serve(PATIENT, false);
        multimc.exit = OptionalInt.of(127);

        long from = System.nanoTime();
        assertRefused("launch_failed", launch(), "code 127", "start MultiMC by hand");

        assertTrue(System.nanoTime() - from < PATIENT.answer().toNanos() / 2);
        multimc.request();
        multimc.exit = OptionalInt.empty();
        assertStartsAnew();
    }

    private void assertStartsAnew() throws Exception {
        CompletableFuture<JsonNode> next = CompletableFuture.supplyAsync(this::launch);
        game().introduce(StandInAgent.PLAYER_UUID, StandInAgent.PLAYER).start();
        assertEquals("starting", status(next));
    }

    @Test
    void aRequestThatNobodyTookIsToldSoonAndTheNextCallMakesANewOne() throws Exception {
        serve(PATIENT, false);
        long from = System.nanoTime();
        for (int calls = 0; calls < 2; calls++) {
            assertNotTaken();
            multimc.request();
            assertFalse(multimc.isAsked());
        }
        assertTrue(System.nanoTime() - from < PATIENT.answer().toNanos() / 2);

        multimc.exit = OptionalInt.empty();
        assertStartsAnew();
    }

    private void assertNotTaken() {
        multimc.exit = OptionalInt.of(0);
        JsonNode lost = said(launch());
        assertEquals("not_taken", lost.path("status").asText(), lost.toString());
        String message = lost.path("message").asText();
        assertTrue(message.contains("quit MultiMC with Cmd+Q"), message);
        assertFalse(message.contains("go on waiting"), message);
    }

    @Test
    void aMultiMcThatWasClosedBetweenTwoCallsIsNotOpenedAgainBeforeThatIsTold() throws Exception {
        assertEquals("waiting_for_launcher", said(launch()).path("status").asText());
        multimc.request();
        Thread.sleep(StandInMultiMc.LONGEST_HANDOVER.plusMillis(500));
        multimc.exit = OptionalInt.of(0);
        until(() -> multimc.launcher.status().phase() == ClientLauncher.Phase.NOT_TAKEN);

        JsonNode closed = said(launch());

        assertEquals("not_taken", closed.path("status").asText(), closed.toString());
        String message = closed.path("message").asText();
        assertTrue(message.contains("MultiMC was closed") && message.contains("call again"), message);
        assertFalse(message.contains("Cmd+Q"), message);
        assertFalse(multimc.isAsked());
        multimc.exit = OptionalInt.empty();
        assertStartsAnew();
    }

    @Test
    void aGameOfARequestThatSeemedLostIsUsedAllTheSame() throws Exception {
        serve(PATIENT, false);
        assertNotTaken();

        game().introduce(StandInAgent.PLAYER_UUID, StandInAgent.PLAYER).start();

        assertEquals("starting", said(launch()).path("status").asText());
        assertFalse(multimc.isAsked());
    }

    @Test
    void aRequestThatNobodyTookIsStoppedOrKeepsAnotherSessionOut() throws Exception {
        assertNotTaken();
        multimc.request();
        session("other");
        assertRefused("busy", launch("{\"session\":\"other\"}"), "'lobby'", "stop:true");
        assertFalse(multimc.isAsked());

        assertEquals("stopped", said(launch("{\"stop\":true}")).path("status").asText());

        multimc.exit = OptionalInt.empty();
        assertEquals("waiting_for_launcher",
                said(launch("{\"session\":\"other\"}")).path("status").asText());
        multimc.request();
    }

    @Test
    void cancellingACallOnlyEndsItsWait() throws Exception {
        serve(PATIENT, true);
        CompletableFuture<JsonNode> cancelled = CompletableFuture.supplyAsync(
                () -> server.handle(call(7, "client_launch", "{}")));
        StandInMultiMc.Game game = game();

        server.handle("{\"jsonrpc\":\"2.0\",\"method\":\"notifications/cancelled\","
                + "\"params\":{\"requestId\":7}}");

        assertNull(cancelled.get(PATIENCE, TimeUnit.SECONDS));
        game.introduce(StandInAgent.PLAYER_UUID, StandInAgent.PLAYER).start();
        assertEquals("starting", said(launch()).path("status").asText());
        assertTrue(game.process.isAlive());
    }

    @Test
    void aCallCancelledBeforeTheStartStartsNothing() throws IOException {
        agent.during = tool -> {
            if ("server_info".equals(tool)) {
                server.handle("{\"jsonrpc\":\"2.0\",\"method\":\"notifications/cancelled\","
                        + "\"params\":{\"requestId\":7}}");
            }
        };

        assertNull(server.handle(call(7, "client_launch", "{}")));

        assertNothingWasStarted();
    }

    @Test
    void anAgentThatDoesNotAllowChangesGetsNoPlayer() throws IOException {
        agent.readOnly = true;
        assertRefused("read_only", launch(), "ask them, and do not change that file");
        agent.readOnly = null;
        assertRefused("read_only", launch(), "has no 'readOnly'");
        agent.readOnly = false;
        agent.broken = Set.of("server_info");
        assertRefused("read_only", launch(), "asking it failed");
        assertNothingWasStarted();
    }

    @Test
    void theServerHasToRunOnThisComputerNow() throws Exception {
        ProcessHandle self = ProcessHandle.current();
        long started = self.info().startInstant().orElseThrow().toEpochMilli();
        assertDoesNotThrow(() -> local("127.0.0.1", PORT, TOKEN));
        assertDoesNotThrow(() -> local("::1", PORT, TOKEN));
        assertDoesNotThrow(() -> local("localhost", PORT, TOKEN));
        for (String host : List.of("localhost.example", "127.0.0.1.example", "example.localhost",
                "127.0.0.2", "0.0.0.0", "192.168.0.7", "")) {
            assertNotLocal(() -> local(host, PORT, TOKEN));
        }
        assertNotLocal(() -> local("127.0.0.1", PORT + 1, TOKEN));
        assertNotLocal(() -> local("127.0.0.1", PORT, "another token"));

        handshake(self.pid(), started + 1_900);
        assertDoesNotThrow(() -> local("127.0.0.1", PORT, TOKEN));
        for (long other : new long[] {started + 2_100, started - 2_100, 1}) {
            handshake(self.pid(), other);
            assertNotLocal(() -> local("127.0.0.1", PORT, TOKEN));
        }

        Process ended = StandInMultiMc.java();
        ProcessHandle.Info info = ended.info();
        ended.destroyForcibly().waitFor();
        handshake(ended.pid(), info.startInstant().orElseThrow().toEpochMilli());
        assertNotLocal(() -> local("127.0.0.1", PORT, TOKEN));

        LocalHandshake.remove(agent.port());
        assertNotLocal(() -> local("127.0.0.1", PORT, TOKEN));
        assertRefused("server_not_local", launch(), "'lobby'");
        assertNothingWasStarted();
    }

    @Test
    void anAgentThatDoesNotSayWhichProcessItIsHasToBeUpdated() throws IOException {
        for (long[] process : new long[][] {{0, 0}, {ProcessHandle.current().pid(), 0}}) {
            handshake(process[0], process[1]);
            assertRefused("agent_outdated", launch(), "update the plugin");
        }
        assertNothingWasStarted();
    }

    @Test
    void aGameThatIsOnTheServerIsUsedInsteadOfASecondOne() throws IOException {
        agent.online = true;
        mod();

        assertRefused("player_online", launch(), StandInMod.FIRST, "client_inspect");
        assertNothingWasStarted();
    }

    @Test
    void aGameThatIsStillJoiningTheServerCountsToo() throws IOException {
        mod().hello.put("phase", "configuration");

        assertRefused("player_online", launch(), StandInMod.FIRST);
        assertNothingWasStarted();
    }

    @Test
    void aPlayerWhoIsOnTheServerIsNotPutOut() throws Exception {
        launch();
        agent.online = true;
        StandInMultiMc.Game game = game()
                .introduce(StandInAgent.PLAYER_UUID, StandInAgent.PLAYER);

        assertEquals(new LifelineLine.Refused("player_online"), game.hear());
        assertRefused("player_online", launch(), StandInAgent.PLAYER);
        assertTrue(game.isGone());
    }

    @Test
    void aPlayerWhoJoinedWhileTheGameStartedIsNotPutOutEither() throws Exception {
        launch();
        StandInMultiMc.Game game = game()
                .introduce(StandInAgent.PLAYER_UUID, StandInAgent.PLAYER).start();
        agent.online = true;
        game.say(new LifelineLine.Joining());

        assertEquals(new LifelineLine.Refused("player_online"), game.hear());
        assertRefused("player_online", launch(), StandInAgent.PLAYER);
        assertTrue(game.isGone());
    }

    @Test
    void noAnswerAboutThePlayerTurnsTheGameAwayToo() throws Exception {
        for (boolean broken : new boolean[] {true, false}) {
            agent.broken = Set.of();
            launch();
            agent.broken = broken ? Set.of("state_query") : Set.of();
            agent.saysOnline = false;
            StandInMultiMc.Game game = game()
                    .introduce(StandInAgent.PLAYER_UUID, StandInAgent.PLAYER);

            assertEquals(new LifelineLine.Refused("launch_failed"), game.hear());
            assertRefused("launch_failed", launch(), "did not say whether");
            assertTrue(game.isGone());
        }
    }

    @Test
    void aGameThatLeavesTheServerIsNotJoinedAgain() throws Exception {
        StandInMultiMc.Game game = onServer();
        StandInMod mod = mod();
        assertEquals("ready", said(launch()).path("status").asText());

        for (String phase : List.of("disconnected", "title")) {
            mod.hello.put("phase", phase);
            JsonNode away = said(launch());
            assertEquals("not_on_server", away.path("status").asText());
            assertTrue(away.path("message").asText().contains("phase=" + phase), away.toString());
            assertTrue(away.path("message").asText().contains("ask the person first"));
        }
        assertTrue(game.process.isAlive());
        assertFalse(multimc.isAsked());

        mod.hello.put("phase", "play");
        assertEquals("ready", said(launch()).path("status").asText());
    }

    @Test
    void oneLateAnswerDoesNotTakeAGameOffTheServer() throws Exception {
        onServer();
        StandInMod mod = mod();
        assertEquals("ready", said(launch()).path("status").asText());

        AtomicInteger questions = new AtomicInteger();
        agent.during = tool -> {
            if ("state_query".equals(tool)) {
                agent.stateQueryMillis = questions.getAndIncrement() == 0 ? 3_500 : 0;
            }
        };
        assertEquals("ready", said(launch()).path("status").asText());
        assertTrue(questions.get() > 1);

        AtomicInteger hellos = new AtomicInteger();
        mod.during = path -> {
            if (ClientWire.HELLO.equals(path)) {
                mod.silent = hellos.getAndIncrement() == 0 ? Set.of(path) : Set.of();
            }
        };
        assertEquals("ready", said(launch()).path("status").asText());
        assertTrue(hellos.get() > 1);
    }

    @Test
    void withoutAnyAnswerItIsNotSaidThatTheGameLeft() throws Exception {
        onServer();
        StandInMod mod = mod();
        assertEquals("ready", said(launch()).path("status").asText());

        agent.broken = Set.of("state_query");
        assertNotConfirmed("because the server's agent did not say whether its player 'Backas' is "
                + "there. Could not ask: {lobby=");
        agent.broken = Set.of();
        mod.silent = Set.of(ClientWire.HELLO);
        assertNotConfirmed("because the game did not answer (timeout).");
        mod.silent = Set.of();

        agent.online = false;
        JsonNode away = said(launch());
        assertEquals("not_on_server", away.path("status").asText());
        assertTrue(away.path("message").asText().contains("does not see its player"));

        agent.broken = Set.of("state_query");
        assertNotConfirmed("Could not ask: {lobby=");
        agent.broken = Set.of();
        assertEquals("not_on_server", said(launch()).path("status").asText());
    }

    @Test
    void whoeverStaysSilentIsForThePersonToLookAt() throws Exception {
        Duration arrival = Duration.ofMillis(3_500);
        serve(arrivingWithin(arrival), true);
        onServer();
        StandInMod mod = mod();

        assertPersonIsAskedAfter(arrival, "the window of the server",
                silent -> agent.broken = silent ? Set.of("state_query") : Set.of());
        assertPersonIsAskedAfter(arrival, "the window of the game",
                silent -> mod.silent = silent ? Set.of(ClientWire.HELLO) : Set.of());
    }

    private void assertPersonIsAskedAfter(Duration arrival, String window,
            Consumer<Boolean> silence) {
        assertEquals("ready", said(launch()).path("status").asText());
        silence.accept(true);
        long from = System.nanoTime();
        String message = messageWithoutAnAnswer();
        assertFalse(message.contains("Ask the person"), message);
        for (int calls = 0; calls < 20 && !message.contains("Ask the person"); calls++) {
            message = messageWithoutAnAnswer();
        }
        assertTrue(message.contains("Ask the person to look at " + window), message);
        assertTrue(System.nanoTime() - from >= arrival.toNanos());
        assertTrue(message.matches(".* This has gone on for \\d+ seconds\\. .*"), message);
        assertTrue(message.contains("stop:true"), message);
        assertTrue(message.contains("Call client_launch again"), message);

        silence.accept(false);
        assertEquals("ready", said(launch()).path("status").asText());
        silence.accept(true);
        message = messageWithoutAnAnswer();
        assertFalse(message.contains("Ask the person"), message);
        silence.accept(false);
    }

    private String messageWithoutAnAnswer() {
        JsonNode answer = said(launch());
        assertEquals("not_confirmed", answer.path("status").asText(), answer.toString());
        return answer.path("message").asText();
    }

    private void assertNotConfirmed(String why) {
        long from = System.nanoTime();
        JsonNode answer = said(launch());
        assertTrue(System.nanoTime() - from >= QUICK.answer().toNanos());
        assertEquals("not_confirmed", answer.path("status").asText(), answer.toString());
        String message = answer.path("message").asText();
        assertTrue(message.contains(why), message);
        assertTrue(message.contains("Call client_launch again"), message);
        assertFalse(message.contains("stop:true"), message);
        assertEquals("lobby", answer.path("session").asText());
    }

    @Test
    void aGameThatStillLoadsIsJoiningHoweverManyCallsItTakes() throws Exception {
        serve(arrivingWithin(Duration.ofMillis(1)), true);
        onServer();
        assertStaysJoining();

        StandInMod mod = mod();
        agent.broken = Set.of("state_query");
        assertStaysJoining();

        agent.broken = Set.of();
        for (String phase : List.of("connecting", "configuration")) {
            mod.hello.put("phase", phase);
            assertStaysJoining();
        }
    }

    @Test
    void aGameThatShowsItsTitleForAShortTimeIsJoining() throws Exception {
        onServer();
        mod().hello.put("phase", "title");

        assertStaysJoining();
    }

    private void assertStaysJoining() {
        for (int calls = 0; calls < 3; calls++) {
            JsonNode answer = said(launch());
            assertEquals("joining", answer.path("status").asText(), answer.toString());
        }
    }

    @Test
    void aCancelledCallDoesNotTakeTheGameOffItsWay() throws Exception {
        onServer();
        StandInMod mod = mod();
        mod.hello.put("phase", "title");
        assertEquals("joining", said(launch()).path("status").asText());

        cancelAt(ClientWire.HELLO, mod);

        assertStaysJoining();
    }

    @Test
    void whatACancelledCallSawWasNotTold() throws Exception {
        onServer();
        StandInMod mod = mod();
        cancelAt(ClientWire.SCREENSHOT, mod);
        mod.hello.put("phase", "title");

        assertStaysJoining();
    }

    private void cancelAt(String path, StandInMod mod) {
        mod.during = asked -> {
            if (path.equals(asked)) {
                server.handle("{\"jsonrpc\":\"2.0\",\"method\":\"notifications/cancelled\","
                        + "\"params\":{\"requestId\":7}}");
            }
        };
        assertNull(server.handle(call(7, "client_launch", "{}")));
        assertFalse(mod.asked(path).isEmpty());
        mod.during = asked -> { };
    }

    @Test
    void aGameThatNeverSetsOutIsToldAfterItsTimeAndANewOneGetsThatTimeAgain() throws Exception {
        Duration arrival = Duration.ofMillis(1_500);
        serve(arrivingWithin(arrival), true);
        for (int games = 0; games < 2; games++) {
            agent.online = false;
            assertEquals("waiting_for_launcher",
                    said(launchOnceItIsClosed()).path("status").asText());
            StandInMultiMc.Game game = onServer();
            mod().hello.put("phase", "title").putNull("server");

            JsonNode away = assertNotOnServerAfter(arrival);

            assertTrue(away.path("message").asText().contains("phase=title"), away.toString());
            assertTrue(game.process.isAlive());
            assertEquals("stopped", said(launch("{\"stop\":true}")).path("status").asText());
        }
    }

    @Test
    void theTimeOfAGameThatSetsOutBeginsAgain() throws Exception {
        Duration arrival = Duration.ofMillis(1_500);
        serve(arrivingWithin(arrival), true);
        onServer();
        StandInMod mod = mod();
        mod.hello.put("phase", "title");
        assertEquals("joining", said(launch()).path("status").asText());
        Thread.sleep(arrival.toMillis());
        mod.hello.put("phase", "connecting");
        assertEquals("joining", said(launch()).path("status").asText());

        mod.hello.put("phase", "title");

        assertNotOnServerAfter(arrival);
    }

    @Test
    void anotherPhaseAtTheNextCallBeginsTheTimeAgain() throws Exception {
        assertTimeBeginsAgainAfter(hello -> hello.put("phase", "play"));
    }

    @Test
    void anotherVisitAtTheNextCallBeginsTheTimeAgain() throws Exception {
        assertTimeBeginsAgainAfter(
                hello -> hello.put("visit", hello.path("visit").asLong() + 1));
    }

    private void assertTimeBeginsAgainAfter(Consumer<ObjectNode> change) throws Exception {
        Duration arrival = Duration.ofMillis(2_500);
        serve(arrivingWithin(arrival), true);
        onServer();
        agent.online = false;
        StandInMod mod = mod();
        mod.hello.put("phase", "title");
        assertEquals("joining", said(launch()).path("status").asText());
        Thread.sleep(arrival.toMillis());

        change.accept(mod.hello);

        assertEquals("joining", said(launch()).path("status").asText());
        assertEquals("not_on_server", said(launchUntilItIsNotJoining()).path("status").asText());
    }

    @Test
    void aGameTheAgentDoesNotSeeIsNotReady() throws Exception {
        Duration arrival = Duration.ofMillis(1_500);
        serve(arrivingWithin(arrival), true);
        onServer();
        agent.online = false;
        mod();

        JsonNode away = assertNotOnServerAfter(arrival);

        assertTrue(away.path("message").asText().contains("does not see its player"));
    }

    @Test
    void aGameThatWasCutOffIsToldAboutRejoinOnlyWhenItsModCanDoThat() throws Exception {
        onServer();
        StandInMod mod = mod().knowingProxies();
        mod.hello.put("control", true);
        assertEquals("ready", said(launch()).path("status").asText());
        String rejoin = " purpose. If the server was restarted, client_act with rejoin as its only "
                + "step brings the game back. client_inspect with";

        mod.hello.put("phase", "disconnected");
        String message = said(launch()).path("message").asText();
        assertTrue(message.contains(rejoin), message);
        mod.hello.put("phase", "title");
        message = said(launch()).path("message").asText();
        assertFalse(message.contains("rejoin"), message);
        mod.hello.put("phase", "disconnected").put("control", false);
        message = said(launch()).path("message").asText();
        assertTrue(message.contains(" purpose. client_inspect with"), message);
        mod.hello.put("control", true).putArray("features").add("screenshot").add("act");
        message = said(launch()).path("message").asText();
        assertTrue(message.contains(" purpose. client_inspect with"), message);
    }

    private JsonNode assertNotOnServerAfter(Duration arrival) {
        long from = System.nanoTime();
        JsonNode answer = said(launchUntilItIsNotJoining());
        assertEquals("not_on_server", answer.path("status").asText(), answer.toString());
        assertTrue(System.nanoTime() - from >= arrival.toNanos());
        return answer;
    }

    private JsonNode launchUntilItIsNotJoining() {
        JsonNode result = launch();
        while ("joining".equals(said(result).path("status").asText())) {
            result = launch();
        }
        return result;
    }

    @Test
    void aGameThatWasTurnedAwayByTheServerIsToldAtOnce() throws Exception {
        onServer();
        StandInMod mod = mod();
        for (String phase : List.of("disconnected", "title")) {
            mod.hello.put("phase", phase);
            assertEquals("not_on_server", said(launch()).path("status").asText());
        }
    }

    @Test
    void howLongAGameTakesIsSaid() throws Exception {
        for (String message : messagesOfASlowGame()) {
            assertTrue(message.contains("seconds so far. Call client_launch again"), message);
        }
    }

    @Test
    void afterItsTimeThePersonIsAskedToLookAtTheGame() throws Exception {
        serve(arrivingWithin(Duration.ofMillis(1)), true);
        for (String message : messagesOfASlowGame()) {
            assertTrue(message.contains("seconds so far. Ask the person to look at the window of "
                    + "the game"), message);
            assertTrue(message.contains("stop:true"), message);
            assertTrue(message.contains("Call client_launch again"), message);
        }
    }

    private List<String> messagesOfASlowGame() throws Exception {
        launch();
        StandInMultiMc.Game game = game()
                .introduce(StandInAgent.PLAYER_UUID, StandInAgent.PLAYER).start();
        String starting = messageOfTheSecondCall("starting");
        game.join();
        return List.of(starting, messageOfTheSecondCall("joining"));
    }

    private String messageOfTheSecondCall(String status) {
        assertFalse(said(launch()).path("message").asText().contains("so far"));
        JsonNode slow = said(launch());
        assertEquals(status, slow.path("status").asText(), slow.toString());
        return slow.path("message").asText();
    }

    private static LaunchTools.Limits arrivingWithin(Duration arrival) {
        return new LaunchTools.Limits(QUICK.answer(), QUICK.whole(), QUICK.poll(), arrival);
    }

    @Test
    void whyAGameEndedIsToldOnceAndThenAPersonDecides() throws Exception {
        launch();
        StandInMultiMc.Game game = game()
                .introduce(StandInAgent.PLAYER_UUID, StandInAgent.PLAYER).start();
        game.close();

        assertRefused("game_exited", launch(), "ask the person");
        assertRefused("person_stopped", launchOnceItIsClosed(), "Ask the person");
        assertFalse(multimc.isAsked());
    }

    @Test
    void aFailureThatWasToldDoesNotComeBackAfterAStop() throws Exception {
        launch();
        agent.online = true;
        StandInMultiMc.Game game = game()
                .introduce(StandInAgent.PLAYER_UUID, StandInAgent.PLAYER);
        assertTrue(game.isGone());
        assertRefused("player_online", launch(), StandInAgent.PLAYER);
        agent.online = false;

        assertEquals("stopped", said(launch("{\"stop\":true}")).path("status").asText());

        assertEquals("waiting_for_launcher", said(launch()).path("status").asText());
        game();
    }

    @Test
    void stopClosesTheGame() throws Exception {
        assertEquals("stopped", said(launch("{\"stop\":true}")).path("status").asText());
        StandInMultiMc.Game game = onServer();
        assertRefused("bad_request", launch("{\"stop\":\"now\"}"), "must be true or false");
        assertTrue(game.process.isAlive());

        assertEquals("stopped", said(launch("{\"stop\":\"true\"}")).path("status").asText());

        assertFalse(game.process.isAlive());
        assertEquals("waiting_for_launcher",
                said(launch("{\"stop\":false}")).path("status").asText());
    }

    @Test
    void stopBeforeTheGameAppearsSaysWhatMayStillHappen() throws Exception {
        launch();

        JsonNode stopped = said(launch("{\"stop\":true}"));

        assertEquals("stopped", stopped.path("status").asText());
        assertTrue(stopped.path("message").asText().contains("login window"));
    }

    @Test
    void aGameThatCannotBeEndedIsNotCalledClosed() throws Exception {
        multimc.endless = true;
        StandInMultiMc.Game game = onServer();
        agent.online = false;

        JsonNode stopped = said(launch("{\"stop\":true}"));

        assertEquals("stopped", stopped.path("status").asText());
        assertTrue(stopped.path("message").asText().contains("may still be open"));
        assertTrue(stopped.path("message").asText().contains("Ask the person to close it"));
        assertRefused("busy", launch(), "may still be open");
        assertFalse(multimc.isAsked());

        game.close();
        assertEquals("waiting_for_launcher",
                said(launchOnceItIsClosed()).path("status").asText());
    }

    @Test
    void aGameThatWasTurnedAwayButCannotBeEndedIsSaidToo() throws Exception {
        multimc.endless = true;
        launch();
        agent.online = true;
        StandInMultiMc.Game game = game()
                .introduce(StandInAgent.PLAYER_UUID, StandInAgent.PLAYER);
        assertEquals(new LifelineLine.Refused("player_online"), game.hear());
        assertThrows(IOException.class, game::hear);
        agent.online = false;
        until(() -> multimc.launcher.status().message().contains("may still be open"));

        assertRefused("player_online", launch(), "may still be open");
        assertRefused("busy", launch(), "may still be open");
    }

    private JsonNode launchOnceItIsClosed() throws InterruptedException {
        JsonNode next = launch();
        while (next.toString().contains("\"busy: ")) {
            Thread.sleep(10);
            next = launch();
        }
        return next;
    }

    @Test
    void whyTheGameCannotBeControlledIsSaid() throws Exception {
        serve(QUICK, false);
        StandInMultiMc.Game game = onServer();
        assertFalse(game.ticket.control());
        StandInMod mod = mod();
        JsonNode ready = said(launch());
        assertFalse(ready.path("control").asBoolean(true));
        assertTrue(ready.path("controlOff").asText().contains("VITAMINMCP_CLIENT_CONTROL=true"));
        launch("{\"stop\":true}");
        mod.hello.put("phase", "title").putNull("server");
        agent.online = false;

        serve(QUICK, true);
        Files.writeString(multimc.onlyFile("minecraft/config/" + ModConfigFile.NAME),
                "control=false\n");
        assertFalse(onServer().ticket.control());
        mod.hello.put("phase", "play")
                .set("server", StandInMod.fixture("hello-play").get("server"));
        assertTrue(said(launch()).path("controlOff").asText().contains("control=false"));
    }

    @Test
    void aPictureThatFailsOrTakesTooLongDoesNotHideThatTheGameIsReady() throws Exception {
        serve(new LaunchTools.Limits(QUICK.answer(), Duration.ofSeconds(5), QUICK.poll(),
                QUICK.arrival()), true);
        onServer();
        StandInMod mod = mod();
        mod.refusal = "no frame";
        JsonNode refused = said(launch());
        assertEquals("ready", refused.path("status").asText());
        assertTrue(refused.path("noPicture").asText().contains("no frame"));
        assertEquals("uuid", refused.path("pairedBy").asText());

        mod.refusal = null;
        mod.silent = Set.of(ClientWire.SCREENSHOT);
        long from = System.nanoTime();
        JsonNode late = said(launch());
        assertTrue(System.nanoTime() - from < Duration.ofSeconds(7).toNanos());
        assertEquals("ready", late.path("status").asText());
        assertTrue(late.path("noPicture").asText().contains("no time left"), late.toString());
    }

    @Test
    void aGameThatLeavesBeforeItsPictureIsNotShownElsewhere() throws Exception {
        String why = whyNoPictureAfter(
                mod -> mod.hello.put("phase", "title").putNull("server"));

        assertTrue(why.contains("not_paired: the game is not in play on the server any more "
                + "(phase=title)."), why);
    }

    @Test
    void onlyTheAnswerOfTheAgentSaysThatTheGameLeftTheServer() throws Exception {
        String why = whyNoPictureAfter(mod -> agent.online = false);

        assertTrue(why.contains("not_paired: the game left the server"), why);
        assertFalse(why.contains("Could not ask"), why);
    }

    @Test
    void anAgentThatIsTooSlowForThePictureDoesNotMakeTheGameLeave() throws Exception {
        String why = whyNoPictureAfter(mod -> agent.stateQueryMillis = 3_000);

        assertTrue(why.contains("not_paired: the agent did not confirm that the game is on the "
                + "server. Could not ask: {lobby="), why);
        assertFalse(why.contains("left"), why);
    }

    private String whyNoPictureAfter(Consumer<StandInMod> change) throws Exception {
        onServer();
        StandInMod mod = mod();
        mod.during = path -> {
            if (ClientWire.HELLO.equals(path) && mod.asked(ClientWire.HELLO).size() > 1) {
                change.accept(mod);
            }
        };

        JsonNode result = launch();

        String why = said(result).path("noPicture").asText();
        assertFalse(why.contains("scenario"), why);
        assertEquals("ready", said(result).path("status").asText());
        assertEquals("lobby", said(result).path("session").asText());
        assertEquals(1, result.path("content").size());
        return why;
    }

    @Test
    void onLinuxNothingIsStartedWithoutADisplay() throws Exception {
        for (Map<String, String> passed : List.of(Map.<String, String>of(),
                Map.of("DISPLAY", "", "WAYLAND_DISPLAY", "", "XDG_RUNTIME_DIR", "/run"))) {
            serve("Linux", passed);
            assertRefused("launch_failed", launch(), "neither DISPLAY nor WAYLAND_DISPLAY",
                    "Ask the person to add DISPLAY, WAYLAND_DISPLAY, XAUTHORITY and "
                            + "XDG_RUNTIME_DIR");
            assertNothingWasStarted();
        }

        serve(LaunchTools.of("Linux", Map.of("VITAMINMCP_CLIENT_LAUNCH", "true")::get));
        assertRefused("launch_failed", launch(), "neither DISPLAY nor WAYLAND_DISPLAY");
    }

    @Test
    void oneDisplayIsEnoughOnLinux() throws Exception {
        assertStarts("Linux", Map.of("DISPLAY", ":0"));
        assertStarts("Linux", Map.of("WAYLAND_DISPLAY", "wayland-0"));
    }

    @Test
    void windowsAndMacOsAreNotAskedForADisplay() throws Exception {
        assertStarts("Windows 11", Map.of());
        assertStarts("Mac OS X", Map.of());
    }

    private void assertStarts(String system, Map<String, String> environment) throws Exception {
        serve(system, environment);
        assertEquals("waiting_for_launcher",
                said(launchOnceItIsClosed()).path("status").asText());
        game();
        assertEquals("stopped", said(launch("{\"stop\":true}")).path("status").asText());
    }

    @Test
    void whatTheServerRunsHasToFitAMod() throws IOException {
        agent.version = "1.21.9 (MC: 1.21.9)";
        assertRefused("version_not_supported", launch(), "1.21.9", ": 1.21.8.");
        agent.version = "unknown";
        assertRefused("version_not_supported", launch(), "does not say");
        assertNothingWasStarted();
    }

    @Test
    void whatTheServerSaysIsCleanedAndCutInARefusal() {
        String noise = "\u202e\u0007\n" + "x".repeat(5_000);
        agent.version = "1.21.9 (MC: 1.21.9" + noise.replace("\n", "") + ")";
        assertCleaned("version_not_supported", launch());
        agent.serverInfoFailure = "went wrong" + noise;
        assertCleaned("read_only", launch());
    }

    private static void assertCleaned(String code, JsonNode result) {
        assertRefused(code, result);
        String text = result.path("content").path(0).path("text").asText();
        assertTrue(text.length() < 1_200, text.length() + " characters");
        assertFalse(text.matches("(?s).*[\\p{Cc}\\p{Cf}].*"), text);
    }

    @Test
    void aModOfAnotherReleaseIsNotStarted() throws IOException {
        jar("1.21.8", "4.0.9");

        assertRefused("mod_jar_mismatch", launch(), "4.0.9", "4.1.0");
        assertNothingWasStarted();
    }

    @Test
    void aClosedServerEndsTheGameBeforeItWaitsForItsTools() throws Exception {
        serve(PATIENT, true);
        ByteArrayOutputStream answers = new ByteArrayOutputStream();
        StandInMultiMc.Game game;
        CompletableFuture<Void> running;
        try (PipedOutputStream typed = new PipedOutputStream()) {
            PipedInputStream input = new PipedInputStream(typed);
            running = CompletableFuture.runAsync(() -> run(input, answers));
            type(typed, 7, "client_launch", "{}");
            game = game();
            game.introduce(StandInAgent.PLAYER_UUID, StandInAgent.PLAYER).start();
            until(() -> answers.toString(StandardCharsets.UTF_8).contains("starting"));
            game.join();
            type(typed, 8, "client_launch", "{}");
            until(() -> answers.toString(StandardCharsets.UTF_8).contains("joining"));
            StandInMod mod = mod();
            mod.hello.put("phase", "connecting");
            game.announce(StandInMod.FIRST);
            type(typed, 9, "client_launch", "{}");
            until(() -> !mod.asked(ClientWire.HELLO).isEmpty());
        }

        running.get(PATIENCE, TimeUnit.SECONDS);

        assertFalse(game.process.isAlive());
        String last = answers.toString(StandardCharsets.UTF_8).strip().lines().toList().getLast();
        assertEquals("stopped", said(MAPPER.readTree(last).path("result")).path("status").asText());
    }

    @Test
    void aServerThatEndsDuringTheChecksStartsNothing() throws Exception {
        CountDownLatch checking = new CountDownLatch(1);
        CountDownLatch ended = new CountDownLatch(1);
        agent.during = tool -> {
            if ("server_info".equals(tool)) {
                checking.countDown();
                try {
                    ended.await(PATIENCE, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
        };
        CompletableFuture<JsonNode> asked = CompletableFuture.supplyAsync(
                () -> server.handle(call(7, "client_launch", "{}")));
        assertTrue(checking.await(PATIENCE, TimeUnit.SECONDS));

        server.letGo();
        ended.countDown();

        assertNull(asked.get(PATIENCE, TimeUnit.SECONDS));
        assertNothingWasStarted();
        agent.during = tool -> { };
        assertRefused("launch_failed", launch(), "VitaminMCP is ending");
    }

    @Test
    void aServerThatEndsWhileAStartIsPreparedLeavesNothingBehind() throws Exception {
        serve(PATIENT, true);
        multimc.mayPrepare = new CountDownLatch(1);
        ByteArrayOutputStream answers = new ByteArrayOutputStream();
        CompletableFuture<Void> running;
        try (PipedOutputStream typed = new PipedOutputStream()) {
            PipedInputStream input = new PipedInputStream(typed);
            running = CompletableFuture.runAsync(() -> run(input, answers));
            type(typed, 7, "client_launch", "{}");
            assertTrue(multimc.preparing.tryAcquire(PATIENCE, TimeUnit.SECONDS));
        }
        multimc.mayPrepare.countDown();

        running.get(PATIENCE, TimeUnit.SECONDS);

        assertEquals("stopped", said(MAPPER.readTree(answers.toString(StandardCharsets.UTF_8))
                .path("result")).path("status").asText());
        try (Stream<Path> left = Files.list(LaunchTicket.directory())) {
            assertEquals(List.of("launch.lock"),
                    left.map(file -> file.getFileName().toString()).toList());
        }
    }

    @Test
    void theControlsAreGivenBackWhileAGameStillTakesItsTimeToClose() throws Exception {
        StandInMultiMc.Game game = slowGame();
        StandInMod mod = actingMod();
        CompletableFuture<JsonNode> act = act(mod);

        assertControlsDoNotWaitFor(game, mod, CompletableFuture.runAsync(server::letGo));
        act.get(PATIENCE, TimeUnit.SECONDS);
    }

    @Test
    void aClosedServerGivesTheControlsBackInTheSameWay() throws Exception {
        StandInMultiMc.Game game = slowGame();
        StandInMod mod = actingMod();

        assertControlsDoNotWaitFor(game, mod, runUntilItActs(mod));
    }

    @Test
    void aGameThatDoesNotAnswerForTheControlsIsClosedAtOnce() throws Exception {
        StandInMultiMc.Game game = slowGame();
        StandInMod mod = actingMod();
        mod.actIsSilent = true;
        act(mod);

        assertGameDoesNotWaitForItsControls(
                game, mod, CompletableFuture.runAsync(server::letGo));
    }

    @Test
    void aClosedServerClosesThatGameAtOnceToo() throws Exception {
        StandInMultiMc.Game game = slowGame();
        StandInMod mod = actingMod();
        mod.actIsSilent = true;

        assertGameDoesNotWaitForItsControls(game, mod, runUntilItActs(mod));
    }

    private CompletableFuture<JsonNode> act(StandInMod mod) throws Exception {
        CompletableFuture<JsonNode> act = CompletableFuture.supplyAsync(
                () -> server.handle(call(9, "client_act", JUMP)));
        until(() -> !mod.asked(ClientWire.ACT).isEmpty());
        return act;
    }

    private CompletableFuture<Void> runUntilItActs(StandInMod mod) throws Exception {
        try (PipedOutputStream typed = new PipedOutputStream()) {
            PipedInputStream input = new PipedInputStream(typed);
            CompletableFuture<Void> running = CompletableFuture.runAsync(
                    () -> run(input, new ByteArrayOutputStream()));
            type(typed, 9, "client_act", JUMP);
            until(() -> !mod.asked(ClientWire.ACT).isEmpty());
            return running;
        }
    }

    private StandInMultiMc.Game slowGame() throws Exception {
        launch();
        StandInMultiMc.Game game = game()
                .introduce(StandInAgent.PLAYER_UUID, StandInAgent.PLAYER).start();
        multimc.mayEnd = new CountDownLatch(1);
        return game;
    }

    private StandInMod actingMod() throws IOException {
        agent.online = true;
        StandInMod mod = mod();
        mod.hello.put("control", true);
        mod.actsUntilStopped = true;
        return mod;
    }

    private void assertControlsDoNotWaitFor(StandInMultiMc.Game game, StandInMod mod,
            CompletableFuture<Void> ending) throws Exception {
        assertThrows(IOException.class, game::hear);
        assertTrue(mod.released.tryAcquire(10, TimeUnit.SECONDS));
        assertFalse(ending.isDone());
        assertTrue(game.process.isAlive());

        multimc.mayEnd.countDown();

        ending.get(PATIENCE, TimeUnit.SECONDS);
        assertFalse(game.process.isAlive());
    }

    private void assertGameDoesNotWaitForItsControls(StandInMultiMc.Game game, StandInMod mod,
            CompletableFuture<Void> ending) throws Exception {
        assertTimeoutPreemptively(Duration.ofSeconds(4),
                () -> assertThrows(IOException.class, game::hear));
        assertTrue(mod.released.tryAcquire(10, TimeUnit.SECONDS));

        multimc.mayEnd.countDown();

        ending.get(PATIENCE, TimeUnit.SECONDS);
        assertFalse(game.process.isAlive());
    }

    private static void type(OutputStream typed, int id, String tool, String arguments)
            throws IOException {
        typed.write((call(id, tool, arguments) + "\n").getBytes(StandardCharsets.UTF_8));
        typed.flush();
    }

    private static String status(CompletableFuture<JsonNode> answer) throws Exception {
        return said(answer.get(PATIENCE, TimeUnit.SECONDS)).path("status").asText();
    }

    private static void until(BooleanSupplier done) throws InterruptedException {
        long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(PATIENCE);
        while (!done.getAsBoolean()) {
            assertTrue(System.nanoTime() < until, "it did not happen");
            Thread.sleep(10);
        }
    }

    private void run(PipedInputStream input, OutputStream answers) {
        try {
            server.run(input, answers);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private void serve(LaunchTools.Limits limits, boolean control) {
        serve(tools(limits, control, true));
    }

    private void serve(String system, Map<String, String> environment) {
        serve(tools(QUICK, true, LaunchTools.hasDisplay(system, environment::get)));
    }

    private LaunchTools tools(LaunchTools.Limits limits, boolean control, boolean display) {
        return new LaunchTools(multimc.launcher,
                new ModJars("4.1.0", jars.toString(), null, null, Duration.ofSeconds(5)),
                control, display, limits);
    }

    private void serve(LaunchTools tools) {
        if (server != null) {
            server.stopControl().join();
        }
        server = new VitaminMcpServer(tools, () -> temporary.resolve("no-runner"));
        session("lobby");
    }

    private void session(String name) {
        session(name, PORT);
    }

    private void session(String name, int port) {
        JsonNode started = server.handle(call(1, "session_start", MAPPER.createObjectNode()
                .put("session", name).put("host", "127.0.0.1").put("port", port)
                .put("mcpPort", agent.port()).put("token", TOKEN).toString())).path("result");
        assertFalse(started.path("isError").asBoolean(true), started.toString());
    }

    private void handshake(ProcessHandle process) throws IOException {
        handshake(process.pid(), process.info().startInstant().orElseThrow().toEpochMilli());
    }

    private void handshake(long pid, long started) throws IOException {
        new LocalHandshake("127.0.0.1", agent.port(), PORT, TOKEN, "4.1.0", "Paper", pid, started)
                .write();
    }

    private void local(String host, int port, String token) {
        LaunchTools.requireLocal("lobby", host, port, agent.port(), token);
    }

    private void assertNothingWasStarted() throws IOException {
        assertFalse(multimc.isAsked());
        try (Stream<Path> prepared = Files.list(multimc.instances)) {
            assertEquals(List.of(), prepared.toList());
        }
    }

    private static void assertNotLocal(org.junit.jupiter.api.function.Executable check) {
        String why = assertThrows(IllegalStateException.class, check).getMessage();
        assertTrue(why.startsWith("server_not_local: "), why);
    }

    private void jar(String minecraft, String release) throws IOException {
        try (ZipOutputStream jar = new ZipOutputStream(Files.newOutputStream(
                jars.resolve("vitaminmcp-client-mod-" + minecraft + ".jar")))) {
            jar.putNextEntry(new ZipEntry("fabric.mod.json"));
            jar.write(("{\"version\":\"" + release + "\"}").getBytes(StandardCharsets.UTF_8));
        }
    }

    private StandInMultiMc.Game game() throws Exception {
        StandInMultiMc.Game game = multimc.game();
        open.add(game);
        return game;
    }

    private StandInMultiMc.Game onServer() throws Exception {
        launch();
        StandInMultiMc.Game game = game()
                .introduce(StandInAgent.PLAYER_UUID, StandInAgent.PLAYER).start().join();
        game.announce(StandInMod.FIRST);
        until(() -> multimc.launcher.status().instanceId().isPresent());
        agent.online = true;
        return game;
    }

    private StandInMod mod() throws IOException {
        StandInMod mod = new StandInMod(StandInMod.FIRST);
        open.add(mod);
        return mod;
    }

    private JsonNode launch() {
        return launch("{}");
    }

    private JsonNode launch(String arguments) {
        return server.handle(call(2, "client_launch", arguments)).path("result");
    }

    private static String request(String method) {
        return "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"" + method + "\"}";
    }

    private static String call(int id, String tool, String arguments) {
        try {
            ObjectNode request = MAPPER.createObjectNode()
                    .put("jsonrpc", "2.0").put("id", id).put("method", "tools/call");
            request.putObject("params").put("name", tool)
                    .set("arguments", MAPPER.readTree(arguments));
            return request.toString();
        } catch (IOException e) {
            throw new IllegalArgumentException(arguments, e);
        }
    }

    private static JsonNode said(JsonNode result) {
        String text = result.path("content").path(0).path("text").asText();
        assertFalse(result.path("isError").asBoolean(true), text);
        try {
            return MAPPER.readTree(text);
        } catch (IOException e) {
            throw new IllegalArgumentException(text, e);
        }
    }

    private static void assertRefused(String code, JsonNode result, String... told) {
        String text = result.path("content").path(0).path("text").asText();
        assertTrue(result.path("isError").asBoolean(), text);
        assertTrue(text.startsWith(code + ": "), text);
        for (String part : told) {
            assertTrue(text.contains(part), text);
        }
    }
}
