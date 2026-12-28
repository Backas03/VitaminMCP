package moe.vitamin.minecraft.mcp.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.LockSupport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ClientActTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String JUMP = "[{\"action\":\"jump\"}]";
    private static final String PROCEED = "[{\"action\":\"click_widget\",\"label\":\"Proceed\"}]";

    @TempDir
    Path home;

    private final List<AutoCloseable> open = new ArrayList<>();
    private volatile Path configuredRunner;
    private String realHome;

    @BeforeEach
    void isolate() {
        assumeTrue(System.getenv("VITAMINMCP_HOME") == null);
        realHome = System.getProperty("user.home");
        System.setProperty("user.home", home.toString());
    }

    @AfterEach
    void stop() throws Exception {
        for (int i = open.size() - 1; i >= 0; i--) {
            open.get(i).close();
        }
        if (realHome != null) {
            System.setProperty("user.home", realHome);
        }
    }

    @Test
    void everyStepGoesOutInOneRequestAndTheAnswerFollowsTheStepsThatWereWritten()
            throws Exception {
        VitaminMcpServer server = server(true);
        StandInMod mod = mod(StandInMod.FIRST);
        StandInAgent agent = agent();
        start(server, "lobby", agent);
        mod.requests.clear();
        agent.calls.clear();
        mod.acted = StandInMod.fixture("act-break");
        ArrayNode results = (ArrayNode) mod.acted.path("results");
        results.addObject().put("type", "slot").put("screen", "Shop\u202e")
                .putObject("at").put("slot", 13);

        JsonNode answer = text(act(server, "[{\"action\":\"break_block\",\"x\":0,\"y\":151,"
                + "\"z\":2},{\"action\":\"click_slot\",\"slot\":13,\"click\":\"shift_left\"}]"));

        assertEquals(MAPPER.readTree("""
                {"client":"6f0f3f0e-6f7b-4a3e-9a53-0c1f6a2f9d11","session":"lobby",
                 "pairedBy":"uuid","minecraftVersion":"1.21.8","phase":"play","visit":3,
                 "synced":true,"syncSkipped":null,"screen":null,"ticks":27,
                 "steps":[
                  {"step":1,"action":"break_block","at":{"block":"0 151 2","face":"north"},
                   "yaw":0.0,"pitch":4.25,"verified":true},
                  {"step":2,"action":"click_slot","at":{"slot":13},"screen":"Shop"}],
                 "shortcuts":["look"]}
                """).toString(), answer.toString());
        List<String> asked = mod.asked("/v1/act");
        assertEquals(1, asked.size(), asked.toString());
        ObjectNode sent = (ObjectNode) MAPPER.readTree(
                asked.get(0).substring("POST /v1/act ".length()));
        String holder = sent.path("holder").asText();
        assertEquals(holder, UUID.fromString(holder).toString());
        ObjectNode expected = StandInMod.fixture("act-break-request");
        expected.put("holder", holder);
        ((ArrayNode) expected.path("steps")).add(MAPPER.readTree("{\"type\":\"slot\","
                + "\"slot\":13,\"key\":\"key.mouse.left\",\"modifiers\":[\"shift\"]}"));
        assertEquals(expected, sent);
        assertEquals(List.of("state_query", "server_info", "wait_for", "server_info"),
                agent.calls.stream().map(call -> call.substring(0, call.indexOf(' '))).toList());

        act(server, JUMP);
        assertNotEquals(holder, MAPPER.readTree(mod.asked("/v1/act").get(1)
                .substring("POST /v1/act ".length())).path("holder").asText());
    }

    @Test
    void everythingInTheWayIsSaidAtOnceAndNothingIsPressed() throws Exception {
        VitaminMcpServer server = server(true);
        StandInMod mod = mod(StandInMod.FIRST);
        StandInAgent agent = agent();
        start(server, "lobby", agent);
        JsonNode features = mod.hello.path("features").deepCopy();

        for (int blocked = 1; blocked < 16; blocked++) {
            boolean off = (blocked & 1) != 0;
            boolean readOnly = (blocked & 2) != 0;
            boolean elsewhere = (blocked & 4) != 0;
            boolean old = (blocked & 8) != 0;
            mod.hello.put("control", !off);
            agent.readOnly = readOnly;
            agent.online = !elsewhere;
            mod.hello.set("features", old ? MAPPER.createArrayNode().add("screenshot") : features);
            for (String client : new String[] {null, "6f0f"}) {
                String said = refusal(act(server, JUMP, client));

                assertEquals(off, said.contains("control_disabled: "), said);
                assertEquals(readOnly, said.contains("read_only: "), said);
                assertEquals(elsewhere, said.contains("not_paired: "), said);
                assertEquals(old, said.contains("wire_mismatch: "), said);
                assertTrue(said.endsWith(" Nothing was pressed."), said);
            }
        }
        assertEquals(List.of(), mod.asked("/v1/act"));

        mod.hello.put("control", false).set("features", features);
        agent.online = true;
        agent.readOnly = false;
        String off = refusal(act(server, JUMP));
        assertTrue(off.contains("config/vitaminmcp-client.properties"), off);
        assertTrue(off.contains("Only the person at the game can turn that on"), off);
        assertTrue(off.contains("do not change that file for them"), off);
        agent.readOnly = null;
        mod.hello.put("control", true);
        String unknown = refusal(act(server, JUMP));
        assertTrue(unknown.contains("read_only: ") && unknown.contains("no 'readOnly'"), unknown);
        assertEquals(List.of(), mod.asked("/v1/act"));
    }

    @Test
    void readOnlyIsAskedAgainRightBeforeTheKeysArePressed() throws Exception {
        VitaminMcpServer server = server(true);
        StandInMod mod = mod(StandInMod.FIRST);
        StandInAgent agent = agent();
        start(server, "lobby", agent);
        agent.during = tool -> agent.readOnly = agent.readOnly || "wait_for".equals(tool);

        String said = refusal(act(server, JUMP));

        assertTrue(said.startsWith("read_only: the agent of session 'lobby'"), said);
        assertEquals(List.of(), mod.asked("/v1/act"));
    }

    @Test
    void onlyAPlayerTheAgentConfirmsPairsAClientForControl() throws Exception {
        VitaminMcpServer server = server(true);
        StandInMod mod = mod(StandInMod.FIRST);
        StandInAgent agent = agent();
        assertTrue(refusal(act(server, JUMP)).contains("not_paired: "));
        start(server, "lobby", agent);
        assertEquals("uuid", text(act(server, JUMP)).path("pairedBy").asText());
        assertEquals("uuid", text(act(server, JUMP, "6f0f")).path("pairedBy").asText());
        int before = mod.asked("/v1/act").size();

        mod.hello.put("phase", "configuration");
        for (String client : new String[] {null, StandInMod.FIRST}) {
            String said = refusal(act(server, JUMP, client));
            assertTrue(said.contains("not_paired: ") && said.contains("phase=configuration"), said);
        }
        mod.hello.put("phase", "play");
        StandInAgent other = agent();
        start(server, "game", other);
        String both = refusal(act(server, JUMP));
        assertTrue(both.contains("[lobby, game]"), both);
        agent.online = false;
        String wrong = refusal(act(server, JUMP, null, "lobby"));
        assertTrue(wrong.contains("not_paired: ") && wrong.contains("'lobby'"), wrong);
        assertEquals("game", text(act(server, JUMP)).path("session").asText());

        ObjectNode notAllowed = StandInMod.fixture("hello-not-allowed");
        mod.hello.set("server", notAllowed.path("server"));
        mod.hello.putNull("player");
        String hidden = refusal(act(server, JUMP));
        assertTrue(hidden.startsWith("server_not_allowed: "), hidden);
        assertEquals(before + 1, mod.asked("/v1/act").size());
    }

    @Test
    void theWindowOfAGameThatIsStillJoiningIsClickedOnceTheServersLogShowsItsPlayer()
            throws Exception {
        VitaminMcpServer server = server(true);
        StandInMod mod = mod(StandInMod.FIRST);
        StandInAgent agent = agent();
        agent.online = false;
        start(server, "lobby", agent);
        mod.hello.put("phase", "configuration");
        mod.acted = (ObjectNode) MAPPER.readTree("""
                {"ticks":1,"phase":"configuration","visit":3,"synced":false,
                 "syncSkipped":"not_in_play","screen":null,"results":[{"type":"widget"}],
                 "shortcuts":[]}""");

        String unseen = refusal(act(server, PROCEED));
        assertTrue(unseen.startsWith("not_paired: ") && unseen.contains("still joining")
                && unseen.contains("'UUID of player Backas is ...'")
                && !unseen.contains(StandInAgent.PLAYER_UUID),
                unseen);
        agent.logged(JoinLog.LOGIN, "UUID of player Backas is " + StandInAgent.PLAYER_UUID);
        for (String client : new String[] {null, StandInMod.FIRST}) {
            for (String session : new String[] {null, "lobby"}) {
                mod.requests.clear();
                JsonNode clicked = text(act(server, PROCEED, client, session));
                assertEquals("uuid", clicked.path("pairedBy").asText());
                assertEquals("lobby", clicked.path("session").asText());
                assertEquals("not_in_play", clicked.path("syncSkipped").asText());
                JsonNode sent = acts(mod).get(0);
                assertTrue(sent.path("joining").asBoolean(), sent.toString());
                assertEquals(3, sent.path("visit").asInt());
            }
        }
        mod.requests.clear();
        assertTrue(scenario(server, "[{\"action\":\"click_widget\",\"label\":\"Proceed\","
                + "\"client\":\"paired\"}]").path("passed").asBoolean());
        assertTrue(acts(mod).get(0).path("joining").asBoolean());
        mod.requests.clear();

        String world = refusal(act(server, "[{\"action\":\"wait_ticks\",\"ticks\":2},"
                + "{\"action\":\"jump\"},{\"action\":\"look_at\",\"x\":0,\"y\":0,\"z\":0}]"));
        assertTrue(world.startsWith("bad_request: ") && world.contains("[jump, look_at]"), world);
        agent.readOnly = true;
        assertTrue(refusal(act(server, PROCEED)).startsWith("read_only: "));
        agent.readOnly = false;
        mod.hello.put("control", false);
        assertTrue(refusal(act(server, PROCEED)).startsWith("control_disabled: "));
        mod.hello.put("control", true);
        ArrayNode features = (ArrayNode) mod.hello.path("features");
        features.remove(features.size() - 1);
        String old = refusal(act(server, PROCEED));
        assertTrue(old.startsWith("wire_mismatch: ") && old.contains("update the mod"), old);
        features.add("act_joining");

        agent.logged("net.minecraft.server.network.ServerConfigurationPacketListenerImpl",
                "Backas lost connection: Disconnected");
        assertTrue(refusal(act(server, PROCEED)).startsWith("not_paired: "));
        agent.broken = Set.of("logs_query");
        assertTrue(refusal(act(server, PROCEED)).contains("Could not ask: {lobby="));
        assertEquals(List.of(), acts(mod));

        mod.hello.put("phase", "play");
        mod.acted = null;
        agent.online = true;
        text(act(server, JUMP));
        assertFalse(acts(mod).get(0).has("joining"));
    }

    @Test
    void aJoiningGameThatNoOrSeveralServersSeeIsLeftAloneWithTheReason() throws Exception {
        VitaminMcpServer server = server(true);
        StandInMod mod = mod(StandInMod.FIRST);
        mod.hello.put("phase", "configuration");
        StandInAgent one = agent();
        start(server, "one", one, 25599);
        for (String session : new String[] {null, "one"}) {
            String elsewhere = refusal(act(server, PROCEED, null, session));
            assertTrue(elsewhere.startsWith("not_paired: ") && elsewhere.contains("still joining")
                    && elsewhere.endsWith("Nothing was pressed."), elsewhere);
        }

        StandInAgent two = agent();
        start(server, "two", two, 25565);
        StandInAgent three = agent();
        start(server, "three", three, 25565);
        String unseen = refusal(act(server, PROCEED));
        assertTrue(unseen.startsWith("not_paired: ") && (unseen.contains("[three, two]")
                || unseen.contains("[two, three]")), unseen);
        for (StandInAgent agent : List.of(one, two, three)) {
            agent.logged(JoinLog.LOGIN, "UUID of player Backas is " + StandInAgent.PLAYER_UUID);
        }
        String several = refusal(act(server, PROCEED));
        assertTrue(several.startsWith("not_paired: ") && several.contains("cannot be told")
                && several.endsWith("Nothing was pressed."), several);
        assertEquals(List.of(), acts(mod));
    }

    @Test
    void aPlayerWhoLeavesWhileTheServerCatchesUpIsNotClickedFor() throws Exception {
        VitaminMcpServer server = server(true);
        StandInMod mod = mod(StandInMod.FIRST);
        mod.hello.put("phase", "configuration");
        StandInAgent agent = agent();
        start(server, "lobby", agent);
        agent.logged(JoinLog.LOGIN, "UUID of player Backas is " + StandInAgent.PLAYER_UUID);

        agent.broken = Set.of("wait_for");
        String behind = refusal(act(server, PROCEED));
        assertTrue(behind.startsWith("cancelled: ") && behind.contains("could not be confirmed")
                && behind.endsWith("Nothing was pressed."), behind);
        agent.broken = Set.of();
        agent.during = tool -> {
            if ("wait_for".equals(tool)) {
                agent.logged(JoinLog.LOGIN, "Backas lost connection: Disconnected");
            }
        };
        String left = refusal(act(server, PROCEED));
        assertTrue(left.startsWith("not_paired: "), left);
        assertEquals(List.of(), acts(mod));
    }

    @Test
    void whatWasMeantForTheWindowIsNotPressedOnceTheGameHasGoneOn() throws Exception {
        VitaminMcpServer server = server(true);
        StandInMod mod = mod(StandInMod.FIRST);
        StandInAgent agent = agent();
        start(server, "lobby", agent);
        agent.logged(JoinLog.LOGIN, "UUID of player Backas is " + StandInAgent.PLAYER_UUID);
        for (String phase : List.of("play", "configuration")) {
            mod.hello.put("phase", "configuration").put("visit", 3);
            agent.during = tool -> {
                if ("wait_for".equals(tool)) {
                    mod.hello.put("phase", phase).put("visit", 4);
                }
            };
            String moved = refusal(act(server, PROCEED));
            assertTrue(moved.startsWith("cancelled: ") && moved.endsWith("Nothing was pressed."),
                    moved);
        }
        assertEquals(List.of(), acts(mod));
    }

    @Test
    void aSlowLogIsNotReadWithoutEnd() throws Exception {
        VitaminMcpServer server = server(true);
        StandInMod mod = mod(StandInMod.FIRST);
        mod.hello.put("phase", "configuration");
        StandInAgent agent = agent();
        start(server, "lobby", agent);
        for (int line = 0; line < 9; line++) {
            agent.logged(JoinLog.LOGIN, "UUID of player Backas is " + StandInAgent.PLAYER_UUID);
        }
        agent.linesPerPage = 1;
        agent.during = tool -> {
            if ("logs_query".equals(tool)) {
                LockSupport.parkNanos(Duration.ofMillis(500).toNanos());
            }
        };
        String slow = refusal(act(server, PROCEED));
        assertTrue(slow.startsWith("not_paired: ") && slow.contains("Could not ask: {lobby="),
                slow);
        assertEquals(List.of(), acts(mod));
    }

    @Test
    void theServerAGameIsJoiningIsNotTheOneItWasOnBefore() throws Exception {
        VitaminMcpServer server = server(true);
        StandInMod mod = mod(StandInMod.FIRST);
        StandInAgent before = agent();
        before.logged(JoinLog.LOGIN, "UUID of player Backas is " + StandInAgent.PLAYER_UUID);
        before.logged("net.minecraft.server.players.PlayerList",
                "Backas[/127.0.0.1:50348] logged in with entity id 7 at (0, 64, 0)");
        start(server, "before", before);
        assertEquals("before", text(act(server, JUMP)).path("session").asText());
        mod.requests.clear();

        mod.hello.put("phase", "configuration");
        String unseen = refusal(act(server, PROCEED));
        assertTrue(unseen.startsWith("not_paired: "), unseen);
        StandInAgent next = agent();
        next.logged(JoinLog.LOGIN, "UUID of player Backas is " + StandInAgent.PLAYER_UUID);
        start(server, "next", next);
        assertEquals("next", text(act(server, PROCEED)).path("session").asText());
        assertTrue(refusal(act(server, PROCEED, null, "before")).startsWith("not_paired: "));
        assertEquals(1, acts(mod).size());
    }

    @Test
    void aNamesakeOnAnotherServerIsNotEnoughWhileTheServerItIsOnCannotBeAsked() throws Exception {
        VitaminMcpServer server = server(true);
        StandInMod mod = mod(StandInMod.FIRST);
        StandInAgent game = agent();
        StandInAgent lobby = agent();
        start(server, "game", game, 25566);
        start(server, "lobby", lobby);
        lobby.broken = Set.of("state_query");

        for (String session : new String[] {null, "game"}) {
            String said = refusal(act(server, JUMP, null, session));
            assertTrue(said.startsWith("not_paired: "), said);
            assertTrue(said.contains("address of session 'lobby', whose agent"), said);
        }
        assertEquals(List.of(), mod.asked("/v1/act"));

        lobby.broken = Set.of();
        lobby.online = false;
        assertEquals("game", text(act(server, JUMP)).path("session").asText());
    }

    @Test
    void aBotWithThePlayersNameDoesNotPairAGameOnAnotherServer() throws Exception {
        VitaminMcpServer server = server(true);
        StandInMod mod = mod(StandInMod.FIRST);
        StandInAgent agent = agent();
        String jump = "{\"action\":\"jump\",\"client\":\"paired\"}";
        String joins = "{\"action\":\"spawn\",\"bot\":\"";

        for (String scenario : List.of(
                joins + "Backas\"}",
                joins + "backas\"}",
                joins + "Backas\"},{\"action\":\"despawn\",\"bot\":\"Backas\"}",
                joins + "Helper\",\"auth\":\"microsoft\"}")) {
            start(server, "game", agent, 25566, runner());
            JsonNode answer = scenario(server, "[" + scenario + "," + jump + "]");

            assertFalse(answer.path("passed").asBoolean(), answer.toString());
            String detail = answer.path("steps").path(answer.path("steps").size() - 1)
                    .path("detail").asText();
            assertTrue(detail.startsWith("not_paired: "), detail);
            for (String client : new String[] {null, StandInMod.FIRST}) {
                String said = refusal(act(server, JUMP, client));
                assertTrue(said.startsWith("not_paired: "), said);
                assertTrue(said.contains("session 'game' has had a bot with the same player"),
                        said);
            }
        }

        start(server, "game", agent, 25566, runner());
        agent.online = false;
        text(call(server, "bot_spawn", MAPPER.createObjectNode().put("name", "Backas")));
        agent.online = true;
        assertTrue(refusal(act(server, JUMP)).contains("has had a bot with the same player"));
        assertEquals(List.of(), mod.asked("/v1/act"));

    }

    @Test
    void aBotWithThePlayersNameKeepsAListedCommandAndARejoinBack() throws Exception {
        VitaminMcpServer server = server(true);
        StandInMod mod = mod(StandInMod.FIRST).knowingProxies();
        StandInAgent agent = agent();
        agent.uptimeMillis = MAPPER.getNodeFactory().numberNode(5);
        start(server, "game", agent, 25565, runner());
        agent.online = false;
        text(call(server, "bot_spawn", MAPPER.createObjectNode().put("name", "Backas")));
        agent.online = true;
        assertEquals("uuid", text(call(server, "client_inspect", MAPPER.createObjectNode()
                .put("what", "state"))).path("pairedBy").asText());

        agent.online = false;
        String sent = refusal(act(server,
                "[{\"action\":\"command\",\"command\":\"server survival\"}]"));
        assertTrue(sent.startsWith("not_paired: session 'game' has had a bot with the same player"),
                sent);
        mod.hello.put("phase", "disconnected");
        String joined = refusal(act(server, "[{\"action\":\"rejoin\"}]"));
        assertTrue(joined.startsWith("not_paired: which session's server the game was on is not "
                + "known"), joined);
        assertEquals(List.of(), mod.asked("/v1/act"));
        assertEquals(List.of(), mod.asked("/v1/rejoin"));
    }

    @Test
    void aGameIsBroughtBackAfterSessionStartIsCalledAgain() throws Exception {
        VitaminMcpServer server = server(true);
        StandInMod mod = mod(StandInMod.FIRST).knowingProxies();
        StandInAgent agent = agent();
        agent.uptimeMillis = MAPPER.getNodeFactory().numberNode(5);
        start(server, "lobby", agent);
        text(act(server, JUMP));
        mod.hello.put("phase", "disconnected");
        start(server, "lobby", agent);
        agent.online = false;
        mod.during = path -> {
            if ("/v1/rejoin".equals(path)) {
                agent.online = true;
                mod.hello.put("phase", "play").put("visit", 5);
            }
        };

        JsonNode answer = text(act(server, "[{\"action\":\"rejoin\"}]"));

        assertTrue(answer.path("joined").asBoolean(), answer.toString());
        assertEquals("lobby", answer.path("session").asText());
        assertEquals("uuid", answer.path("pairedBy").asText());
    }

    @Test
    void aScenarioGetsNeitherAListedCommandNorARejoin() throws Exception {
        VitaminMcpServer server = server(true);
        StandInMod mod = mod(StandInMod.FIRST).knowingProxies();
        StandInAgent agent = agent();
        start(server, "lobby", agent);
        text(act(server, JUMP));
        agent.online = false;
        mod.requests.clear();

        for (String step : List.of(
                "{\"action\":\"command\",\"command\":\"server survival\",\"client\":\"paired\"}",
                "{\"action\":\"rejoin\",\"client\":\"paired\"}")) {
            JsonNode answer = scenario(server, "[" + step + "]");
            assertFalse(answer.path("passed").asBoolean(), answer.toString());
            assertFalse(answer.toString().contains("listed"), answer.toString());
        }
        assertEquals(List.of(), mod.asked("/v1/act"));
        assertEquals(List.of(), mod.asked("/v1/rejoin"));
    }

    @Test
    void anAddressTheCallerWroteDoesNotMakeABotThePerson() throws Exception {
        VitaminMcpServer server = server(true);
        StandInMod mod = mod(StandInMod.FIRST);
        StandInAgent agent = agent();
        start(server, "game", agent, 25566, runner());
        start(server, "claimed", agent, 25565);
        assertEquals("claimed", text(act(server, JUMP)).path("session").asText());
        mod.requests.clear();

        assertTrue(scenario(server, "game", "[{\"action\":\"spawn\",\"bot\":\"Backas\"}]")
                .path("passed").asBoolean());
        for (String session : new String[] {null, "claimed"}) {
            for (String client : new String[] {null, "paired", StandInMod.FIRST}) {
                String said = refusal(act(server, JUMP, client, session));
                assertTrue(said.startsWith("not_paired: "), said);
                assertTrue(said.contains("session 'game' has had a bot with the same player"),
                        said);
                assertFalse(said.contains("not connected to the address"), said);
            }
        }
        JsonNode step = scenario(server, "claimed",
                "[{\"action\":\"jump\",\"client\":\"paired\"}]");
        assertFalse(step.path("passed").asBoolean(), step.toString());
        assertEquals(List.of(), mod.asked("/v1/act"));

        start(server, "game", agent, 25566, runner());
        assertTrue(scenario(server, "game", "[{\"action\":\"spawn\",\"bot\":\"Tester1\"}]")
                .path("passed").asBoolean());
        assertEquals("claimed", text(act(server, JUMP)).path("session").asText());
    }

    @Test
    void anotherGameWithTheSamePlayerDoesNotPairThisOne() throws Exception {
        VitaminMcpServer server = server(true);
        StandInMod here = mod(StandInMod.FIRST);
        StandInMod there = mod(StandInMod.SECOND);
        JsonNode player = there.hello.path("player");
        start(server, "game", agent(), 25566);
        ((ObjectNode) there.hello.path("server")).put("connected", "127.0.0.1:25566");

        String same = refusal(act(server, JUMP, StandInMod.FIRST));
        assertTrue(same.startsWith("not_paired: "), same);
        assertTrue(same.contains("client '" + StandInMod.SECOND + "' has the same player"), same);
        assertEquals(StandInMod.SECOND,
                text(act(server, JUMP, StandInMod.SECOND)).path("client").asText());

        JsonNode at = there.hello.path("server");
        there.hello.set("server", StandInMod.fixture("hello-not-allowed").path("server"));
        there.hello.putNull("player");
        for (String client : new String[] {null, StandInMod.FIRST}) {
            String hidden = refusal(act(server, JUMP, client));
            assertTrue(hidden.startsWith("not_paired: "), hidden);
            assertTrue(hidden.contains("client '" + StandInMod.SECOND + "' does not say who its "
                    + "player is"), hidden);
        }
        assertEquals(List.of(), here.asked("/v1/act"));

        there.hello.set("server", at);
        there.hello.set("player", player);
        ((ObjectNode) player).put("name", "Other").put("uuid", UUID.randomUUID().toString());
        assertEquals("uuid",
                text(act(server, JUMP, StandInMod.FIRST)).path("pairedBy").asText());
    }

    @Test
    void aBotThatNeverConnectedIsForgottenAndOneThatMayHaveIsNot() throws Exception {
        VitaminMcpServer server = server(true);
        mod(StandInMod.FIRST);
        StandInAgent agent = agent();
        String signedOut = "[{\"action\":\"spawn\",\"bot\":\"Backas\",\"auth\":\"microsoft\","
                + "\"account\":\"signed-out\"}]";

        start(server, "game", agent, 25566, runner());
        JsonNode failed = scenario(server, signedOut);
        assertTrue(failed.path("steps").path(0).path("detail").asText()
                .contains("Microsoft login required"), failed.toString());
        assertEquals("game", text(act(server, JUMP)).path("session").asText());

        assertTrue(scenario(server, "[{\"action\":\"spawn\",\"bot\":\"Backas\"},"
                + "{\"action\":\"despawn\",\"bot\":\"Backas\"}]").path("passed").asBoolean());
        assertFalse(scenario(server, signedOut).path("passed").asBoolean());
        assertTrue(refusal(act(server, JUMP)).startsWith("not_paired: "));

        start(server, "game", agent, 25566, runner());
        assertEquals("game", text(act(server, JUMP)).path("session").asText());
        assertFalse(scenario(server, signedOut.replace("signed-out", "kicked")).path("passed")
                .asBoolean());
        String said = refusal(act(server, JUMP));
        assertTrue(said.startsWith("not_paired: "), said);
        assertTrue(said.contains("failed to spawn but may have reached the server"), said);
    }

    @Test
    void aProxyOrTunnelInFrontOfTheServerDoesNotKeepAClientFromBeingControlled()
            throws Exception {
        VitaminMcpServer server = server(true);
        StandInMod mod = mod(StandInMod.FIRST);
        start(server, "game", agent(), 25566, runner());

        assertEquals("game", text(act(server, JUMP)).path("session").asText());
        JsonNode passed = scenario(server, "[{\"action\":\"spawn\",\"bot\":\"Tester1\"},"
                + "{\"action\":\"jump\",\"client\":\"paired\"}]");

        assertTrue(passed.path("passed").asBoolean(), passed.toString());
        assertEquals(2, acts(mod).size());
    }

    @Test
    void whichOfSeveralClientsIsNeverGuessed() throws Exception {
        VitaminMcpServer server = server(true);
        StandInMod first = mod(StandInMod.FIRST);
        StandInMod second = mod(StandInMod.SECOND);
        StandInAgent agent = agent();
        start(server, "lobby", agent);

        assertTrue(refusal(act(server, JUMP)).startsWith("ambiguous_client: "));
        assertTrue(refusal(act(server, JUMP, "6f")).startsWith("ambiguous_client: "));
        agent.online = false;
        assertTrue(refusal(act(server, JUMP)).startsWith("not_paired: None of the running"));
        agent.online = true;
        assertEquals(StandInMod.SECOND,
                text(act(server, JUMP, "6f1a")).path("client").asText());

        assertEquals(List.of(), first.asked("/v1/act"));
        assertEquals(1, second.asked("/v1/act").size());
        first.close();
        second.close();
        assertTrue(refusal(act(server, JUMP)).startsWith("no_client: "));
    }

    @Test
    void aStepThatFailsIsNamedByItsOwnNumberWithWhatWasDoneBefore() throws Exception {
        VitaminMcpServer server = server(true);
        StandInMod mod = mod(StandInMod.FIRST);
        start(server, "lobby", agent());
        String steps = "[{\"action\":\"jump\"},{\"action\":\"hold_item\",\"slot\":1},"
                + "{\"action\":\"command\",\"command\":\"shop\"},{\"action\":\"close_menu\"}]";
        Map<ObjectNode, String> failures = new LinkedHashMap<>();
        failures.put(StandInMod.fixture("error-act-busy"), "busy: Another caller holds the "
                + "controls for up to 58 more seconds. Nothing was pressed.");
        failures.put(StandInMod.failure("bad_request", "There is no key 'key.x'."),
                "bad_request: There is no key 'key.x'. Nothing was pressed.");
        for (String code : List.of("timeout", "internal", "image_too_large", "from_a_later_mod")) {
            failures.put(StandInMod.failure(code, "It hung."), code + ": It hung. How far the steps "
                    + "got cannot be told. Look with client_inspect before doing any of them "
                    + "again.");
        }
        for (String code : List.of(
                "cancelled", "not_rendering", "server_not_allowed", "control_disabled")) {
            failures.put(StandInMod.failure(code, "Stopped."), code + ": Stopped. Whether step 1 "
                    + "of 4 ('jump') was pressed cannot be told; the steps after it were not. "
                    + "client_inspect shows what the game shows now.");
        }
        failures.put(MAPPER.createObjectNode().put("error", "cancelled").put("message", "Old."),
                "cancelled: Old. How far the steps got cannot be told. Look with client_inspect "
                        + "before doing any of them again.");
        failures.put(StandInMod.failure("target_mismatch", "A screen is open."),
                "target_mismatch: step 1 of 4 ('jump') failed: A screen is open. The steps after "
                        + "it were not.");
        failures.put(StandInMod.failure("input_ignored", "No.", "press"), "input_ignored: step 2 "
                + "of 4 ('hold_item') failed: No. Step 1 was done. The steps after it were not.");
        failures.put(StandInMod.failure("control_disabled", "It was turned off.", "press"),
                "control_disabled: step 2 of 4 ('hold_item') failed: It was turned off. Step 1 was "
                        + "done. The steps after it were not.");
        failures.put(StandInMod.failure("input_ignored", "Cut off.", "press", "press", "press",
                "press", "press"), "input_ignored: step 3 of 4 ('command') failed: Cut off. Of this "
                + "step, press key.chat, press key.keyboard.end, press key.keyboard.home was "
                + "already done. Steps 1 to 2 were done. The steps after it were not.");
        failures.put(StandInMod.failure("cancelled", "The person pressed Esc.", "press", "press",
                "press", "press", "press", "text", "press"), "cancelled: step 4 of 4 "
                + "('close_menu') failed: The person pressed Esc. Steps 1 to 3 were done.");
        failures.put(StandInMod.failure("timeout", "Too slow", "press", "press", "press", "press",
                "press", "text", "press", "press", "press"), "timeout: step 4 of 4 "
                + "('close_menu') failed: Too slow. Of this step, press key.keyboard.escape was "
                + "already done. Steps 1 to 3 were done.");

        failures.forEach((failure, said) -> {
            mod.requests.clear();
            mod.actFailure = failure;

            assertEquals(said, refusal(act(server, steps)));

            List<String> asked = mod.asked("/v1/act");
            assertEquals(2, asked.size(), asked.toString());
            assertTrue(asked.get(1).startsWith("DELETE "), asked.toString());
        });
    }

    @Test
    void anActWithoutAnAnswerIsStoppedAndNotTakenForUndone() throws Exception {
        VitaminMcpServer server = server(true);
        StandInMod mod = mod(StandInMod.FIRST);
        start(server, "lobby", agent());
        mod.hangsUpOnAct = true;

        String said = refusal(act(server, JUMP));

        assertTrue(said.startsWith("no_client: "), said);
        assertTrue(said.contains("How far the steps got cannot be told."), said);
        assertTrue(mod.asked("/v1/act").getLast().startsWith("DELETE "));
    }

    @Test
    void whatIsWrongWithTheStepsIsSaidWithoutLookingForAClient() throws Exception {
        VitaminMcpServer server = server(true);
        StandInMod mod = mod(StandInMod.FIRST);
        mod.requests.clear();

        assertEquals("bad_request: step 2 ('hold_item'): 'slot' must be from 0 to 8 but was 9. "
                        + "Nothing was pressed.",
                refusal(act(server, "[{\"action\":\"jump\"},{\"action\":\"hold_item\","
                        + "\"slot\":9}]")));
        assertTrue(refusal(call(server, "client_act", MAPPER.createObjectNode()))
                .startsWith("bad_request: 'steps' must be an array"));
        assertTrue(refusal(act(server, JUMP, null, "nowhere")).startsWith("No session named"));
        assertEquals(List.of(), mod.requests);
    }

    @Test
    void aPointOnTheImageShownBecomesAPixelOfTheOriginal() throws Exception {
        VitaminMcpServer server = server(true);
        StandInMod mod = mod(StandInMod.FIRST);
        start(server, "lobby", agent());
        String whole = picture(server, null);
        String part = picture(server, "{\"x\":320,\"y\":100,\"width\":1600,\"height\":800}");
        String small = picture(server, "{\"x\":320,\"y\":100,\"width\":200,\"height\":100}");
        String original = text(call(server, "bot_run_scenario", MAPPER.createObjectNode()
                .put("scenario", "[{\"action\":\"screenshot\"}]"))).path("steps").path(0)
                .path("detail").asText().split("\n")[0];

        assertMoved(mod, server, whole, 640, 360, 960, 540);
        assertMoved(mod, server, whole, 1279, 719, 1918.5, 1078.5);
        assertMoved(mod, server, part, 100, 40, 445, 150);
        assertMoved(mod, server, small, 100, 40, 420, 140);
        assertMoved(mod, server, original, 1900, 1000, 1900, 1000);

        for (String outside : List.of("1280,0", "0,720", "-1,0")) {
            String[] point = outside.split(",");
            String said = refusal(act(server, click(
                    whole, Double.parseDouble(point[0]), Double.parseDouble(point[1]))));
            assertTrue(said.contains("which is 1280x720 as it was shown"), said);
        }
    }

    @Test
    void onlyAPictureOfOursAndOfThatClientIsRead() throws Exception {
        VitaminMcpServer server = server(true);
        StandInMod first = mod(StandInMod.FIRST);
        start(server, "lobby", agent());
        Path ours = Path.of(picture(server, null));
        Path shots = ours.getParent().getParent();
        Path outside = Files.createDirectories(home.resolve("other").resolve(
                UUID.randomUUID().toString()));
        Path stolen = Files.copy(ours, outside.resolve("000001.png"));
        Path record = Files.copy(json(ours), json(stolen));

        List<String> refused = new ArrayList<>(List.of(stolen.toString(), record.toString(),
                json(ours).toString(), "000001.png", ours.getParent().toString(), shots.toString(),
                shots.resolve("..").resolve("other").resolve(outside.getFileName())
                        .resolve("000001.png").toString(),
                shots.resolve(ours.getParent().getFileName()).resolve("..")
                        .resolve(ours.getParent().getFileName()).resolve("000001.png").toString(),
                ours.resolveSibling("000009.png").toString(), ours + ":stream", "\u0000"));
        Path linked = shots.resolve(UUID.randomUUID().toString());
        if (link(linked, outside)) {
            refused.add(linked.resolve("000001.png").toString());
        }
        Path file = ours.resolveSibling("000008.png");
        if (link(file, stolen) && link(json(file), record)) {
            refused.add(file.toString());
        }
        first.requests.clear();
        for (String picture : refused) {
            String said = refusal(act(server, click(picture, 1, 1)));
            assertTrue(said.startsWith("bad_request: step 1 ('click_at'): "), said);
        }
        assertEquals(List.of(), first.requests);

        for (String broken : List.of("{}", "not json", "[]",
                Files.readString(json(ours)).replaceFirst("\"width\":1920", "\"width\":100"))) {
            Files.writeString(json(ours), broken, StandardCharsets.UTF_8);
            String said = refusal(act(server, click(ours.toString(), 1, 1)));
            assertTrue(said.contains("cannot be read"), said);
        }

        String anothers = picture(server, null);
        first.close();
        StandInMod second = mod(StandInMod.SECOND);
        String said = refusal(act(server, click(anothers, 1, 1)));
        assertTrue(said.contains("shows client '" + StandInMod.FIRST), said);
        assertEquals(List.of(), second.asked("/v1/act"));
    }

    @Test
    void aPictureOfAnotherSizeIsNotOneToClickOn() throws Exception {
        VitaminMcpServer server = server(true);
        StandInMod mod = mod(StandInMod.FIRST);
        start(server, "lobby", agent());

        for (String size : List.of("{\"guiScale\":1}", "{\"width\":1920,\"height\":1080}")) {
            String file = text(call(server, "client_inspect", (ObjectNode) MAPPER.readTree(size)))
                    .path("file").asText();
            String said = refusal(act(server, click(file, 1, 1)));
            assertTrue(said.startsWith("bad_request: step 1 ('click_at'): "), said);
            assertTrue(said.contains("another resolution or GUI Scale"), said);
        }
        assertEquals(List.of(), mod.asked("/v1/act"));
        text(act(server, click(picture(server, null), 1, 1)));
    }

    @Test
    void anAnswerWithManyStepsStaysWithinTheBudget() throws Exception {
        VitaminMcpServer server = server(true);
        StandInMod mod = mod(StandInMod.FIRST);
        start(server, "lobby", agent());
        ArrayNode steps = MAPPER.createArrayNode();
        mod.acted = StandInMod.fixture("act-break");
        ArrayNode results = mod.acted.putArray("results");
        for (int i = 0; i < 200; i++) {
            steps.addObject().put("action", "click_widget").put("label", "b" + i);
            results.addObject().put("type", "widget").put("screen", "한".repeat(500))
                    .putObject("at").put("widget", "글".repeat(500));
        }

        JsonNode content = act(server, steps.toString()).path("content").path(0).path("text");

        assertTrue(content.asText().getBytes(StandardCharsets.UTF_8).length <= 25 * 1024);
        JsonNode answer = MAPPER.readTree(content.asText());
        int kept = answer.path("steps").size();
        assertTrue(kept > 0 && kept < 200);
        assertEquals("'steps' to the last " + kept, answer.path("shortened").path(0).asText());
        assertEquals(200, answer.path("steps").path(kept - 1).path("step").asInt());
    }

    @Test
    void theSharedServerRefusesBothWaysOfControllingUnlessAskedTo() throws Exception {
        StandInMod mod = mod(StandInMod.FIRST);
        VitaminMcpServer off = server(false);
        start(off, "lobby", agent());
        mod.requests.clear();

        String said = refusal(act(off, JUMP));
        assertTrue(said.startsWith("client_act is off"), said);
        assertTrue(said.contains("everyone who can reach its port on this machine could then see "
                + "the client's screen and control the client"), said);
        assertTrue(said.contains("ask them, and do not do it for them"), said);
        JsonNode scenario = text(call(off, "bot_run_scenario", MAPPER.createObjectNode()
                .put("scenario", "[{\"action\":\"jump\",\"client\":\"paired\"}]")));
        assertFalse(scenario.path("passed").asBoolean());
        assertTrue(scenario.path("steps").path(0).path("detail").asText()
                .contains("VITAMINMCP_CLIENT_TOOLS=true"), scenario.toString());
        assertEquals(List.of(), mod.requests);
        String listed = off.handle(
                "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\"}").toString();
        assertFalse(listed.contains("client_act"), listed);
        assertTrue(server(true).handle("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\"}")
                .toString().contains("\"client_act\""));
    }

    @Test
    void aScenarioControlsTheClientWithOneHolderAndGivesItBack() throws Exception {
        VitaminMcpServer server = server(true);
        StandInMod mod = mod(StandInMod.FIRST);
        StandInAgent agent = agent();
        start(server, "lobby", agent);
        String file = picture(server, null);
        mod.requests.clear();

        JsonNode passed = scenario(server, "[{\"action\":\"command\",\"client\":\"paired\","
                + "\"command\":\"shop\"},{\"action\":\"wait_for\",\"condition\":\"inventory_open\"},"
                + "{\"action\":\"click_slot\",\"client\":\"6f0f\",\"slot\":13},"
                + "{\"action\":\"click_at\",\"client\":\"paired\",\"x\":10,\"y\":20,\"picture\":"
                + MAPPER.writeValueAsString(file) + "},"
                + "{\"action\":\"chat\",\"client\":\"paired\",\"message\":\"hi\"}]");

        assertTrue(passed.path("passed").asBoolean(), passed.toString());
        assertEquals("done in 1 ticks, phase=play, pairedBy=uuid, screen=none",
                passed.path("steps").path(2).path("detail").asText());
        assertTrue(agent.asked("wait_for {\"condition\":\"event\",\"eventType\":"
                + "\"AsyncChatEvent\",\"player\":\"Backas\""), agent.calls.toString());
        List<JsonNode> acts = acts(mod);
        assertEquals(4, acts.size());
        assertEquals(1, acts.stream().map(act -> act.path("holder")).distinct().count());
        acts.forEach(act -> assertEquals(60_000, act.path("holdMillis").asInt()));
        assertEquals(List.of("DELETE /v1/act {\"holder\":\"" + acts.get(0).path("holder").asText()
                + "\"}"), releases(mod));
        assertTrue(mod.asked("/v1/act").getLast().startsWith("DELETE "));
    }

    @Test
    void thePairedClientIsCalledPairedEverywhere() throws Exception {
        VitaminMcpServer server = server(true);
        StandInMod mod = mod(StandInMod.FIRST);
        start(server, "lobby", agent());

        JsonNode passed = scenario(server, """
                [{"action":"client_settled","client":"paired"},
                 {"action":"client_pack_loaded","client":"paired"},
                 {"action":"client_screen_open","client":"paired","title":"Shop"},
                 {"action":"screenshot","client":"paired"}]
                """);

        assertTrue(passed.path("passed").asBoolean(), passed.toString());
        assertEquals(3, mod.asked("/v1/wait").size());
        assertEquals(1, mod.asked("/v1/screenshot").size());
        assertEquals(StandInMod.FIRST,
                text(act(server, JUMP, "paired")).path("client").asText());

        mod(StandInMod.SECOND);
        assertTrue(refusal(act(server, JUMP, "paired")).startsWith("ambiguous_client: "));
        assertTrue(scenario(server, "[{\"action\":\"client_screen_open\",\"title\":\"Shop\","
                + "\"client\":\"paired\"}]").path("steps").path(0).path("detail").asText()
                .startsWith("ambiguous_client: "));
        assertEquals(1, acts(mod).size());
    }

    @Test
    void howeverAScenarioEndsTheControlsAreGivenBack() throws Exception {
        VitaminMcpServer server = server(true);
        StandInMod mod = mod(StandInMod.FIRST);
        StandInAgent agent = agent();
        start(server, "lobby", agent);
        String jump = "{\"action\":\"jump\",\"client\":\"paired\"}";
        AtomicInteger infos = new AtomicInteger();

        for (String after : List.of("{\"action\":\"sleep\"}", "{\"bot\":\"Tester1\"}",
                "{\"action\":\"jump\",\"bot\":\"Tester1\"}",
                "{\"action\":\"jump\",\"bot\":\"Tester1\",\"client\":\"paired\"}",
                "{\"action\":\"move_to\",\"client\":\"paired\",\"x\":1,\"y\":2,\"z\":3}")) {
            mod.requests.clear();
            assertFalse(scenario(server, "[" + jump + "," + after + "]").path("passed")
                    .asBoolean(), after);
            assertEquals(1, releases(mod).size(), after);
        }

        mod.requests.clear();
        mod.actFailure = StandInMod.failure("target_mismatch", "It is too far.", "look_block");
        JsonNode failed = scenario(server, "[{\"action\":\"use_block\",\"client\":\"paired\","
                + "\"x\":1,\"y\":2,\"z\":3}]");
        assertEquals("target_mismatch: It is too far. Of this step, look_block was already done.",
                failed.path("steps").path(0).path("detail").asText());
        assertEquals(1, releases(mod).size());

        mod.actFailure = StandInMod.failure("cancelled", "The person pressed Esc.");
        assertEquals("cancelled: The person pressed Esc. Whether it was pressed cannot be told. "
                        + "client_inspect shows what the game shows now.",
                scenario(server, "[" + jump + "]").path("steps").path(0).path("detail").asText());

        mod.requests.clear();
        mod.actFailure = null;
        agent.during = tool -> agent.readOnly = agent.readOnly
                || "server_info".equals(tool) && infos.incrementAndGet() > 5;
        assertFalse(scenario(server, "[" + jump + "," + jump + "]").path("passed").asBoolean());
        assertEquals(1, acts(mod).size());
        assertEquals(1, releases(mod).size());
    }

    private static void assertMoved(StandInMod mod, VitaminMcpServer server, String picture,
            double x, double y, double originalX, double originalY) throws IOException {
        mod.requests.clear();
        text(act(server, click(picture, x, y)));
        JsonNode sent = acts(mod).get(0);
        assertEquals(originalX, sent.path("steps").path(0).path("x").asDouble(), 1e-9);
        assertEquals(originalY, sent.path("steps").path(0).path("y").asDouble(), 1e-9);
        assertEquals(StandInMod.WIDTH, sent.path("width").asInt());
        assertEquals(StandInMod.HEIGHT, sent.path("height").asInt());
    }

    private static List<JsonNode> acts(StandInMod mod) throws IOException {
        List<JsonNode> acts = new ArrayList<>();
        for (String asked : mod.asked("/v1/act")) {
            if (asked.startsWith("POST ")) {
                acts.add(MAPPER.readTree(asked.substring("POST /v1/act ".length())));
            }
        }
        return acts;
    }

    private static List<String> releases(StandInMod mod) {
        return mod.asked("/v1/act").stream().filter(asked -> asked.startsWith("DELETE ")).toList();
    }

    private static String click(String picture, double x, double y) {
        ObjectNode step = MAPPER.createObjectNode().put("action", "click_at")
                .put("x", x).put("y", y).put("picture", picture);
        return "[" + step + "]";
    }

    private static Path json(Path png) {
        return png.resolveSibling(png.getFileName().toString().replaceAll("png$", "json"));
    }

    private static boolean link(Path link, Path target) {
        try {
            Files.createSymbolicLink(link, target);
            return true;
        } catch (IOException | UnsupportedOperationException notAllowedHere) {
            return false;
        }
    }

    private static String picture(VitaminMcpServer server, String region) throws IOException {
        ObjectNode arguments = MAPPER.createObjectNode();
        if (region != null) {
            arguments.set("region", MAPPER.readTree(region));
        }
        return text(call(server, "client_inspect", arguments)).path("file").asText();
    }

    private VitaminMcpServer server(boolean clientTools) {
        VitaminMcpServer server = new VitaminMcpServer(clientTools, () -> configuredRunner);
        open.add(server::close);
        return server;
    }

    private StandInAgent agent() throws IOException {
        StandInAgent agent = new StandInAgent();
        open.add(agent);
        return agent;
    }

    private StandInMod mod(String id) throws IOException {
        StandInMod mod = new StandInMod(id);
        mod.hello.put("control", true);
        open.add(mod);
        return mod;
    }

    private void start(VitaminMcpServer server, String name, StandInAgent agent)
            throws IOException {
        start(server, name, agent, 25565);
    }

    private Path runner() throws IOException {
        Path runner = home.resolve("runner.mjs");
        Files.writeString(runner, """
                import { createInterface } from 'node:readline';
                console.log('ready\\t772\\t0\\t3.2.3');
                for await (const line of createInterface({input: process.stdin})) {
                  const [verb, name, , auth, account] = line.split('\\t');
                  if (verb === 'shutdown') break;
                  if (verb !== 'spawn') console.log('ok\\t' + verb);
                  else if (auth === 'offline') console.log('ok\\tspawn\\t0\\t64\\t0');
                  else if (account === 'signed-out') console.log('err\\tspawn\\t'
                      + "Microsoft login required for account 'signed-out'. Open a page");
                  else if (account === 'kicked') console.log('err\\tspawn\\t'
                      + `Bot ${name} was kicked: Microsoft login required for account 'x'`);
                  else console.log('ok\\tspawn\\t0\\t64\\t0\\tBackas\\t%s');
                }
                process.exit(0);
                """.formatted(StandInAgent.PLAYER_UUID));
        return runner;
    }

    private void start(VitaminMcpServer server, String name, StandInAgent agent, int port)
            throws IOException {
        start(server, name, agent, port, home.resolve("no-runner"));
    }

    private void start(VitaminMcpServer server, String name, StandInAgent agent, int port,
            Path runner) throws IOException {
        configuredRunner = runner;
        text(call(server, "session_start", MAPPER.createObjectNode()
                .put("session", name)
                .put("host", "127.0.0.1")
                .put("port", port)
                .put("mcpPort", agent.port())
                .put("token", "agent-token")));
    }

    private static JsonNode act(VitaminMcpServer server, String steps) {
        return act(server, steps, null);
    }

    private static JsonNode act(VitaminMcpServer server, String steps, String client) {
        return act(server, steps, client, null);
    }

    private static JsonNode act(
            VitaminMcpServer server, String steps, String client, String session) {
        ObjectNode arguments = MAPPER.createObjectNode();
        try {
            arguments.set("steps", MAPPER.readTree(steps));
        } catch (IOException e) {
            throw new IllegalArgumentException(steps, e);
        }
        if (client != null) {
            arguments.put("client", client);
        }
        if (session != null) {
            arguments.put("session", session);
        }
        return call(server, "client_act", arguments);
    }

    private static JsonNode scenario(VitaminMcpServer server, String steps) throws IOException {
        return text(call(server, "bot_run_scenario",
                MAPPER.createObjectNode().put("scenario", steps)));
    }

    private static JsonNode scenario(VitaminMcpServer server, String session, String steps)
            throws IOException {
        return text(call(server, "bot_run_scenario",
                MAPPER.createObjectNode().put("session", session).put("scenario", steps)));
    }

    private static JsonNode call(VitaminMcpServer server, String tool, JsonNode arguments) {
        ObjectNode request = MAPPER.createObjectNode();
        request.put("jsonrpc", "2.0").put("id", 3).put("method", "tools/call");
        request.putObject("params").put("name", tool).set("arguments", arguments);
        return server.handle(request).path("result");
    }

    private static JsonNode text(JsonNode result) throws IOException {
        assertFalse(result.path("isError").asBoolean(), result.toString());
        return MAPPER.readTree(result.path("content").path(0).path("text").asText());
    }

    private static String refusal(JsonNode result) {
        assertTrue(result.path("isError").asBoolean(), result.toString());
        return result.path("content").path(0).path("text").asText();
    }
}
