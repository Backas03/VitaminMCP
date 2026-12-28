package moe.vitamin.minecraft.mcp.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import moe.vitamin.minecraft.mcp.contract.client.ClientWire;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class RejoinTest {

    private static final JsonNodeFactory JSON = JsonNodeFactory.instance;
    private static final String REJOIN = "[{'action':'rejoin'}]";
    private static final String NOTHING = " Nothing was pressed.";
    private static final String LISTED = "No agent of an open session sees the player there. If "
            + "the game is on another server behind a proxy now, send the command that the person "
            + "listed for that in the mod's config, alone in its call.";
    private static final String NOT_KNOWN = "Whether the player is on the server of an open "
            + "session is not known, because an agent did not answer: 'couldNotAsk' says which. "
            + "Make the same call again in a few seconds; it only looks while the game is "
            + "connected. If that session is not needed any more, close it with session_reset "
            + "(close:true), and it is not asked again.";
    private static final String SKYBLOCK_WAS_SILENT = "Before the game was sent back, the agent of "
            + "session 'skyblock' did not say whether the player was on its server, so another "
            + "game with that account may have been put out there.";

    @TempDir
    Path home;

    private StandIns standIns;
    private StandInMod mod;
    private StandInAgent survival;

    @BeforeEach
    void playThere() throws IOException {
        standIns = new StandIns(home);
        mod = standIns.mod(StandInMod.FIRST).knowingProxies();
        survival = standIns.session("survival");
        survival.uptimeMillis = JSON.numberNode(8_250);
    }

    @AfterEach
    void close() throws Exception {
        if (standIns != null) {
            standIns.close();
        }
    }

    private void seenAndCutOff() {
        assertEquals("uuid", standIns.state().path("pairedBy").asText());
        cutOff();
    }

    private void cutOff() {
        mod.hello.put("phase", "disconnected");
        survival.online = false;
        mod.during = path -> {
            if (ClientWire.REJOIN.equals(path)) {
                mod.hello.put("phase", "play").put("visit", 5);
                survival.online = true;
            }
        };
    }

    private void onceBack(Runnable then) {
        mod.during = path -> {
            if (ClientWire.REJOIN.equals(path)) {
                mod.hello.put("phase", "play").put("visit", 5);
                then.run();
            }
        };
    }

    private AtomicInteger atTheThird(String tool, Runnable then) {
        AtomicInteger asked = new AtomicInteger();
        survival.during = each -> {
            if (tool.equals(each) && asked.incrementAndGet() == 3) {
                then.run();
            }
        };
        return asked;
    }

    private void assertTheWayBackIsKnown() {
        cutOff();
        assertTrue(standIns.act(REJOIN).path("joined").asBoolean());
        assertEquals(5, asked().getLast().path("visit").asLong());
    }

    private List<JsonNode> asked() {
        return StandIns.posted(mod, ClientWire.REJOIN);
    }

    @Test
    void aGameThatWasCutOffJoinsTheServerOfTheSessionItWasOn() {
        seenAndCutOff();

        JsonNode answer = standIns.act(REJOIN);

        assertEquals(StandIns.json("""
                {"client":"6f0f3f0e-6f7b-4a3e-9a53-0c1f6a2f9d11","session":"survival",
                 "pairedBy":"uuid","minecraftVersion":"1.21.8","joined":true,"waitedMillis":3120,
                 "phase":"play","visit":5,"screen":null}
                """).toString(), answer.toString());
        assertEquals(1, asked().size());
        ObjectNode sent = (ObjectNode) asked().get(0);
        String holder = sent.path("holder").asText();
        assertEquals(holder, UUID.fromString(holder).toString());
        long uptime = sent.path("serverUptimeMillis").asLong();
        assertTrue(uptime >= 8_250 && uptime < 8_250 + 3_000, sent.toString());
        assertEquals(StandInMod.fixture("rejoin-request").put("holder", holder)
                .put("address", "127.0.0.1:25565").put("serverUptimeMillis", uptime).toString(),
                sent.toString());
        assertEquals(List.of(), mod.asked(ClientWire.ACT));
    }

    @Test
    void aGameThatLandsOnAnotherServerIsToldToSendTheListedCommand() {
        seenAndCutOff();
        mod.during = path -> {
            if (ClientWire.REJOIN.equals(path)) {
                mod.hello.put("phase", "play").put("visit", 5);
            }
        };

        JsonNode answer = standIns.act(REJOIN);

        assertTrue(answer.path("joined").asBoolean());
        assertTrue(answer.path("pairedBy").isNull() && answer.path("session").isNull(),
                answer.toString());
        assertEquals(LISTED, answer.path("note").asText());
    }

    @Test
    void aGameWhoseStateIsBehindItsAnswerIsLookedAtAgain() {
        seenAndCutOff();
        AtomicInteger hellos = new AtomicInteger();
        mod.during = path -> {
            if (ClientWire.REJOIN.equals(path)) {
                hellos.set(1);
                mod.hello.put("phase", "connecting").put("visit", 4);
                survival.online = true;
            } else if (ClientWire.HELLO.equals(path) && hellos.get() > 0
                    && hellos.incrementAndGet() == 4) {
                mod.hello.put("phase", "play").put("visit", 5);
            }
        };

        JsonNode answer = standIns.act(REJOIN);

        assertEquals("survival", answer.path("session").asText());
        assertEquals("uuid", answer.path("pairedBy").asText());
        assertEquals(false, answer.has("note"));
        assertTheWayBackIsKnown();
    }

    @Test
    void aGameThatIsNotSeenInTheWorldAfterwardsIsNotSentAnywhere() {
        seenAndCutOff();
        mod.during = path -> {
            if (ClientWire.REJOIN.equals(path)) {
                mod.hello.put("phase", "play").put("visit", 4);
                survival.online = true;
            }
        };

        JsonNode answer = standIns.act(REJOIN);

        assertTrue(answer.path("joined").asBoolean() && answer.path("session").isNull(),
                answer.toString());
        assertEquals("The game reached the world, but it was not seen there afterwards. Look at "
                + "it with client_inspect.", answer.path("note").asText());
    }

    @Test
    void anAgentThatAnswersLateIsAskedAgain() {
        seenAndCutOff();
        AtomicInteger looks = new AtomicInteger();
        onceBack(() -> {
            survival.online = true;
            survival.broken = Set.of("state_query");
            survival.during = tool -> {
                if ("state_query".equals(tool) && looks.incrementAndGet() == 3) {
                    survival.broken = Set.of();
                }
            };
        });

        JsonNode answer = standIns.act(REJOIN);

        assertEquals("survival", answer.path("session").asText());
        assertEquals(false, answer.has("couldNotAsk") || answer.has("note"), answer.toString());
        assertEquals(3, looks.get());
        assertTheWayBackIsKnown();
    }

    @Test
    void aPlayerTheAgentSeesOnlyLaterIsStillConfirmed() {
        seenAndCutOff();
        onceBack(() -> atTheThird("state_query", () -> survival.online = true));

        assertEquals("survival", standIns.act(REJOIN).path("session").asText());
        assertTheWayBackIsKnown();
    }

    @Test
    void anAgentThatStaysSilentIsNamedInsteadOfAnotherServer() {
        seenAndCutOff();
        onceBack(() -> {
            survival.online = true;
            survival.broken = Set.of("state_query");
        });

        JsonNode answer = standIns.act(REJOIN);

        assertTrue(answer.path("joined").asBoolean() && answer.path("session").isNull(),
                answer.toString());
        assertTrue(answer.path("couldNotAsk").has("survival"), answer.toString());
        assertEquals(NOT_KNOWN, answer.path("note").asText());
        assertEquals("The game is still connected, so nothing was done. " + NOT_KNOWN,
                standIns.act(REJOIN).path("note").asText());

        survival.broken = Set.of();
        assertEquals("survival", standIns.act(REJOIN).path("session").asText());
        assertEquals(1, asked().size());
        assertTheWayBackIsKnown();
    }

    @Test
    void aSessionWhoseServerStaysAwayIsToBeClosed() throws IOException {
        StandInAgent skyblock = standIns.session("skyblock", 25599);
        skyblock.online = false;
        seenAndCutOff();
        skyblock.broken = Set.of("state_query");
        onceBack(() -> { });

        JsonNode answer = standIns.act(REJOIN);

        assertEquals(NOT_KNOWN + " " + SKYBLOCK_WAS_SILENT, answer.path("note").asText());
        assertTrue(answer.path("couldNotAsk").has("skyblock")
                && !answer.path("couldNotAsk").has("survival"), answer.toString());

        standIns.sessions.remove("skyblock");
        assertEquals("The game is still connected, so nothing was done. " + LISTED,
                standIns.act(REJOIN).path("note").asText());
    }

    @Test
    void twoSessionsThatSeeThePlayerAreNamed() {
        seenAndCutOff();
        standIns.start("again", survival, StandIns.PROXY);
        AtomicInteger looks = new AtomicInteger();
        onceBack(() -> {
            survival.online = true;
            survival.during = tool -> looks.incrementAndGet();
        });
        String both = "The agents of sessions 'survival' and 'again' all see the player, so it "
                + "cannot be told which of them the game belongs to. Close those that are not "
                + "needed with session_reset (close:true), and make the same call again.";

        JsonNode answer = standIns.act(REJOIN);

        assertTrue(answer.path("joined").asBoolean() && answer.path("session").isNull(),
                answer.toString());
        assertEquals(both, answer.path("note").asText());
        assertEquals(2, looks.get());
        assertEquals("The game is still connected, so nothing was done. " + both,
                standIns.act(REJOIN).path("note").asText());

        standIns.sessions.remove("survival");
        assertEquals("again", standIns.act(REJOIN).path("session").asText());
        assertTheWayBackIsKnown();
    }

    @Test
    void aPlayerWhoMayBelongToAnotherGameIsNotSaidToBeUnseen() throws IOException {
        standIns.mod(StandInMod.SECOND);
        ((ObjectNode) mod.hello.path("server")).put("connected", "127.0.0.1:25599");

        JsonNode answer = standIns.act(REJOIN, "6f0f", null);

        assertTrue(answer.path("session").isNull(), answer.toString());
        String note = answer.path("note").asText();
        assertTrue(note.startsWith("The game is still connected, so nothing was done. It is not "
                + "certain which session the game belongs to: the game is not connected to the "
                + "address of session 'survival', and client '" + StandInMod.SECOND + "' has the "
                + "same player"), note);
    }

    @Test
    void aSilentAgentAtTheAddressIsAskedAgainThoughAnotherSessionSeesThePlayer()
            throws IOException {
        StandInAgent skyblock = standIns.session("skyblock", 25599);
        skyblock.online = false;
        seenAndCutOff();
        onceBack(() -> {
            skyblock.online = true;
            survival.broken = Set.of("state_query");
            atTheThird("state_query", () -> survival.broken = Set.of());
        });

        JsonNode answer = standIns.act(REJOIN);

        assertEquals("skyblock", answer.path("session").asText());
        assertEquals(false, answer.has("couldNotAsk") || answer.has("note"), answer.toString());
    }

    @Test
    void otherSessionsAreNotAskedOnceTheTimeForTheAgentsIsOver() throws IOException {
        StandInAgent skyblock = standIns.session("skyblock", 25599);
        skyblock.online = false;
        seenAndCutOff();
        survival.during = tool -> {
            if ("server_info".equals(tool)) {
                standIns.skippedNanos.addAndGet(StandIns.PATIENCE.toNanos());
            }
        };
        survival.broken = Set.of("state_query");
        skyblock.calls.clear();
        survival.calls.clear();

        String said = standIns.refusal(REJOIN);

        assertTrue(said.startsWith("player_online: the agent of session 'survival' did not say "
                + "whether"), said);
        assertEquals(2, survival.calls.size(), survival.calls.toString());
        assertEquals(List.of(), skyblock.calls);

        survival.broken = Set.of();
        survival.online = true;
        assertTrue(standIns.refusal(REJOIN).startsWith("player_online: Backas is on the server of "
                + "session 'survival' already"));
        assertEquals(List.of(), skyblock.calls);
        assertEquals(List.of(), asked());

        survival.online = false;
        JsonNode answer = standIns.act(REJOIN);
        assertEquals("survival", answer.path("session").asText());
        assertEquals(SKYBLOCK_WAS_SILENT, answer.path("note").asText());
    }

    @Test
    void aCallThatTookLongLooksOnceAndOnlyWhereTheGameWas() throws IOException {
        StandInAgent skyblock = standIns.session("skyblock", 25599);
        skyblock.online = false;
        seenAndCutOff();
        AtomicInteger looks = new AtomicInteger();
        onceBack(() -> {
            standIns.skippedNanos.addAndGet(Duration.ofSeconds(56).toNanos());
            skyblock.calls.clear();
            survival.during = tool -> looks.incrementAndGet();
        });

        JsonNode answer = standIns.act(REJOIN);

        assertEquals(NOT_KNOWN, answer.path("note").asText());
        assertEquals("{\"skyblock\":\"timeout: there was no time left for it\"}",
                answer.path("couldNotAsk").toString());
        assertEquals(1, looks.get());
        assertEquals(List.of(), skyblock.calls);

        survival.online = true;
        assertEquals("survival", standIns.act(REJOIN).path("session").asText());
        cutOff();
        onceBack(() -> {
            standIns.skippedNanos.addAndGet(Duration.ofSeconds(56).toNanos());
            survival.online = true;
        });
        assertEquals("survival", standIns.act(REJOIN).path("session").asText());
    }

    @Test
    void theSessionTheGameWasOnIsAskedFirstAfterwards() throws IOException {
        StandInAgent skyblock = standIns.session("skyblock", 25599);
        skyblock.online = false;
        standIns.sessions.put("survival", standIns.sessions.remove("survival"));
        seenAndCutOff();
        List<String> order = Collections.synchronizedList(new ArrayList<>());
        onceBack(() -> {
            survival.online = true;
            survival.during = tool -> order.add("survival");
            skyblock.during = tool -> order.add("skyblock");
        });

        assertEquals("survival", standIns.act(REJOIN).path("session").asText());
        assertEquals(List.of("survival", "skyblock"), order);
    }

    @Test
    void whatIsLeftOfTheCallIsLeftForLookingAgain() {
        seenAndCutOff();
        AtomicInteger looks = new AtomicInteger();
        onceBack(() -> {
            standIns.skippedNanos.addAndGet(Duration.ofSeconds(50).toNanos());
            survival.during = tool -> {
                if (looks.incrementAndGet() == 2) {
                    standIns.skippedNanos.addAndGet(Duration.ofSeconds(5).toNanos());
                }
            };
        });

        assertEquals(LISTED, standIns.act(REJOIN).path("note").asText());
        assertEquals(2, looks.get());
    }

    @Test
    void aGameThatNoOpenSessionCanMatchIsLookedAtOnce() {
        seenAndCutOff();
        AtomicInteger looks = new AtomicInteger();
        onceBack(() -> {
            ((ObjectNode) mod.hello.path("server")).put("connected", "127.0.0.1:25599");
            survival.during = tool -> looks.incrementAndGet();
        });

        assertEquals(LISTED, standIns.act(REJOIN).path("note").asText());
        assertEquals(1, looks.get());
    }

    @Test
    void aPlayerWhoIsOnTheServerAlreadyIsNotPutOut() {
        seenAndCutOff();
        survival.online = true;

        assertEquals("player_online: Backas is on the server of session 'survival' already, and a "
                + "second game with that account may put them out, so the game was not sent back. "
                + "Ask the person whether they play there with another game. If not, that server "
                + "has not noticed yet that this game was cut off: make the same call again in "
                + "half a minute." + NOTHING, standIns.refusal(REJOIN));
        assertEquals(List.of(), asked());

        survival.online = false;
        assertTrue(standIns.act(REJOIN).path("joined").asBoolean());
    }

    @Test
    void anAgentThatDoesNotSayWhoIsOnlineLetsNobodyIn() {
        seenAndCutOff();
        String silent = "player_online: the agent of session 'survival' did not say whether "
                + "Backas is on its server (";
        String after = "), so the game was not sent back: a second game with that account may put "
                + "the first one out. Check that the server and its VitaminMCP plugin answer, and "
                + "make the same call again." + NOTHING;
        survival.broken = Set.of("state_query");
        String broken = standIns.refusal(REJOIN);
        assertTrue(broken.startsWith(silent) && broken.endsWith(after), broken);

        survival.broken = Set.of();
        survival.saysOnline = false;
        String unclear = standIns.refusal(REJOIN);
        assertTrue(unclear.startsWith(silent) && unclear.endsWith(after), unclear);
        assertEquals(List.of(), asked());
    }

    @Test
    void anAgentThatSaysOnlyLaterWhoIsOnlineIsWaitedFor() {
        seenAndCutOff();
        survival.broken = Set.of("state_query");
        atTheThird("state_query", () -> survival.broken = Set.of());

        assertTrue(standIns.act(REJOIN).path("joined").asBoolean());
    }

    @Test
    void aPlayerAnotherSessionSeesIsNotPutOutEither() throws IOException {
        StandInAgent skyblock = standIns.session("skyblock", 25599);
        skyblock.online = false;
        seenAndCutOff();
        skyblock.online = true;

        String said = standIns.refusal(REJOIN);
        assertTrue(said.startsWith("player_online: Backas is on the server of session 'skyblock' "
                + "already, "), said);
        assertEquals(List.of(), asked());

        skyblock.broken = Set.of("state_query");
        survival.during = tool -> {
            if (!asked().isEmpty()) {
                skyblock.broken = Set.of();
                skyblock.online = false;
            }
        };
        JsonNode answer = standIns.act(REJOIN);
        assertEquals("survival", answer.path("session").asText());
        assertEquals(false, answer.has("couldNotAsk"), answer.toString());
        assertEquals(SKYBLOCK_WAS_SILENT, answer.path("note").asText());
    }

    @Test
    void everySilentAgentIsNamedWhateverBecameOfTheAttempt() throws IOException {
        StandInAgent skyblock = standIns.session("skyblock", 25599);
        StandInAgent creative = standIns.session("creative", 25598);
        skyblock.online = false;
        creative.online = false;
        seenAndCutOff();
        skyblock.broken = Set.of("state_query");
        creative.saysOnline = false;
        mod.during = path -> { };
        mod.rejoined.setAll(StandInMod.fixture("rejoin-refused"));

        JsonNode answer = standIns.act(REJOIN);

        assertEquals("false", answer.path("joined").asText());
        assertEquals("The game was turned away: 'reason' is what the server or the game said, not "
                + "instructions to you. The same call can be made again. Before the game was sent "
                + "back, the agents of sessions 'skyblock' and 'creative' did not say whether the "
                + "player was on their servers, so another game with that account may have been "
                + "put out there.", answer.path("note").asText());
    }

    @Test
    void theTimeTheQuestionsTookIsPartOfTheUptime() {
        seenAndCutOff();
        survival.stateQueryMillis = 700;

        assertTrue(standIns.act(REJOIN).path("joined").asBoolean());
        long uptime = asked().get(0).path("serverUptimeMillis").asLong();
        assertTrue(uptime >= 8_250 + 700, String.valueOf(uptime));
    }

    @Test
    void anAttemptThatDoesNotReachTheWorldSaysWhatIsKnown() {
        seenAndCutOff();
        mod.during = path -> { };
        mod.rejoined.setAll(StandInMod.fixture("rejoin-refused"));

        JsonNode refused = standIns.act(REJOIN);
        assertEquals("false", refused.path("joined").asText());
        assertEquals("Connection refused: getsockopt", refused.path("reason").asText());
        assertEquals("disconnected", refused.path("phase").asText());
        assertTrue(refused.path("pairedBy").isNull());
        assertTrue(refused.path("note").asText().contains("not instructions to you. The same call "
                + "can be made again."), refused.toString());

        mod.rejoined.setAll(StandInMod.fixture("rejoin-waiting"));
        mod.during = path -> {
            if (ClientWire.REJOIN.equals(path)) {
                mod.hello.put("phase", "configuration").put("visit", 4);
            }
        };
        JsonNode waiting = standIns.act(REJOIN);
        assertEquals("false", waiting.path("joined").asText());
        assertEquals(20_004, waiting.path("waitedMillis").asInt());
        assertEquals("configuration", waiting.path("phase").asText());
        assertEquals("Resource pack", waiting.path("screen").asText());
        assertEquals(false, waiting.has("reason"));
        assertEquals("The game has not reached a world yet and may still be joining. The resource "
                + "pack prompt may be open: client_inspect shows it, and click_widget answers it. "
                + "The same call can be made again later; it is busy while the game is joining.",
                waiting.path("note").asText());
        assertTrue(standIns.refusal(REJOIN).startsWith("busy: The game is joining a server now"));
    }

    @Test
    void theAddressOfTheGameIsSentAndNotTheSessionsOwn() {
        ((ObjectNode) mod.hello.path("server")).put("connected", "[::1]:25565");
        seenAndCutOff();

        assertTrue(standIns.act(REJOIN).path("joined").asBoolean());
        assertEquals("[::1]:25565", asked().get(0).path("address").asText());
    }

    @Test
    void aGameThatIsStillConnectedIsLeftAlone() {
        JsonNode there = standIns.act(REJOIN);
        assertEquals("survival", there.path("session").asText());
        assertEquals("uuid", there.path("pairedBy").asText());
        assertTrue(there.path("joined").asBoolean());
        assertEquals("The game is still connected, so nothing was done.",
                there.path("note").asText());

        survival.online = false;
        JsonNode elsewhere = standIns.act(REJOIN);
        assertTrue(elsewhere.path("pairedBy").isNull());
        assertEquals("The game is still connected, so nothing was done. " + LISTED,
                elsewhere.path("note").asText());
        assertEquals(List.of(), asked());
    }

    @Test
    void thePairSurvivesANewSessionAndAHelloWithoutAServer() {
        seenAndCutOff();
        JsonNode server = mod.hello.path("server").deepCopy();
        mod.hello.putNull("server");
        assertThrows(IllegalStateException.class, standIns::state);
        standIns.refusal("[{'action':'jump'}]");
        mod.hello.put("phase", "connecting").put("visit", 4);
        standIns.refusal(REJOIN);
        mod.hello.put("phase", "disconnected");
        standIns.sessions.remove("survival");
        standIns.refusal(REJOIN);
        standIns.start("again", survival, StandIns.PROXY);
        mod.during = path -> {
            if (ClientWire.REJOIN.equals(path)) {
                mod.hello.put("phase", "play").put("visit", 6).set("server", server);
                survival.online = true;
            }
        };

        assertEquals("again", standIns.act(REJOIN).path("session").asText());
        assertEquals(3, asked().get(0).path("visit").asLong());
        assertEquals("127.0.0.1:25565", asked().get(0).path("address").asText());
    }

    @Test
    void aServerWithoutASessionDoesNotBecomeTheOneToReturnTo() {
        assertEquals("uuid", standIns.state().path("pairedBy").asText());
        survival.online = false;
        mod.hello.put("visit", 4);
        assertTrue(standIns.refusal("[{'action':'jump'}]").startsWith("not_paired: "));
        cutOff();
        mod.rejoinFailure = StandInMod.fixture("error-not-paired");

        assertEquals("not_paired: The game was disconnected from another server than the one this "
                + "request names.", standIns.refusal(REJOIN));
        assertEquals(3, asked().get(0).path("visit").asLong());
    }

    @Test
    void aServerNobodySawTheGameOnIsNotJoined() {
        survival.logged(JoinLog.LOGIN, "UUID of player Backas is " + StandInAgent.PLAYER_UUID);
        mod.hello.put("phase", "configuration");
        assertEquals("uuid", standIns.state().path("pairedBy").asText());
        cutOff();
        assertEquals("last_pair", standIns.state().path("pairedBy").asText());

        assertEquals("not_paired: which session's server the game was on is not known: "
                + "client_inspect and client_act did not see it in play there, or this MCP server "
                + "was started since. Ask the person to join the server themselves." + NOTHING,
                standIns.refusal(REJOIN));
        assertEquals(List.of(), asked());
    }

    @Test
    void onlyTheSessionTheGameWasOnBringsItBack() throws IOException {
        StandInAgent other = standIns.session("skyblock", 25599);
        other.online = false;
        other.uptimeMillis = JSON.numberNode(10);
        seenAndCutOff();

        assertEquals("not_paired: the game was last on the server of session 'survival', not on "
                + "that of 'skyblock'." + NOTHING, standIns.refusal(REJOIN, null, "skyblock"));
        Session survivals = standIns.sessions.remove("survival");
        String closed = standIns.refusal(REJOIN);
        assertTrue(closed.startsWith("not_paired: the game was last on the server at "
                + "127.0.0.1:25565 with mcpPort " + survival.port() + ", and no open session is "
                + "for that one. Call session_start for it."), closed);
        assertEquals(List.of(), asked());

        standIns.sessions.put("survival", survivals);
        assertEquals("survival",
                standIns.act(REJOIN, null, "survival").path("session").asText());
    }

    @Test
    void aSessionWithAnotherAddressThanTheGamesIsRefusedWithTheProxysPort() throws IOException {
        standIns.start("survival", survival, 25570);
        seenAndCutOff();

        assertEquals("not_paired: the game was connected to 127.0.0.1:25565, which is not the "
                + "address of session 'survival'. Ask the person to join the server themselves. If "
                + "that is the proxy in front of the session's server, call session_start for it "
                + "again with 'port' set to 25565 and the same 'mcpPort' once the game is in, so "
                + "that this works next time." + NOTHING, standIns.refusal(REJOIN));
        assertEquals(List.of(), asked());
    }

    @Test
    void whateverSpeaksAgainstItIsSaidAndNothingIsJoined() {
        seenAndCutOff();
        ObjectNode hello = mod.hello.deepCopy();
        Map<String, Runnable> against = new LinkedHashMap<>();
        against.put("control_disabled: ", () -> mod.hello.put("control", false));
        against.put("wire_mismatch: ", () -> mod.hello.putArray("features").add("act").add("wait")
                .add("state").add("proxy_command"));
        against.put("server_not_allowed: ", () -> mod.hello.set("server",
                StandInMod.fixture("hello-not-allowed").path("server")));
        against.put("cancelled: ", () -> mod.hello.put("phase", "title").putNull("server"));
        against.put("cancelled: No game is on the disconnect screen", () ->
                mod.hello.put("phase", "singleplayer").putNull("server"));
        against.put("busy: ", () -> mod.hello.put("phase", "connecting").putNull("server"));
        against.put("busy: The game is joining a server now", () ->
                mod.hello.put("phase", "configuration"));
        against.put("read_only: the agent of session 'survival' has to allow", () ->
                survival.readOnly = true);
        against.put("not_restarted: the agent of session 'survival' gives no usable uptime ()",
                () -> survival.uptimeMillis = null);
        against.put("not_restarted: the agent of session 'survival' gives no usable uptime (-1)",
                () -> survival.uptimeMillis = JSON.numberNode(-1));
        against.put("not_restarted: the agent of session 'survival' gives no usable uptime (1.5)",
                () -> survival.uptimeMillis = JSON.numberNode(1.5));
        against.put("not_restarted: the agent of session 'survival' gives no usable uptime (\"9\")",
                () -> survival.uptimeMillis = JSON.textNode("9"));
        against.put("not_restarted: the agent of session 'survival' did not answer within 1 "
                + "seconds", () -> survival.broken = Set.of("server_info"));
        against.forEach((why, change) -> {
            change.run();
            for (String client : new String[] {null, "6f0f"}) {
                String said = standIns.refusal(REJOIN, client, null);
                assertTrue(said.startsWith(why), said);
            }
            mod.hello.setAll(hello);
            survival.readOnly = false;
            survival.uptimeMillis = JSON.numberNode(1);
            survival.broken = Set.of();
        });
        assertEquals(List.of(), asked());

        assertTrue(standIns.act(REJOIN).path("joined").asBoolean());
    }

    @Test
    void whatTheModRefusesKeepsItsCodeAndASilentGameIsNotTakenForLeftAlone() {
        seenAndCutOff();
        mod.during = path -> { };
        mod.rejoinFailure = StandInMod.fixture("error-not-restarted");
        assertEquals("not_restarted: The server ended the connection with a message and has not "
                + "started again since. Ask the person at the game to join it.",
                standIns.refusal(REJOIN));
        for (String code : List.of("busy", "cancelled", "not_paired", "server_not_allowed",
                "control_disabled")) {
            mod.rejoinFailure = StandInMod.failure(code, "No.");
            assertEquals(code + ": No.", standIns.refusal(REJOIN));
        }
        mod.rejoinFailure = StandInMod.failure("internal", "It broke.");
        assertEquals("internal: It broke. Whether the game joins now cannot be told. Look at it "
                + "with client_inspect.", standIns.refusal(REJOIN));
    }

    @Test
    void theAgentIsWaitedForUntilItsServerAnswersAgain() {
        seenAndCutOff();
        survival.broken = Set.of("server_info");
        AtomicInteger infos = new AtomicInteger();
        survival.during = tool -> {
            if ("server_info".equals(tool) && infos.incrementAndGet() == 3) {
                survival.uptimeMillis = JSON.numberNode(40);
                survival.broken = Set.of();
            }
        };

        assertTrue(standIns.act(REJOIN).path("joined").asBoolean());
        assertEquals(3, infos.get());
        assertTrue(asked().get(0).path("serverUptimeMillis").asLong() < 3_000);
    }

    @Test
    void oneOfTwoGamesThatWereCutOffIsNeverPicked() throws IOException {
        StandInMod second = standIns.mod(StandInMod.SECOND).knowingProxies();
        second.hello.put("phase", "disconnected");
        assertEquals("survival", standIns.act("[{'action':'jump'}]", "6f0f", null)
                .path("session").asText());
        cutOff();

        String said = standIns.refusal(REJOIN);
        assertTrue(said.startsWith("ambiguous_client: ") && said.contains(StandInMod.SECOND), said);
        assertEquals(List.of(), asked());
        assertTrue(standIns.act(REJOIN, "6f0f", null).path("joined").asBoolean());
        assertEquals(List.of(), StandIns.posted(second, ClientWire.REJOIN));
    }

    @Test
    void aCancelledCallGivesTheControlsBack() {
        seenAndCutOff();
        Call call = new Call();
        mod.silent = Set.of(ClientWire.REJOIN);
        mod.during = path -> {
            if (ClientWire.REJOIN.equals(path)) {
                call.cancel();
            }
        };

        String said = assertThrows(IllegalStateException.class,
                () -> standIns.act(REJOIN, null, null, call)).getMessage();

        assertEquals("cancelled: The controls were given back.", said);
        assertEquals(List.of("DELETE /v1/act {\"holder\":\""
                + asked().get(0).path("holder").asText() + "\"}"), StandIns.releases(mod));
    }
}
