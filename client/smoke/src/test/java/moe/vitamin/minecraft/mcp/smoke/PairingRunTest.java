package moe.vitamin.minecraft.mcp.smoke;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PairingRunTest {

    @TempDir
    Path out;

    private final Map<String, FakeTransport> transports =
            Map.of("a", new FakeTransport(), "b", new FakeTransport());
    private final Map<String, String> where = new HashMap<>();
    private final Map<String, FakeClient> clients = new HashMap<>();
    private final List<FakeMcp> opened = new ArrayList<>();
    private boolean follows = true;
    private boolean pairsKickedByAddress = true;
    private boolean guesses;
    private String wrongFirst = "";
    private int unsettled;

    @AfterEach
    void stop() {
        clients.values().forEach(FakeClient::close);
    }

    private RunningClient start(Launch launch) {
        try {
            FakeClient client = new FakeClient(number -> Screens.titleScreen());
            clients.put(launch.username(), client);
            where.put(launch.username(), "a");
            if (launch.username().equals(PairingRun.DIRECT)) {
                client.typed = "localhost";
            } else {
                client.onInput = () -> {
                    if (follows && client.inputs.getLast().contains("/server b")) {
                        where.put(PairingRun.BEHIND_PROXY, "b");
                    }
                };
            }
            return client.running();
        } catch (IOException e) {
            throw new AssertionError(e);
        }
    }

    private FakeMcp.Seen seen(String session) {
        String wrong = wrongFirst;
        wrongFirst = "";
        FakeMcp.Seen right = rightly(session);
        return switch (wrong) {
            case "client" -> new FakeMcp.Seen("someone-else", right.pairedBy(), right.phase(), right.picture());
            case "pairedBy" -> new FakeMcp.Seen(right.instanceId(), "address", right.phase(), right.picture());
            case "picture" -> new FakeMcp.Seen(
                    right.instanceId(), right.pairedBy(), right.phase(), Screens.normal("b"));
            case "refusal" -> null;
            default -> right;
        };
    }

    private FakeMcp.Seen rightly(String session) {
        for (Map.Entry<String, FakeClient> entry : clients.entrySet()) {
            FakeClient client = entry.getValue();
            boolean here = session.equals(where.get(entry.getKey()));
            String set = transports.get(session).shown;
            if (here && client.phase.equals("play")) {
                return new FakeMcp.Seen(client.instanceId, "uuid", "play", Screens.normal(set));
            }
            if (here && client.phase.equals("disconnected")) {
                return new FakeMcp.Seen(client.instanceId, pairsKickedByAddress ? "address" : "last_pair",
                        "disconnected", Screens.titleScreen());
            }
        }
        if (guesses && !clients.isEmpty()) {
            return new FakeMcp.Seen(clients.values().iterator().next().instanceId, "uuid", "play",
                    Screens.normal("a"));
        }
        return null;
    }

    private Checks pairing() {
        PairingRun run = new PairingRun(Screens.spec(), this::start, () -> {
            FakeMcp mcp = new FakeMcp(out.resolve("home/shots"), this::seen);
            mcp.settled = () -> unsettled-- <= 0;
            opened.add(mcp);
            return mcp;
        }, out, Path.of("pack.zip"), new SmokeRun.Timeouts(
                Duration.ofSeconds(5), Duration.ofSeconds(2), Duration.ofMillis(500)));
        transports.get("a").onCommand = command -> {
            if (command.equals("kick " + PairingRun.DIRECT)) {
                clients.get(PairingRun.DIRECT).phase = "disconnected";
            }
        };
        run.run(new PairingRun.Backend("a", transports.get("a"), 25565, 25595, "a"),
                new PairingRun.Backend("b", transports.get("b"), 25566, 25596, "b"), 25577);
        return run.checks();
    }

    @Test
    void passesWhenEverySessionSeesItsOwnClient() {
        Checks checks = pairing();
        assertEquals(List.of(), checks.failed(), checks.results().toString());
        assertEquals(6, checks.results().size(), checks.results().toString());
        assertEquals(2, opened.size());
    }

    @Test
    void failsWhenThePairDoesNotFollowAServerSwitch() {
        follows = false;
        Checks checks = pairing();
        assertTrue(checks.failed().contains("pairFollowsAServerSwitch"), checks.results().toString());
        assertEquals(1, checks.exitCode());
    }

    @Test
    void failsWhenAKickedClientIsNotPairedByAddress() {
        pairsKickedByAddress = false;
        Checks checks = pairing();
        assertEquals(List.of("kickedBeforeAttachingIsPairedByAddress"), checks.failed(),
                checks.results().toString());
    }

    @Test
    void failsWhenASessionWithoutAClientIsGivenOne() {
        guesses = true;
        Checks checks = pairing();
        assertTrue(checks.failed().contains("serverWithoutTheClientRefuses"), checks.results().toString());
    }

    @Test
    void failsWhenTheFirstAnswerIsTheWrongClientThoughTheNextWouldBeRight() {
        wrongFirst = "client";
        Checks checks = pairing();
        assertEquals(List.of("behindProxyPairsByUuid"), checks.failed(), checks.results().toString());
    }

    @Test
    void failsWhenTheFirstAnswerIsTheWrongWayOfPairingThoughTheNextWouldBeRight() {
        wrongFirst = "pairedBy";
        Checks checks = pairing();
        assertEquals(List.of("behindProxyPairsByUuid"), checks.failed(), checks.results().toString());
    }

    @Test
    void failsWhenTheFirstAnswerIsThePictureOfTheOtherServerThoughTheNextWouldBeRight() {
        wrongFirst = "picture";
        Checks checks = pairing();
        assertEquals(List.of("behindProxyPairsByUuid"), checks.failed(), checks.results().toString());
    }

    @Test
    void failsWhenTheFirstAnswerIsARefusalThoughTheNextWouldBeRight() {
        wrongFirst = "refusal";
        Checks checks = pairing();
        assertEquals(List.of("behindProxyPairsByUuid"), checks.failed(), checks.results().toString());
    }

    @Test
    void asksAgainWhileTheFrameIsUnsettledAndRecordsHowOften() {
        unsettled = 2;
        Checks checks = pairing();
        assertEquals(List.of(), checks.failed(), checks.results().toString());
        assertEquals(2, checks.notes().get("unsettledRetries"));
    }
}
