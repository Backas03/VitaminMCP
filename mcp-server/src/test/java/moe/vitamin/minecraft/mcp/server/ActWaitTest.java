package moe.vitamin.minecraft.mcp.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import moe.vitamin.minecraft.mcp.contract.client.ClientWire;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ActWaitTest {

    private static final String SHOP = "[{'action':'command','command':'shop'},"
            + "{'action':'client_screen_open','title':'Shop','timeoutMillis':9000},"
            + "{'action':'click_slot','slot':13}]";
    private static final String SETTLE_FIRST = "[{'action':'client_settled'},{'action':'jump'}]";

    @TempDir
    Path home;

    private StandIns standIns;
    private StandInMod mod;
    private StandInAgent lobby;

    @BeforeEach
    void play() throws IOException {
        standIns = new StandIns(home);
        mod = standIns.mod(StandInMod.FIRST);
        lobby = standIns.session("lobby");
    }

    @AfterEach
    void close() throws Exception {
        if (standIns != null) {
            standIns.close();
        }
    }

    private void duringTheWait(Runnable change) {
        mod.during = path -> {
            if (ClientWire.WAIT.equals(path)) {
                change.run();
            }
        };
    }

    private List<String> pressedAndWaited() {
        return mod.requests.stream().filter(request -> !request.startsWith("GET "))
                .map(request -> request.substring(0, request.indexOf(" {"))).toList();
    }

    @Test
    void theStepsBeforeAWaitGoOutFirstAndTheControlsAreHeldThroughIt() {
        JsonNode answer = standIns.act(SHOP);

        assertEquals(StandIns.json("""
                {"client":"6f0f3f0e-6f7b-4a3e-9a53-0c1f6a2f9d11","session":"lobby",
                 "pairedBy":"uuid","minecraftVersion":"1.21.8","phase":"play","visit":3,
                 "synced":true,"syncSkipped":null,"screen":null,"ticks":6,
                 "steps":[{"step":1,"action":"command"},
                  {"step":2,"action":"client_screen_open","waitedMillis":412,"screen":"Shop"},
                  {"step":3,"action":"click_slot"}],
                 "shortcuts":[]}
                """).toString(), answer.toString());
        assertEquals(List.of("POST /v1/act", "POST /v1/wait", "POST /v1/act"),
                pressedAndWaited());
        assertEquals(StandIns.json("{'condition':'screen_open','title':'Shop',"
                + "'timeoutMillis':9000}"), StandIns.posted(mod, ClientWire.WAIT).get(0));
        List<JsonNode> acts = StandIns.acts(mod);
        assertEquals(acts.get(0).path("holder"), acts.get(1).path("holder"));
        assertEquals(60_000, acts.get(0).path("holdMillis").asInt());
        assertEquals(5, acts.get(0).path("steps").size());
        assertEquals(0, acts.get(1).path("holdMillis").asInt());
        assertEquals(StandIns.json("[{'type':'slot','slot':13,'key':'key.mouse.left',"
                + "'modifiers':[]}]"), acts.get(1).path("steps"));
    }

    @Test
    void aCallThatStartsWithAWaitTakesTheControlsFirst() {
        JsonNode answer = standIns.act(SETTLE_FIRST);

        assertEquals("client_settled", answer.path("steps").path(0).path("action").asText());
        assertEquals(List.of("POST /v1/act", "POST /v1/wait", "POST /v1/act"),
                pressedAndWaited());
        JsonNode first = StandIns.acts(mod).get(0);
        assertEquals(StandIns.json("[{'type':'wait','ticks':1}]"), first.path("steps"));
        assertEquals(60_000, first.path("holdMillis").asInt());
        assertEquals(50_000, StandIns.posted(mod, ClientWire.WAIT).get(0)
                .path("timeoutMillis").asInt());
    }

    @Test
    void aCallThatEndsWithAWaitGivesTheControlsBack() {
        JsonNode answer = standIns.act("[{'action':'command','command':'pack'},"
                + "{'action':'client_pack_loaded'}]");

        assertEquals("Shop", answer.path("screen").asText());
        assertEquals(List.of("POST /v1/act", "POST /v1/wait", "DELETE /v1/act"),
                pressedAndWaited());
    }

    @Test
    void aWaitThatDoesNotEndWellStopsTheRest() {
        mod.wait.setAll(StandInMod.fixture("wait-pack-failed"));

        String said = standIns.refusal("[{'action':'command','command':'pack'},"
                + "{'action':'client_pack_loaded','timeoutMillis':5000},"
                + "{'action':'command','command':'look'}]");

        assertEquals("step 2 of 3 ('client_pack_loaded') failed: the client did not reach "
                + "'pack_loaded' after 230 ms, phase=play, pairedBy=uuid, screen=none, "
                + "waitingFor=[pack_failed_download]. Step 1 was done. The steps after it were "
                + "not.", said);
        assertEquals(List.of("POST /v1/act", "POST /v1/wait", "DELETE /v1/act"),
                pressedAndWaited());
    }

    @Test
    void aPlayerWhoIsOnAnotherServerAfterAWaitIsNotPressedFor() throws IOException {
        StandInAgent game = standIns.session("game", 25599);
        game.online = false;
        Map<String, Runnable> moves = new LinkedHashMap<>();
        moves.put("to a server without a session", () -> lobby.online = false);
        moves.put("to a server with a session", () -> {
            lobby.online = false;
            game.online = true;
        });
        moves.forEach((where, move) -> {
            mod.requests.clear();
            duringTheWait(() -> {
                mod.hello.put("visit", 4);
                move.run();
            });

            String said = standIns.refusal(SHOP);

            assertTrue(said.startsWith("client_moved: step 2 of 3 ('client_screen_open') failed: "),
                    where + ": " + said);
            assertTrue(said.endsWith(" Step 1 was done. The steps after it were not."), said);
            assertEquals(1, StandIns.acts(mod).size(), where);
            lobby.online = true;
            game.online = false;
        });
    }

    @Test
    void aPlayerWhoMovesAfterTheWaitWasAnsweredIsNotPressedForEither() throws IOException {
        StandInAgent game = standIns.session("game", 25599);
        game.online = false;
        for (boolean seen : new boolean[] {false, true}) {
            mod.requests.clear();
            lobby.online = true;
            game.online = false;
            int[] asked = {0};
            duringTheWait(() -> asked[0] = 1);
            lobby.during = tool -> {
                if ("state_query".equals(tool) && asked[0] > 0 && asked[0]++ == 2) {
                    lobby.online = false;
                    game.online = seen;
                }
            };

            String said = standIns.refusal(SHOP);

            assertEquals("client_moved: step 3 of 3 ('click_slot') failed: a client is controlled "
                    + "only while an agent confirms that its player is on that session's server, "
                    + "and no agent of session 'lobby' has its player 'Backas' online. Steps 1 to "
                    + "2 were done.", said);
            assertEquals(1, StandIns.acts(mod).size());
        }
    }

    @Test
    void everyCheckRunsAgainAfterAWait() {
        ObjectNode hello = mod.hello.deepCopy();
        Map<String, Runnable> changes = new LinkedHashMap<>();
        changes.put("control_disabled: ", () -> mod.hello.put("control", false));
        changes.put("read_only: ", () -> lobby.readOnly = true);
        changes.forEach((code, change) -> {
            mod.requests.clear();
            duringTheWait(change);

            String said = standIns.refusal(SETTLE_FIRST);

            assertTrue(said.startsWith(code + "step 2 of 2 ('jump') failed: "), said);
            assertTrue(said.endsWith(" Step 1 was done."), said);
            assertEquals(1, StandIns.acts(mod).size());
            mod.hello.setAll(hello);
            lobby.readOnly = false;
        });
    }

    @Test
    void anAgentThatCannotBeAskedIsNotTakenForAMove() {
        duringTheWait(() -> lobby.during = new Consumer<>() {
            private int asked;

            @Override
            public void accept(String tool) {
                if ("state_query".equals(tool) && ++asked == 2) {
                    lobby.broken = Set.of("state_query");
                }
            }
        });

        String said = standIns.refusal(SHOP);

        assertTrue(said.startsWith("not_paired: step 3 of 3 ('click_slot') failed: ")
                && said.contains("Could not ask: {lobby="), said);
        assertEquals(1, StandIns.acts(mod).size());
    }

    @Test
    void escDuringAWaitStopsTheRest() {
        duringTheWait(() -> mod.actFailure =
                StandInMod.failure("cancelled", "The person pressed Esc."));

        assertEquals("cancelled: The person pressed Esc. Step 1 was done. Whether step 2 of 2 "
                + "('jump') was pressed cannot be told. client_inspect shows what the game shows "
                + "now.", standIns.refusal(SETTLE_FIRST));

        mod.actFailure = null;
        duringTheWait(() -> mod.actFailure = StandInMod.failure("busy", "Another caller."));
        assertEquals("busy: Another caller. Steps 1 to 2 were done. The steps after that were not.",
                standIns.refusal(SHOP));

        mod.actFailure = null;
        duringTheWait(() -> mod.actFailure =
                StandInMod.failure("target_mismatch", "There is no slot 13."));
        assertEquals("target_mismatch: step 3 of 3 ('click_slot') failed: There is no slot 13. "
                + "Steps 1 to 2 were done.", standIns.refusal(SHOP));
    }

    @Test
    void controlsThatMayHaveLapsedDuringTheChecksPressNothing() {
        duringTheWait(() -> lobby.during = tool ->
                standIns.skippedNanos.set(Duration.ofSeconds(60).toNanos()));

        assertEquals("cancelled: step 2 of 2 ('jump') failed: the checks after the wait took so "
                + "long that the controls were no longer held, and the person may have pressed Esc "
                + "since. Step 1 was done.", standIns.refusal(SETTLE_FIRST));
        assertEquals(1, StandIns.acts(mod).size());
    }

    @Test
    void aCancelledCallEndsItsWaitAndGivesTheControlsBack() {
        Call call = new Call();
        mod.silent = Set.of(ClientWire.WAIT);
        duringTheWait(call::cancel);

        String said = assertThrows(IllegalStateException.class,
                () -> standIns.act(SHOP, null, null, call)).getMessage();

        assertEquals("cancelled: step 2 of 3 ('client_screen_open') failed: The controls were "
                + "given back. Step 1 was done. The steps after it were not.", said);
        assertEquals(List.of("POST /v1/act", "POST /v1/wait", "DELETE /v1/act"),
                pressedAndWaited());
    }

    @Test
    void aCallThatWouldTakeTooLongIsRefusedBeforeAnythingIsAsked() {
        mod.requests.clear();
        lobby.calls.clear();

        String said = standIns.refusal("[{'action':'break_block','x':1,'y':2,'z':3},"
                + "{'action':'client_settled','timeoutMillis':31000},{'action':'jump'}]");

        assertTrue(said.startsWith("bad_request: the waits may take 31000 ms and the other steps "
                + "30050 ms, 61050 ms in all. ") && said.endsWith(" Nothing was pressed."), said);
        assertEquals(List.of(), mod.requests);
        assertEquals(List.of(), lobby.calls);
    }

    @Test
    void aGameThatIsStillLoadingIsAnsweredWithTheWaitToUse() {
        mod.actFailure = StandInMod.failure("input_ignored", "The game is loading resources and "
                + "takes no input until that is done. Wait for settled, then try again.");

        assertEquals("input_ignored: step 1 of 1 ('jump') failed: The game is loading resources "
                + "and takes no input until that is done. Wait for settled, then try again. Put "
                + "client_settled before this step, or client_pack_loaded when a pack was sent.",
                standIns.refusal("[{'action':'jump'}]"));
    }
}
