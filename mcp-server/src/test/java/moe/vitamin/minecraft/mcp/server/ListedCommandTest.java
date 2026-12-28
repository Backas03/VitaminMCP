package moe.vitamin.minecraft.mcp.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import moe.vitamin.minecraft.mcp.contract.client.ClientWire;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ListedCommandTest {

    private static final String SWITCH = "[{'action':'command','command':'/server survival'}]";
    private static final String JUMP = "[{'action':'jump'}]";
    private static final String UNSEEN = "not_paired: a client is controlled only while an agent "
            + "confirms that its player is on that session's server, and no agent of an open "
            + "session has its player 'Backas' online.";
    private static final String NOTHING = " Nothing was pressed.";

    @TempDir
    Path home;

    private StandIns standIns;
    private StandInMod mod;
    private StandInAgent survival;

    @BeforeEach
    void playOnAnotherServerOfTheProxy() throws IOException {
        standIns = new StandIns(home);
        mod = standIns.mod(StandInMod.FIRST).knowingProxies();
        mod.acted = StandInMod.fixture("act-proxy-command");
        survival = standIns.session("survival");
        survival.online = false;
    }

    @AfterEach
    void close() throws Exception {
        if (standIns != null) {
            standIns.close();
        }
    }

    private void arrivesOnceSent() {
        mod.during = path -> {
            if (ClientWire.ACT.equals(path)) {
                mod.hello.put("visit", 4);
                survival.online = true;
            }
        };
    }

    @Test
    void aListedCommandIsSentAndTheAnswerComesOnceTheAgentSeesThePlayer() {
        AtomicInteger hellos = new AtomicInteger();
        mod.during = path -> {
            if (ClientWire.ACT.equals(path)) {
                mod.hello.put("phase", "configuration").put("visit", 4);
                hellos.set(1);
            } else if (ClientWire.HELLO.equals(path) && hellos.get() > 0
                    && hellos.incrementAndGet() == 3) {
                mod.hello.put("phase", "play").put("visit", 5);
                survival.online = true;
            }
        };

        JsonNode answer = standIns.act(SWITCH);

        assertEquals(StandIns.json("""
                {"client":"6f0f3f0e-6f7b-4a3e-9a53-0c1f6a2f9d11","session":"survival",
                 "pairedBy":"uuid","minecraftVersion":"1.21.8","phase":"play","visit":5,
                 "synced":true,"syncSkipped":null,"screen":null,"ticks":1,
                 "steps":[{"step":1,"action":"command"}],"shortcuts":[]}
                """).toString(), answer.toString());
        List<JsonNode> sent = StandIns.acts(mod);
        assertEquals(1, sent.size(), sent.toString());
        ObjectNode expected = StandInMod.fixture("act-proxy-command-request");
        String holder = sent.get(0).path("holder").asText();
        assertEquals(holder, UUID.fromString(holder).toString());
        assertEquals(expected.put("holder", holder), sent.get(0));
        assertEquals("uuid", standIns.state().path("pairedBy").asText());
    }

    @Test
    void whileTheSessionIsConfirmedTheCommandIsTypedAsByAnOlderMod() {
        survival.online = true;
        mod.acted = null;
        JsonNode knowing = standIns.act(SWITCH);
        String refused = refusedWithControlOff();
        mod.hello.putArray("features").add("screenshot").add("state").add("wait").add("act");
        JsonNode old = standIns.act(SWITCH);

        assertEquals(old.toString(), knowing.toString());
        assertEquals(refusedWithControlOff(), refused);
        List<JsonNode> acts = StandIns.acts(mod);
        assertEquals(2, acts.size());
        assertEquals(acts.get(1).path("steps"), acts.get(0).path("steps"));
        assertTrue(acts.get(0).toString().contains("\"text\":\"/server survival\""),
                acts.toString());
        assertFalse(acts.toString().contains("proxy_command"), acts.toString());
    }

    private String refusedWithControlOff() {
        mod.hello.put("control", false);
        String refused = standIns.refusal(SWITCH);
        mod.hello.put("control", true);
        return refused;
    }

    @Test
    void aModThatDoesNotKnowListedCommandsIsRefusedAsBefore() throws IOException {
        mod.hello.putArray("features").add("screenshot").add("state").add("wait").add("act");

        for (String steps : List.of(SWITCH, JUMP)) {
            assertEquals(UNSEEN + NOTHING, standIns.refusal(steps));
        }
        standIns.session("elsewhere", 25599).online = false;
        assertEquals(UNSEEN + NOTHING, standIns.refusal(SWITCH));
        assertEquals(List.of(), StandIns.acts(mod));
    }

    @Test
    void everythingButOneCommandStaysRefusedAndSaysThatAListedOneMayGo() {
        String may = UNSEEN + NOTHING + " A command that the person listed in the mod's config can "
                + "still be sent there, alone in its call.";
        for (String steps : List.of(JUMP, "[{'action':'chat','message':'hi'}]",
                "[{'action':'command','command':'server survival'},{'action':'jump'}]",
                "[{'action':'client_settled'},{'action':'command','command':'server survival'}]")) {
            assertEquals(may, standIns.refusal(steps), steps);
        }
        mod.hello.put("control", false);
        assertFalse(standIns.refusal(JUMP).contains("listed"));
        assertEquals(List.of(), StandIns.acts(mod));
    }

    @Test
    void aCommandThatIsNotListedIsRefusedWithTheListAndWhoMayAddOne() {
        mod.actFailure = StandInMod.fixture("error-act-command-not-listed");

        assertEquals(UNSEEN + " This command is not in proxy-commands. Only the person at the game "
                        + "may add it, in C:\\Users\\player\\.minecraft\\config\\"
                        + "vitaminmcp-client.properties. Listed: server survival. The list is the "
                        + "line proxy-commands= of that file: ask them, and do not change it for "
                        + "them." + NOTHING,
                standIns.refusal("[{'action':'command','command':'op Backas'}]"));
        assertEquals(1, StandIns.acts(mod).size());

        mod.actFailure.put("message", "This command is not in proxy-commands, and a game that "
                + "VitaminMCP started has none. Listed: none.");
        assertEquals(UNSEEN + " This command is not in proxy-commands, and a game that VitaminMCP "
                + "started has none. Listed: none. The list is the line proxy-commands= of "
                + "config/vitaminmcp-client.properties in a game that the person started "
                + "themselves: ask them, and do not change that file for them." + NOTHING,
                standIns.refusal(SWITCH));
    }

    @Test
    void aCommandThatNoListCanHoldIsRefusedWithoutAskingTheMod() {
        assertEquals(UNSEEN + NOTHING, standIns.refusal(
                "[{'action':'command','command':'" + "a".repeat(257) + "'}]"));
        assertEquals(List.of(), StandIns.acts(mod));
    }

    @Test
    void whateverSpeaksAgainstItIsSaidAndNothingIsSent() throws IOException {
        arrivesOnceSent();
        Map<String, Runnable> against = new LinkedHashMap<>();
        against.put("control_disabled: ", () -> mod.hello.put("control", false));
        against.put("read_only: the agent of session 'survival' has to allow", () ->
                survival.readOnly = true);
        against.put("read_only: the agent of session 'survival' did not say", () ->
                survival.broken = Set.of("state_query"));
        against.put("read_only: the agent of session 'survival' has to ", () ->
                survival.broken = Set.of("server_info"));
        against.put("bad_request: the game is still joining the server", () ->
                mod.hello.put("phase", "configuration"));
        against.put("not_paired: a client is controlled only", () ->
                mod.hello.put("phase", "disconnected"));
        against.put("server_not_allowed: ", () -> {
            mod.hello.putNull("player");
            mod.hello.set("server", StandInMod.fixture("hello-not-allowed").path("server"));
        });
        ObjectNode hello = mod.hello.deepCopy();
        against.forEach((why, change) -> {
            change.run();
            for (String client : new String[] {null, "6f0f"}) {
                for (String session : new String[] {null, "survival"}) {
                    String said = standIns.refusal(SWITCH, client, session);
                    assertTrue(said.startsWith(why) && said.endsWith(NOTHING), said);
                }
            }
            mod.hello.setAll(hello);
            survival.readOnly = false;
            survival.broken = Set.of();
        });
        assertEquals(List.of(), StandIns.acts(mod));

        assertEquals("survival", standIns.act(SWITCH).path("session").asText());
    }

    @Test
    void aServerThatIsLeftIsAskedWhetherItAllowsChanges() throws IOException {
        StandInAgent skyblock = standIns.session("skyblock", 25599);
        arrivesOnceSent();
        skyblock.readOnly = true;
        String readOnly = standIns.refusal(SWITCH, null, "survival");
        assertTrue(readOnly.startsWith("read_only: the agent of session 'skyblock' has to allow"),
                readOnly);
        skyblock.broken = Set.of("state_query");
        String silent = standIns.refusal(SWITCH, null, "survival");
        assertTrue(silent.startsWith("read_only: the agent of session 'skyblock' did not say "
                + "whether the player is on its server"), silent);
        assertTrue(silent.contains(". Check that server, call session_start for that session "
                + "again, or close it with session_reset (session 'skyblock', close:true) if it is "
                + "not needed any more."), silent);
        assertTrue(silent.contains("Could not ask: {skyblock="), silent);
        assertEquals(List.of(), StandIns.acts(mod));

        skyblock.broken = Set.of();
        skyblock.online = false;
        assertEquals("survival", standIns.act(SWITCH, null, "survival").path("session").asText());
    }

    @Test
    void whichClientOrSessionIsNeverGuessed() throws IOException {
        StandInAgent creative = standIns.session("creative");
        creative.online = false;
        String sessions = standIns.refusal(SWITCH);
        assertTrue(sessions.startsWith("ambiguous_client: "), sessions);
        StandInMod second = standIns.mod(StandInMod.SECOND).knowingProxies();
        String clients = standIns.refusal(SWITCH, null, "survival");
        assertTrue(clients.startsWith("ambiguous_client: ") && clients.contains(StandInMod.SECOND),
                clients);
        assertEquals(List.of(), StandIns.acts(mod));
        assertEquals(List.of(), StandIns.acts(second));

        arrivesOnceSent();
        JsonNode sent = standIns.act(SWITCH, "6f0f", "survival");
        assertEquals("survival", sent.path("session").asText());
        assertEquals(1, StandIns.acts(mod).size());
        assertEquals(List.of(), StandIns.acts(second));
    }

    @Test
    void aSessionOpenedWithThePortOfTheServerItselfIsToldAboutTheProxys() {
        standIns.start("survival", survival, 25570);

        String said = standIns.refusal(SWITCH);

        assertEquals(UNSEEN + NOTHING + " A command that the person listed can be sent only while "
                + "the game is connected to the address of the session, and it is connected to "
                + "127.0.0.1:25565. If that is the proxy in front of the session's server, call "
                + "session_start for it again with 'port' set to 25565 and the same 'mcpPort'.",
                said);
        assertEquals(UNSEEN + NOTHING, standIns.refusal(JUMP));
        ((ObjectNode) mod.hello.path("server")).put("connected", "192.0.2.7:25565");
        assertEquals(UNSEEN + NOTHING, standIns.refusal(SWITCH));
        assertEquals(List.of(), StandIns.acts(mod));
    }

    @Test
    void aCommandWhoseArrivalIsNeverSeenIsSaidToHaveBeenSent() {
        mod.during = path -> {
            if (ClientWire.ACT.equals(path)) {
                mod.hello.put("visit", 4);
            }
        };

        assertEquals("not_paired: the command was sent, but after 1 seconds it is not confirmed "
                + "that the player is on the server of session 'survival'. The game is in "
                + "phase=play at 127.0.0.1:25565 now. Look at it with client_inspect before you "
                + "send the command again.", standIns.refusal(SWITCH));
        assertEquals(1, StandIns.acts(mod).size());

        mod.during = path -> {
            if (ClientWire.ACT.equals(path)) {
                mod.silent = Set.of(ClientWire.HELLO);
            }
        };
        String silent = standIns.refusal(SWITCH);
        assertTrue(silent.startsWith("not_paired: the command was sent, ")
                && silent.contains("The game does not answer now.")
                && !silent.toLowerCase(Locale.ROOT).contains("nothing was"), silent);
    }

    @Test
    void aPlayerWhoIsStillJoiningHasNotArrived() {
        survival.logged(JoinLog.LOGIN, "UUID of player Backas is " + StandInAgent.PLAYER_UUID);
        mod.during = path -> {
            if (ClientWire.ACT.equals(path)) {
                mod.hello.put("phase", "configuration").put("visit", 4);
            }
        };

        String said = standIns.refusal(SWITCH);

        assertTrue(said.startsWith("not_paired: the command was sent, ")
                && said.contains("phase=configuration"), said);

        AtomicInteger hellos = new AtomicInteger();
        mod.hello.put("phase", "play");
        mod.during = path -> {
            if (ClientWire.ACT.equals(path)) {
                hellos.set(1);
            } else if (ClientWire.HELLO.equals(path) && hellos.get() > 0) {
                mod.hello.put("phase",
                        hellos.getAndIncrement() % 2 == 1 ? "play" : "configuration");
            }
        };
        String between = standIns.refusal(SWITCH);
        assertTrue(between.startsWith("not_paired: the command was sent, "), between);
        assertTrue(hellos.get() > 4, hellos.toString());
    }

    @Test
    void aGameWithAnOlderModIsNotAskedBecauseAnotherOneHasANewerMod() throws IOException {
        StandInMod old = standIns.mod(StandInMod.SECOND);
        ((ObjectNode) mod.hello.path("server")).put("connected", "127.0.0.1:25599");

        String said = standIns.refusal(SWITCH);

        assertTrue(said.startsWith("not_paired: None of the running clients is known to play on "
                + "an open session, so none was touched."), said);
        assertEquals(List.of(), StandIns.acts(mod));
        assertEquals(List.of(), StandIns.acts(old));
    }

    @Test
    void whatTheModRefusesKeepsItsCode() {
        for (String code : List.of("busy", "bad_request")) {
            mod.actFailure = StandInMod.failure(code, "No.");
            assertEquals(code + ": No." + NOTHING, standIns.refusal(SWITCH));
        }
        mod.actFailure = StandInMod.failure("cancelled", "The person pressed Esc.");
        assertEquals("cancelled: The person pressed Esc. Whether step 1 of 1 ('command') was "
                + "pressed cannot be told. client_inspect shows what the game shows now.",
                standIns.refusal(SWITCH));
    }

    @Test
    void aCancelledCallStopsWaitingForTheArrival() {
        Call call = new Call();
        AtomicInteger hellos = new AtomicInteger();
        mod.during = path -> {
            if (ClientWire.HELLO.equals(path) && !StandIns.acts(mod).isEmpty()) {
                hellos.incrementAndGet();
                call.cancel();
            }
        };
        String said = assertThrows(IllegalStateException.class,
                () -> standIns.act(SWITCH, null, null, call)).getMessage();
        assertTrue(said.startsWith("not_paired: the command was sent"), said);
        assertEquals(2, hellos.get());
    }
}
