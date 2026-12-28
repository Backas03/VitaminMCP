package moe.vitamin.minecraft.mcp.testkit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import moe.vitamin.minecraft.mcp.bot.core.BotRunner;
import moe.vitamin.minecraft.mcp.contract.client.ScreenshotRequest;
import moe.vitamin.minecraft.mcp.contract.client.WaitRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ScenarioRunnerTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final BotSource NO_BOTS = () -> {
        throw new IllegalStateException("no bots here: the runner did not start");
    };

    @TempDir
    Path directory;

    private final List<String> calls = Collections.synchronizedList(new ArrayList<>());
    private volatile boolean matches = true;
    private volatile ObjectNode mode = MAPPER.createObjectNode().put("readOnly", false);
    private volatile ObjectNode modeAfterAWait = mode;
    private final AtomicInteger infos = new AtomicInteger();
    private volatile Set<Integer> dropped = Set.of();
    private volatile Function<JsonNode, ObjectNode> waited;
    private HttpServer server;
    private AgentClient agent;

    @BeforeEach
    void startAgent() throws IOException {
        server = HttpServer.create(
                new InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 0);
        server.createContext("/mcp", exchange -> {
            JsonNode params = MAPPER.readTree(exchange.getRequestBody()).path("params");
            String tool = params.path("name").asText();
            calls.add(tool + " " + params.path("arguments"));
            ObjectNode value = MAPPER.createObjectNode();
            if (tool.equals("server_info") && dropped.contains(infos.incrementAndGet())) {
                exchange.close();
                return;
            }
            if (tool.equals("server_info") && mode == null) {
                exchange.sendResponseHeaders(500, -1);
                exchange.close();
                return;
            }
            if (tool.equals("wait_for")) {
                mode = modeAfterAWait;
            }
            switch (tool) {
                case "server_info" -> value.put("latestEventCursor", "events:41")
                        .put("latestLogCursor", "logs:7").setAll(mode);
                case "wait_for" -> value.put("matched", matches).putArray("recentLogs")
                        .add("a line");
                case "state_query" -> value.put("view", "CHEST").put("title", "Shop")
                        .put("block", "STONE");
                case "command_exec" -> value.put("dispatched", true);
                default -> value.putArray("items");
            }
            if (tool.equals("wait_for") && waited != null) {
                value.setAll(waited.apply(params.path("arguments")));
            }
            ObjectNode response = MAPPER.createObjectNode();
            response.put("jsonrpc", "2.0").put("id", 1);
            response.putObject("result").putArray("content").addObject()
                    .put("type", "text").put("text", value.toString());
            byte[] bytes = response.toString().getBytes(StandardCharsets.UTF_8);
            try (exchange) {
                exchange.sendResponseHeaders(200, bytes.length);
                exchange.getResponseBody().write(bytes);
            }
        });
        server.start();
        agent = new AgentClient("127.0.0.1", server.getAddress().getPort(), "test");
    }

    @AfterEach
    void stopAgent() {
        server.stop(0);
    }

    @Test
    void aReadOnlyRunRefusesEverythingBeforeRunningAnythingIfOneStepMayWrite() {
        for (String step : List.of("spawn", "despawn", "move_to", "break_block",
                "attack_entity", "use_block", "use_entity", "hold_item", "drop_item",
                "place_block", "jump", "sneak", "sprint", "look_at", "assert_reachable",
                "command", "chat", "console", "click_slot", "close_menu", "assert_message",
                "press_key", "type_text", "click_widget", "click_at", "scroll",
                "sleep", "client_dance", "Console", " wait_for", "")) {
            RecordingClient client = new RecordingClient();

            IllegalStateException refused = assertThrows(IllegalStateException.class,
                    () -> runner(client, true).run("[{\"action\":\"wait_for\"},"
                            + "{\"action\":\"screenshot\"},{\"action\":\"" + step + "\"}]"));

            assertTrue(refused.getMessage().contains("step 3 ('" + step + "')"),
                    refused.getMessage());
            assertTrue(refused.getMessage().contains("Nothing was run"), refused.getMessage());
            assertTrue(refused.getMessage().contains("read-only: false"), refused.getMessage());
            assertTrue(refused.getMessage().contains("Only the person who runs the server"),
                    refused.getMessage());
            assertTrue(refused.getMessage().contains("do not change that file for them"),
                    refused.getMessage());
            assertEquals(List.of(), calls, step);
            assertEquals(List.of(), client.asked, step);
        }
        assertThrows(IllegalStateException.class, () -> runner(new RecordingClient(), true)
                .run("[{\"action\":\"wait_for\"},{\"bot\":\"Tester1\"}]"));
        assertEquals(List.of(), calls);
    }

    @Test
    void aReadOnlyRunOfStepsThatOnlyReadGoesThrough() {
        RecordingClient client = new RecordingClient();

        ScenarioResult result = runner(client, true).run("""
                [{"action":"wait_for","condition":"player_online","name":"Backas"},
                 {"action":"assert_block","x":1,"y":2,"z":3,"material":"stone"},
                 {"action":"assert_player","player":"Backas","online":true},
                 {"action":"assert_inventory","player":"Backas","title":"Shop"},
                 {"action":"assert_event","eventType":"PlayerJoinEvent"},
                 {"action":"client_settled"},
                 {"action":"client_pack_loaded"},
                 {"action":"client_screen_open","title":"Shop"},
                 {"action":"screenshot"}]
                """);

        assertTrue(result.passed(), result.describe());
        assertEquals(9, result.steps().size());
        assertFalse(calls.stream().anyMatch(call -> call.startsWith("command_exec")),
                calls.toString());
    }

    @Test
    void clientStepsPassOnWhatTheyWereGiven() {
        RecordingClient client = new RecordingClient();

        ScenarioResult result = runner(client, false).run("""
                [{"action":"screenshot"},
                 {"action":"screenshot","client":"6f0f","annotate":"slots","timeoutMillis":2000},
                 {"action":"screenshot","width":2560,"height":1440,"guiScale":0},
                 {"action":"client_settled","timeoutMillis":null},
                 {"action":"client_pack_loaded","client":"6f0f","timeoutMillis":3000},
                 {"action":"client_screen_open","title":"Shop"}]
                """);

        assertTrue(result.passed(), result.describe());
        assertEquals(List.of(
                "'' " + new ScreenshotRequest(15_000, "none"),
                "'6f0f' " + new ScreenshotRequest(2_000, "slots"),
                "'' " + new ScreenshotRequest(15_000, "none", 2560, 1440, 0),
                "'' " + new WaitRequest("settled", null, 15_000),
                "'6f0f' " + new WaitRequest("pack_loaded", null, 3_000),
                "'' " + new WaitRequest("screen_open", "Shop", 15_000)), client.asked);
        assertEquals("C:/shots/000001.png", result.steps().get(0).detail());
    }

    @Test
    void clientStepsRefuseWhatTheyCannotUseWithoutAskingTheClient() {
        for (String step : List.of(
                "{\"action\":\"screenshot\",\"annotate\":\"all\"}",
                "{\"action\":\"screenshot\",\"timeoutMillis\":0}",
                "{\"action\":\"screenshot\",\"width\":1920}",
                "{\"action\":\"screenshot\",\"width\":\"1920\",\"height\":1080}",
                "{\"action\":\"screenshot\",\"width\":7680,\"height\":4320}",
                "{\"action\":\"screenshot\",\"guiScale\":1.5}",
                "{\"action\":\"screenshot\",\"timeoutMillis\":\"soon\"}",
                "{\"action\":\"client_settled\",\"timeoutMillis\":60001}",
                "{\"action\":\"client_settled\",\"title\":\"Shop\"}")) {
            RecordingClient client = new RecordingClient();

            ScenarioResult result = runner(client, false).run("[" + step + "]");

            assertFalse(result.passed(), step);
            assertEquals(List.of(), client.asked, step);
        }
    }

    @Test
    void playerNamesARealPlayerWhereBotNamedABot() {
        ScenarioResult result = runner(new RecordingClient(), false).run("""
                [{"action":"assert_player","player":"Backas","online":true},
                 {"action":"assert_inventory","player":"Backas","title":"Shop"}]
                """);

        assertTrue(result.passed(), result.describe());
        String waited = only("wait_for");
        assertTrue(waited.contains("\"name\":\"Backas\""), waited);
        assertFalse(waited.contains("\"player\""), waited);
        String read = only("state_query");
        assertTrue(read.contains("\"target\":\"Backas\""), read);
    }

    @Test
    void botAndPlayerTogetherOrNeitherIsRefused() {
        for (String action : List.of("assert_player", "assert_inventory")) {
            ScenarioResult both = runner(new RecordingClient(), false).run("[{\"action\":\""
                    + action + "\",\"bot\":\"Tester1\",\"player\":\"Backas\"}]");
            ScenarioResult neither = runner(new RecordingClient(), false).run(
                    "[{\"action\":\"" + action + "\"}]");

            assertTrue(both.failure().detail().contains("not both"), both.describe());
            assertTrue(neither.failure().detail().contains("'bot'"), neither.describe());
        }
    }

    @Test
    void aFailedStepEndsWithWhatTheClientShowed() {
        matches = false;
        String scenario = "[{\"action\":\"assert_player\",\"bot\":\"Tester1\"}]";
        ScenarioResult without = runner(
                ClientSteps.unavailable("off"), false).run(scenario);
        RecordingClient client = new RecordingClient();
        long before = System.currentTimeMillis();

        client.evidence = "";
        assertEquals(without, runner(client, false).run(scenario));

        client.evidence = "client screenshot: C:/shots/000001.png";
        ScenarioResult.StepResult failed = runner(client, false).run(scenario).failure();
        assertEquals(without.failure().detail(), failed.detail());
        assertEquals(without.failure().evidence() + "\nclient screenshot: C:/shots/000001.png",
                failed.evidence());
        assertEquals(2, client.since.size());
        assertTrue(client.since.get(0) >= before
                && client.since.get(1) <= System.currentTimeMillis(), client.since.toString());
    }

    @Test
    void aFailedWaitKeepsFortyLinesAsEvidenceWhateverThePluginGivesByDefault() {
        Map<String, Integer> logsPerStep = Map.of(
                "{\"action\":\"wait_for\",\"condition\":\"player_online\"}", 40,
                "{\"action\":\"wait_for\",\"condition\":\"player_online\",\"recentLimit\":3}", 40,
                "{\"action\":\"assert_event\",\"eventType\":\"PlayerJoinEvent\"}", 0,
                "{\"action\":\"chat\",\"client\":\"paired\",\"message\":\"hi\"}", 40);
        Function<JsonNode, ObjectNode> current =
                arguments -> timedOut("player_online", arguments.path("recentLimit").asInt(10));
        Function<JsonNode, ObjectNode> older = arguments -> timedOut("player_online", 40);

        for (Function<JsonNode, ObjectNode> plugin : List.of(current, older)) {
            waited = plugin;
            logsPerStep.forEach((step, logs) -> {
                String evidence = runner(new RecordingClient(), false).run("[" + step + "]")
                        .failure().evidence();

                assertEquals(40, evidence.split("an event", -1).length - 1, step);
                assertEquals(logs, evidence.split("a line", -1).length - 1, step);
            });
        }
    }

    @Test
    void anOlderPluginThatRepeatsTheLimitDoesNotChangeWhatAFailedWaitSays() {
        Map<String, String> said = Map.of(
                "player_online {name=Backas}", "player_online {name=Backas}",
                "player_online {name=Backas, recentLimit=40}", "player_online {name=Backas}",
                "player_online {recentLimit=40, name=Backas}", "player_online {name=Backas}",
                "inventory_open {recentLimit=40}", "inventory_open");

        said.forEach((condition, expected) -> {
            waited = arguments -> timedOut(condition, 40);

            assertEquals("timed out waiting for " + expected, runner(new RecordingClient(), false)
                    .run("[{\"action\":\"wait_for\"}]").failure().detail());
        });
    }

    private static ObjectNode timedOut(String condition, int recent) {
        ObjectNode answer = MAPPER.createObjectNode()
                .put("matched", false).put("condition", condition);
        answer.putArray("recentEvents").addAll(
                Collections.nCopies(recent, MAPPER.getNodeFactory().textNode("an event")));
        answer.putArray("recentLogs").addAll(
                Collections.nCopies(recent, MAPPER.getNodeFactory().textNode("a line")));
        return answer;
    }

    @Test
    void aCaptureThatFailsLeavesTheFailureAsItWas() {
        matches = false;
        String scenario = "[{\"action\":\"assert_player\",\"bot\":\"Tester1\"}]";
        RecordingClient client = new RecordingClient();
        client.evidence = null;

        assertEquals(runner(ClientSteps.unavailable("off"), false).run(scenario),
                runner(client, false).run(scenario));
    }

    @Test
    void aStepThatPassesIsNotCaptured() {
        RecordingClient client = new RecordingClient();

        assertTrue(runner(client, false).run("[{\"action\":\"wait_for\"}]").passed());

        assertEquals(List.of(), client.since);
    }

    @Test
    void onlyAStepThatNeedsABotFailsWithoutOne() {
        ScenarioResult result = runner(new RecordingClient(), false).run("""
                [{"action":"console","command":"say hi"},
                 {"action":"assert_inventory","player":"Backas","title":"Shop"},
                 {"action":"jump","bot":"Tester1"},
                 {"action":"console","command":"never"}]
                """);

        assertFalse(result.passed());
        assertEquals(3, result.failure().index());
        assertEquals("no bots here: the runner did not start", result.failure().detail());
        assertFalse(calls.stream().anyMatch(call -> call.contains("never")), calls.toString());
    }

    @Test
    void aMatrixRunLaunchesItsRunnerOnceAndOnlyWhenAStepNeedsIt() throws IOException {
        Path starts = directory.resolve("starts");
        Path ends = directory.resolve("ends");
        Path script = directory.resolve("runner.mjs");
        Files.writeString(script, """
                import { appendFileSync } from 'node:fs';
                import { createInterface } from 'node:readline';
                appendFileSync(%s, 'x');
                console.log('ready\\t772');
                for await (const line of createInterface({input: process.stdin})) {
                  const [verb] = line.split('\\t');
                  if (verb === 'shutdown') break;
                  console.log(verb === 'spawn' ? 'ok\\tspawn\\t0\\t64\\t0' : 'ok\\t' + verb);
                }
                appendFileSync(%s, 'x');
                process.exit(0);
                """.formatted(MAPPER.writeValueAsString(starts.toString()),
                MAPPER.writeValueAsString(ends.toString())));
        BotRunner launched;

        try (MatrixRunner.BotsWhenNeeded bots =
                     new MatrixRunner.BotsWhenNeeded(script, "127.0.0.1", 25565)) {
            ScenarioRunner runner = new ScenarioRunner(
                    bots, agent, ClientSteps.unavailable("none"), null);
            assertTrue(runner.run("[{\"action\":\"console\",\"command\":\"say hi\"}]").passed());
            assertFalse(Files.exists(starts));

            ScenarioResult result = runner.run("""
                    [{"action":"spawn","bot":"Tester1"},{"action":"jump","bot":"Tester1"}]
                    """);

            assertTrue(result.passed(), result.describe());
            assertEquals("x", Files.readString(starts));
            launched = bots.bots();
            assertTrue(launched.isRunning());
        }
        assertFalse(launched.isRunning());
        assertEquals("x", Files.readString(ends));
    }

    @Test
    void aMatrixRunnerThatCannotStartFailsOnlyTheStepThatNeededIt() {
        try (MatrixRunner.BotsWhenNeeded bots = new MatrixRunner.BotsWhenNeeded(
                directory.resolve("no-runner.mjs"), "127.0.0.1", 25565)) {
            ScenarioResult result = new ScenarioRunner(
                    bots, agent, ClientSteps.unavailable("none"), null).run("""
                    [{"action":"console","command":"say hi"},{"action":"spawn","bot":"Tester1"}]
                    """);

            assertFalse(result.passed());
            assertEquals(2, result.failure().index());
            assertFalse(result.failure().detail().isBlank());
        }
    }

    @Test
    void aRefusedScenarioGivesTheReasonItWasToldAndRunsNothing() {
        String why = "The agent did not say whether bots may act.";
        IllegalStateException refused = assertThrows(IllegalStateException.class,
                () -> new ScenarioRunner(NO_BOTS, agent, new RecordingClient(), why)
                        .run("[{\"action\":\"wait_for\"},{\"action\":\"jump\"}]"));

        assertTrue(refused.getMessage().startsWith(why + " Nothing was run: step 2 ('jump')"),
                refused.getMessage());
        assertFalse(refused.getMessage().contains("read-only"), refused.getMessage());
        assertEquals(List.of(), calls);
    }

    @Test
    void aStepThatWritesIsRefusedOnceTheAgentStopsAllowingItDuringTheRun() {
        ObjectNode writable = mode;
        Map<String, ObjectNode> later = new LinkedHashMap<>();
        later.put("running read-only", MAPPER.createObjectNode().put("readOnly", true));
        later.put("has no 'readOnly'", MAPPER.createObjectNode());
        later.put("asking it failed: The agent returned HTTP 500", null);

        later.forEach((why, now) -> {
            mode = writable;
            modeAfterAWait = now;
            calls.clear();

            ScenarioResult result = runner(new RecordingClient(), false).run("""
                    [{"action":"console","command":"first"},
                     {"action":"wait_for"},
                     {"action":"assert_player","player":"Backas"},
                     {"action":"console","command":"second"},
                     {"action":"console","command":"third"}]
                    """);

            assertFalse(result.passed(), why);
            assertEquals(4, result.failure().index(), why);
            String said = result.failure().detail();
            assertTrue(said.contains(why), said);
            assertEquals(why.contains("running"), said.contains("running read-only"), said);
            assertTrue(said.endsWith(
                    " Step 4 ('console') was not run; the steps before it were."), said);
            assertEquals(List.of("command_exec {\"command\":\"first\"}"), calls.stream()
                    .filter(call -> call.startsWith("command_exec")).toList());
            assertEquals(5, calls.stream().filter("server_info {}"::equals).count(), why);
        });
    }

    @Test
    void aConnectionThatBreaksOnceBeforeAStepIsAskedAgainAndTheStepRuns() {
        dropped = Set.of(2);

        assertTrue(runConsole().passed());

        assertEquals(3, infos.get());
        assertEquals("command_exec {\"command\":\"say hi\"}", only("command_exec"));
    }

    @Test
    void aConnectionThatBreaksTwiceRefusesTheStepAndSaysWhy() {
        dropped = Set.of(2, 3);

        String said = runConsole().failure().detail();

        assertTrue(said.contains("asking it failed: Could not reach the agent at "), said);
        assertFalse(said.contains("running read-only"), said);
        assertEquals(3, infos.get());
        assertFalse(calls.stream().anyMatch(call -> call.startsWith("command_exec")));
    }

    @Test
    void anAgentThatCameBackReadOnlyIsNotTakenForTheOneBefore() {
        dropped = Set.of(3);
        modeAfterAWait = MAPPER.createObjectNode().put("readOnly", true);

        ScenarioResult result = runner(new RecordingClient(), false).run(
                "[{\"action\":\"wait_for\"},{\"action\":\"console\",\"command\":\"stop\"}]");

        assertTrue(result.failure().detail().contains("running read-only"), result.describe());
        assertEquals(4, infos.get());
        assertFalse(calls.stream().anyMatch(call -> call.startsWith("command_exec")));
    }

    @Test
    void anAnswerThatIsAnErrorOrSaysNoModeIsNotAskedForAgain() {
        Map<String, ObjectNode> answers = new LinkedHashMap<>();
        answers.put("HTTP 500", null);
        answers.put("has no 'readOnly'", MAPPER.createObjectNode());
        answers.put("running read-only", MAPPER.createObjectNode().put("readOnly", true));

        answers.forEach((why, answer) -> {
            mode = answer;
            infos.set(0);

            String said = runConsole().failure().detail();

            assertTrue(said.contains(why), said);
            assertEquals(2, infos.get(), why);
        });
    }

    private ScenarioResult runConsole() {
        return runner(new RecordingClient(), false).run(
                "[{\"action\":\"console\",\"command\":\"say hi\"}]");
    }

    @Test
    void aBlankTitleFailsTheStepInTheWordsOfTheRequestWithoutAskingTheClient() {
        for (String title : List.of("", " ")) {
            RecordingClient client = new RecordingClient();

            ScenarioResult result = runner(client, false).run(
                    "[{\"action\":\"client_screen_open\",\"title\":\"" + title + "\"}]");

            assertFalse(result.passed());
            assertEquals("title must not be blank. Leave it out to wait for any screen.",
                    result.failure().detail());
            assertEquals(List.of(), client.asked);
        }
    }

    @Test
    void aStepWithClientIsDoneByTheClientAndTheControlsAreGivenBackOnce() {
        RecordingClient client = new RecordingClient();

        ScenarioResult result = runner(client, false).run("""
                [{"action":"click_slot","client":"paired","slot":13},
                 {"action":"console","command":"say hi"},
                 {"action":"press_key","client":"6f0f","key":"key.inventory"}]
                """);

        assertTrue(result.passed(), result.describe());
        assertEquals(List.of(
                "'paired' {\"action\":\"click_slot\",\"client\":\"paired\",\"slot\":13}",
                "'6f0f' {\"action\":\"press_key\",\"client\":\"6f0f\","
                        + "\"key\":\"key.inventory\"}"), client.asked);
        assertEquals("done by the client", result.steps().get(0).detail());
        assertEquals(1, client.released);
    }

    @Test
    void theControlsAreGivenBackHoweverTheScenarioEnds() {
        String press = "{\"action\":\"press_key\",\"client\":\"paired\",\"key\":\"key.jump\"}";
        for (String scenario : List.of("[" + press + "]", "[" + press + ",{}]", "not json", "{}",
                "[" + press + ",{\"action\":\"console\"}]",
                "[" + press + ",{\"action\":\"sleep\"}]")) {
            RecordingClient client = new RecordingClient();
            runner(client, false).run(scenario);
            assertEquals(1, client.released, scenario);
        }

        RecordingClient refusing = new RecordingClient();
        refusing.refusal = new IllegalStateException("busy: someone else holds the controls");
        ScenarioResult.StepResult failed = runner(refusing, false).run("[" + press + "]").failure();
        assertEquals("busy: someone else holds the controls", failed.detail());
        assertEquals(1, refusing.released);

        RecordingClient readOnly = new RecordingClient();
        assertThrows(IllegalStateException.class,
                () -> runner(readOnly, true).run("[" + press + "]"));
        assertEquals(List.of(), readOnly.asked);
        assertEquals(1, readOnly.released);
    }

    @Test
    void aClientStepIsRefusedOnceTheAgentIsReadOnly() {
        RecordingClient client = new RecordingClient();
        modeAfterAWait = MAPPER.createObjectNode().put("readOnly", true);

        ScenarioResult result = runner(client, false).run("""
                [{"action":"wait_for"},{"action":"jump","client":"paired"}]
                """);

        assertTrue(result.failure().detail().contains("running read-only"), result.describe());
        assertEquals(List.of(), client.asked);
    }

    @Test
    void whoDoesAStepIsNeverGuessed() {
        Map<String, String> refusals = new LinkedHashMap<>();
        refusals.put("{\"action\":\"jump\",\"bot\":\"Tester1\",\"client\":\"paired\"}",
                "step takes 'bot' or 'client', not both");
        refusals.put("{\"action\":\"jump\",\"client\":\" \"}", "'client' must be \"paired\"");
        refusals.put("{\"action\":\"press_key\",\"bot\":\"Tester1\",\"key\":\"key.jump\"}",
                "only a real client can do 'press_key'");
        refusals.put("{\"action\":\"click_at\"}", "only a real client can do 'click_at'");

        refusals.forEach((step, why) -> {
            RecordingClient client = new RecordingClient();
            ScenarioResult result = runner(client, false).run("[" + step + "]");
            assertTrue(result.failure().detail().startsWith(why), result.describe());
            assertEquals(List.of(), client.asked);
        });
    }

    @Test
    void chatFromTheClientPassesOnlyOnceTheServerSawIt() {
        String chat = "[{\"action\":\"chat\",\"client\":\"paired\",\"message\":\"hi\","
                + "\"timeoutMillis\":100}]";

        ScenarioResult arrived = runner(new RecordingClient(), false).run(chat);

        assertTrue(arrived.passed(), arrived.describe());
        assertEquals("server received player chat, done by the client",
                arrived.steps().get(0).detail());
        assertEquals("wait_for {\"condition\":\"event\",\"eventType\":\"AsyncChatEvent\","
                + "\"player\":\"Backas\",\"sinceSequence\":41,\"timeoutMillis\":100,"
                + "\"recentLimit\":40}",
                only("wait_for"));

        matches = false;
        ScenarioResult lost = runner(new RecordingClient(), false).run(chat);
        assertTrue(lost.failure().detail().startsWith("chat never reached AsyncChatEvent"),
                lost.describe());
    }

    @Test
    void aCancelledScenarioStopsBeforeItsNextStepAndCapturesNothing() {
        RecordingClient client = new RecordingClient();
        AtomicInteger asked = new AtomicInteger();

        ScenarioResult result = new ScenarioRunner(NO_BOTS, agent, client, null,
                () -> asked.incrementAndGet() > 1).run("""
                [{"action":"jump","client":"paired"},{"action":"console","command":"never"}]
                """);

        assertEquals(2, result.failure().index());
        assertEquals("the scenario was cancelled before this step", result.failure().detail());
        assertEquals(1, client.asked.size());
        assertEquals(List.of(), client.since);
        assertFalse(calls.stream().anyMatch(call -> call.contains("never")), calls.toString());
        assertEquals(1, client.released);
    }

    private ScenarioRunner runner(ClientSteps clients, boolean readOnly) {
        return new ScenarioRunner(
                NO_BOTS, agent, clients, readOnly ? ScenarioRunner.READ_ONLY : null);
    }

    private String only(String tool) {
        List<String> asked = calls.stream().filter(call -> call.startsWith(tool + " ")).toList();
        assertEquals(1, asked.size(), calls.toString());
        return asked.get(0);
    }

    private static final class RecordingClient implements ClientSteps {

        private final List<String> asked = new ArrayList<>();
        private final List<Long> since = new ArrayList<>();
        private String evidence = "";
        private RuntimeException refusal;
        private int released;

        @Override
        public String screenshot(String client, ScreenshotRequest request) {
            asked.add("'" + client + "' " + request);
            return "C:/shots/000001.png";
        }

        @Override
        public String waitFor(String client, WaitRequest request) {
            asked.add("'" + client + "' " + request);
            return "matched";
        }

        @Override
        public Acted act(String client, JsonNode step) {
            asked.add("'" + client + "' " + step);
            if (refusal != null) {
                throw refusal;
            }
            return new Acted("done by the client", "Backas");
        }

        @Override
        public void release() {
            released++;
        }

        @Override
        public String evidence(long sinceEpochMillis) {
            since.add(sinceEpochMillis);
            if (evidence == null) {
                throw new IllegalStateException("the game is gone");
            }
            return evidence;
        }
    }
}
