package moe.vitamin.minecraft.mcp.smoke;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class PairingRunTest {

    @TempDir
    Path out;

    private final Map<String, FakeTransport> transports =
            Map.of("a", new FakeTransport(), "b", new FakeTransport(), "pack", new FakeTransport());
    private final Map<String, String> where = new HashMap<>();
    private final Map<String, FakeClient> clients = new HashMap<>();
    private final List<FakeMcp> opened = new ArrayList<>();
    private final List<String> stalling = new ArrayList<>();
    private final List<FakeClient> stalled = new ArrayList<>();
    private boolean follows = true;
    private boolean pairsKickedByAddress = true;
    private boolean guesses;
    private String wrongFirst = "";
    private int unsettled;
    private int switches;
    private boolean mislabels;
    private boolean forgetsLastPair;
    private boolean proxyStops = true;
    private boolean neverAnswersAfterArriving;
    private boolean switchKeepsTheVisit;
    private boolean respawnCountsAsAVisit;
    private boolean travelCountsAsAVisit;
    private boolean disconnectCountsAsAVisit;
    private boolean picturesRunAheadOfHello;
    private Duration patient = Duration.ofSeconds(5);
    private Duration joining = Duration.ofSeconds(5);
    private boolean promptOpens = true;
    private String behindProxyPrompt = "last_pair";
    private boolean claimsTheFirstServerAfterATransfer;
    private String unaskedAfterATransfer = "pack";
    private String unaskedPairedBy = "address";

    @AfterEach
    void stop() {
        clients.values().forEach(FakeClient::close);
        stalled.forEach(FakeClient::close);
    }

    private final CountDownLatch sent = new CountDownLatch(1);
    private volatile boolean walking;
    private volatile boolean keepsWalkingAfterTheSwitch;
    private volatile String endsWith = "cancelled";
    private double walked;

    private ModConfigFile config() {
        return new ModConfigFile(out.resolve("config").resolve(ModConfigFile.NAME));
    }

    private boolean control() {
        try {
            return Files.readString(config().file()).contains("control=true");
        } catch (IOException e) {
            return false;
        }
    }

    private ClientControl.Response act(String method, String body) {
        walking = true;
        try {
            sent.await(5, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        walking = keepsWalkingAfterTheSwitch;
        return new ClientControl.Response(409, "{\"error\":\"" + endsWith + "\",\"message\":\"moved\"}");
    }

    private void console(String command) {
        if (command.startsWith("send " + PairingRun.BEHIND_PROXY + " ")) {
            where.put(PairingRun.BEHIND_PROXY, command.substring(command.lastIndexOf(' ') + 1));
            clients.get(PairingRun.BEHIND_PROXY).visit++;
            sent.countDown();
        }
    }

    private synchronized String stands(FakeTransport transport) {
        if (!transport.position.equals("unknown")) {
            return transport.position;
        }
        walked += walking ? 1.5 : 0;
        return "has the following entity data: [0.5d, 150.0d, " + walked + "d]";
    }

    private RunningClient start(Launch launch) {
        try {
            FakeClient client = new FakeClient(number -> Screens.titleScreen());
            if (stalling.remove(launch.username())) {
                stalled.add(client);
                client.inWorld = false;
                transports.get("a").joins.read(ServerLines.stalls(launch.username()));
                return client.running();
            }
            if (launch.username().equals(PairingRun.BEHIND_PROXY)) {
                client.control = this::control;
                client.onAct = this::act;
            }
            clients.put(launch.username(), client);
            where.put(launch.username(), "a");
            if (launch.username().equals(PairingRun.DIRECT)) {
                client.typed = "localhost";
            } else if (launch.username().equals(PairingRun.PROMPTED)) {
                client.onInput = () -> {
                    if (promptOpens && client.inputs.getLast().contains("/server pack")) {
                        where.put(PairingRun.PROMPTED, "pack");
                        client.phase = "configuration";
                    }
                };
            } else if (!launch.username().equals(PairingRun.TRANSFERRED)) {
                client.onInput = () -> {
                    for (String server : List.of("a", "b")) {
                        if (follows && client.inputs.getLast().contains("/server " + server)) {
                            where.put(PairingRun.BEHIND_PROXY, server);
                            switches++;
                            client.visit += switchKeepsTheVisit ? 0 : 1;
                        }
                    }
                };
            }
            client.screenshotVisitAhead = picturesRunAheadOfHello ? 1 : 0;
            return client.running();
        } catch (IOException e) {
            throw new AssertionError(e);
        }
    }

    private FakeMcp.Seen seen(String session) {
        if (neverAnswersAfterArriving && switches > 1
                && where.get(PairingRun.BEHIND_PROXY).equals(session)) {
            return null;
        }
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
        FakeClient waiting = clients.get(PairingRun.PROMPTED);
        if (waiting != null && waiting.quits == 0 && waiting.phase.equals("configuration")) {
            return "a".equals(session) && behindProxyPrompt != null
                    ? new FakeMcp.Seen(waiting.instanceId, behindProxyPrompt, "configuration", Screens.titleScreen())
                    : null;
        }
        FakeClient moved = clients.get(PairingRun.TRANSFERRED);
        if (moved != null && moved.quits == 0 && moved.phase.equals("configuration")) {
            if ("a".equals(session) && claimsTheFirstServerAfterATransfer) {
                return new FakeMcp.Seen(moved.instanceId, "last_pair", "configuration", Screens.titleScreen());
            }
            if (session == null) {
                return unaskedAfterATransfer == null
                        ? null
                        : new FakeMcp.Seen(moved.instanceId, unaskedPairedBy, "configuration", Screens.titleScreen());
            }
            return session.equals("pack")
                    ? new FakeMcp.Seen(moved.instanceId, "address", "configuration", Screens.titleScreen())
                    : null;
        }
        for (Map.Entry<String, FakeClient> entry : clients.entrySet()) {
            FakeClient client = entry.getValue();
            boolean moving = entry.getKey().equals(PairingRun.BEHIND_PROXY);
            boolean here = client.quits == 0 && session.equals(where.get(entry.getKey()));
            if (mislabels && switches > 1 && moving && !here && client.phase.equals("play")) {
                return new FakeMcp.Seen(client.instanceId, "uuid", "play",
                        Screens.normal(transports.get(where.get(entry.getKey())).shown));
            }
            String set = transports.get(session).shown;
            if (here && client.phase.equals("play")) {
                return new FakeMcp.Seen(client.instanceId, "uuid", "play", Screens.normal(set));
            }
            if (here && client.phase.equals("disconnected")) {
                boolean remembered = moving ? !forgetsLastPair : !pairsKickedByAddress;
                return new FakeMcp.Seen(client.instanceId, remembered ? "last_pair" : "address",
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
            mcp.unasked = () -> unaskedAfterATransfer;
            if (neverAnswersAfterArriving) {
                mcp.refusal = "client_moved: the client changed";
            }
            opened.add(mcp);
            return mcp;
        }, out, Path.of("pack.zip"), new SmokeRun.Timeouts(
                Duration.ofSeconds(5), joining, patient), launched -> config(), this::console,
                new Scene.Patience(Duration.ofSeconds(2), Duration.ofSeconds(1), Duration.ofSeconds(1)), "1.21.8");
        for (FakeTransport transport : transports.values()) {
            transport.whereabouts = () -> stands(transport);
            transport.onCommand = command -> {
                if (command.startsWith("transfer localhost ") && promptOpens) {
                    where.put(PairingRun.TRANSFERRED, "pack");
                    clients.get(PairingRun.TRANSFERRED).phase = "configuration";
                }
                if (command.equals("kick " + PairingRun.DIRECT)) {
                    clients.get(PairingRun.DIRECT).phase = "disconnected";
                }
                if (command.equals("kill " + PairingRun.BEHIND_PROXY) && respawnCountsAsAVisit) {
                    clients.get(PairingRun.BEHIND_PROXY).visit++;
                }
                if (command.contains("the_nether run tp ") && travelCountsAsAVisit) {
                    clients.get(PairingRun.BEHIND_PROXY).visit++;
                }
            };
        }
        run.run(new PairingRun.Backend("a", transports.get("a"), 25565, 25595, "a"),
                new PairingRun.Backend("b", transports.get("b"), 25566, 25596, "b"),
                new PairingRun.Backend("pack", transports.get("pack"), 25567, 25597, "a"), 25577, () -> {
                    if (proxyStops) {
                        clients.get(PairingRun.BEHIND_PROXY).phase = "disconnected";
                        clients.get(PairingRun.BEHIND_PROXY).visit += disconnectCountsAsAVisit ? 1 : 0;
                    }
                });
        return run.checks();
    }

    @Test
    void passesWhenEverySessionSeesItsOwnClient() {
        Checks checks = pairing();
        assertEquals(List.of(), checks.failed(), checks.results().toString());
        assertEquals(14, checks.results().size(), checks.results().toString());
        assertEquals(4, opened.size());
        assertEquals(8, switches);
        assertTrue(control());
        List<?> moves = (List<?>) checks.notes().get("switchAnswers");
        assertEquals(4, moves.size());
        for (Object move : moves) {
            Map<String, Object> answers = Json.object(move);
            assertTrue((int) answers.get("callsDuringTheMove") > 0, answers.toString());
            assertTrue(answers.get("answersInOrder").toString().contains("no_client"), answers.toString());
        }
    }

    @ParameterizedTest
    @CsvSource({PairingRun.BEHIND_PROXY + ",pairing", PairingRun.DIRECT + ",pairing",
            PairingRun.PROMPTED + ",packScreenBehindTheProxyIsTheLastPair",
            PairingRun.TRANSFERRED + ",packScreenOfAnotherAddressIsNotTheFirstServer"})
    void startsAGameOnceMoreWhenTheServerStallsItsJoin(String player, String check) {
        stalling.add(player);
        Checks checks = pairing();
        assertEquals(List.of(), checks.failed(), checks.results().toString());
        assertEquals(14, checks.results().size(), checks.results().toString());
        assertEquals(List.of(1), stalled.stream().map(client -> client.quits).toList());
        assertEquals(Map.of("check", check, "reason", ServerLines.stalls(player)), checks.notes().get(Stall.NOTE));
    }

    @Test
    void failsWhenTheServerStallsTheJoinsOfTwoGames() {
        stalling.addAll(List.of(PairingRun.BEHIND_PROXY, PairingRun.TRANSFERRED));
        Checks checks = pairing();
        assertEquals(List.of("packScreenOfAnotherAddressIsNotTheFirstServer"), checks.failed(),
                checks.results().toString());
    }

    @Test
    void failsWhenThePairDoesNotFollowAServerSwitch() {
        follows = false;
        patient = Duration.ofMillis(1500);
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
    void failsWhenAPictureOfTheNewServerComesWithTheOldSession() {
        mislabels = true;
        Checks checks = pairing();
        assertTrue(String.valueOf(checks.results().get("pictureStaysWithItsSessionDuringASwitch"))
                .contains("came with the picture of"), checks.results().toString());
        assertTrue(checks.notes().get("switchAnswers").toString().contains("with the picture of"),
                checks.notes().toString());
        assertEquals(1, checks.exitCode());
    }

    @Test
    void failsWhenNoRightAnswerComesAfterTheSwitch() {
        neverAnswersAfterArriving = true;
        patient = Duration.ofMillis(1500);
        Checks checks = pairing();
        assertTrue(String.valueOf(checks.results().get("pictureStaysWithItsSessionDuringASwitch"))
                .contains("client_moved"), checks.results().toString());
        assertEquals(1, checks.exitCode());
    }

    @Test
    void failsWhenTheLastPairIsNotUsedAfterTheProxyIsGone() {
        forgetsLastPair = true;
        Checks checks = pairing();
        assertEquals(List.of("lostProxyKeepsTheLastPair"), checks.failed(), checks.results().toString());
    }

    @Test
    void failsWhenStoppingTheProxyDoesNotDisconnect() {
        proxyStops = false;
        patient = Duration.ofMillis(1500);
        Checks checks = pairing();
        assertEquals(List.of("lostProxyKeepsTheLastPair", "disconnectScreenKeepsTheVisit"), checks.failed(),
                checks.results().toString());
    }

    @Test
    void failsWhenAServerSwitchDoesNotRaiseTheVisit() {
        switchKeepsTheVisit = true;
        Checks checks = pairing();
        assertEquals(List.of("visitGrowsByOneWithEveryServerSwitch"), checks.failed(), checks.results().toString());
    }

    private static final String AWAY = "entity @a[name=" + PairingRun.BEHIND_PROXY
            + ",x=0,y=198,z=0,distance=20..]";

    @Test
    void putsTheSpawnAwayFromTheWallBeforeKillingThePlayer() {
        pairing();
        List<String> log = transports.get("b").log;
        int spawn = log.indexOf("spawnpoint " + PairingRun.BEHIND_PROXY + " 32 -60 32");
        assertTrue(spawn >= 0 && spawn < log.indexOf("kill " + PairingRun.BEHIND_PROXY), log.toString());
    }

    @Test
    void waitsOnlyAMinuteForTheRespawn() {
        joining = Duration.ofMinutes(5);
        pairing();
        assertEquals(Duration.ofSeconds(60), transports.get("b").waited.get(AWAY),
                transports.get("b").waited.toString());
    }

    @Test
    void saysWhereThePlayerIsWhenTheRespawnNeverLeavesTheWall() {
        transports.get("b").reaches = condition -> !condition.equals(AWAY);
        transports.get("b").position = "[-5.5d, 204.0d, 4.5d]";
        Checks checks = pairing();
        String result = String.valueOf(checks.results().get("visitStaysThroughRespawnAndDimensions"));
        assertTrue(result.contains("never reached") && result.contains("[-5.5d, 204.0d, 4.5d]"), result);
    }

    @Test
    void failsWhenARespawnRaisesTheVisit() {
        respawnCountsAsAVisit = true;
        Checks checks = pairing();
        assertEquals(List.of("visitStaysThroughRespawnAndDimensions"), checks.failed(),
                checks.results().toString());
        assertTrue(String.valueOf(checks.results().get("visitStaysThroughRespawnAndDimensions"))
                .startsWith("after a respawn"), checks.results().toString());
    }

    @Test
    void failsWhenChangingDimensionRaisesTheVisit() {
        travelCountsAsAVisit = true;
        Checks checks = pairing();
        assertEquals(List.of("visitStaysThroughRespawnAndDimensions"), checks.failed(),
                checks.results().toString());
        assertTrue(String.valueOf(checks.results().get("visitStaysThroughRespawnAndDimensions"))
                .startsWith("after going to minecraft:the_nether"), checks.results().toString());
    }

    @Test
    void failsWhenTheDisconnectScreenRaisesTheVisit() {
        disconnectCountsAsAVisit = true;
        Checks checks = pairing();
        assertEquals(List.of("disconnectScreenKeepsTheVisit"), checks.failed(), checks.results().toString());
    }

    @Test
    void failsWhenThePictureCarriesAnotherVisitThanHello() {
        picturesRunAheadOfHello = true;
        Checks checks = pairing();
        assertEquals(List.of("visitGrowsByOneWithEveryServerSwitch", "visitStaysThroughRespawnAndDimensions",
                "disconnectScreenKeepsTheVisit"), checks.failed(), checks.results().toString());
    }

    @Test
    void failsWhenThePackPromptNeverOpens() {
        promptOpens = false;
        patient = Duration.ofMillis(1500);
        Checks checks = pairing();
        assertEquals(List.of("packScreenBehindTheProxyIsTheLastPair",
                "packScreenOfAnotherAddressIsNotTheFirstServer"), checks.failed(), checks.results().toString());
        assertTrue(String.valueOf(checks.results().get("packScreenOfAnotherAddressIsNotTheFirstServer"))
                .contains("phase play"), checks.results().toString());
    }

    @Test
    void failsWhenThePackScreenBehindTheProxyIsNotMarkedAsTheLastPair() {
        behindProxyPrompt = "address";
        patient = Duration.ofMillis(1500);
        Checks checks = pairing();
        assertEquals(List.of("packScreenBehindTheProxyIsTheLastPair"), checks.failed(), checks.results().toString());
    }

    @Test
    void failsWhenThePackScreenOfAnotherAddressIsReportedAsTheFirstServer() {
        claimsTheFirstServerAfterATransfer = true;
        Checks checks = pairing();
        assertEquals(List.of("packScreenOfAnotherAddressIsNotTheFirstServer"), checks.failed(),
                checks.results().toString());
    }

    @Test
    void failsWhenAskingWithoutASessionAnswersAsTheFirstServer() {
        unaskedAfterATransfer = "a";
        Checks checks = pairing();
        assertEquals(List.of("packScreenOfAnotherAddressIsNotTheFirstServer"), checks.failed(),
                checks.results().toString());
    }

    @Test
    void failsWhenAskingWithoutASessionIsRefusedAfterATransfer() {
        unaskedAfterATransfer = null;
        Checks checks = pairing();
        assertEquals(List.of("packScreenOfAnotherAddressIsNotTheFirstServer"), checks.failed(),
                checks.results().toString());
    }

    @Test
    void failsWhenTheFirstQuestionAfterATransferIsNotPairedByAddress() {
        unaskedPairedBy = "last_pair";
        Checks checks = pairing();
        assertEquals(List.of("packScreenOfAnotherAddressIsNotTheFirstServer"), checks.failed(),
                checks.results().toString());
    }

    @Test
    void failsWhenTheMoveDoesNotCancelTheAction() {
        endsWith = "timeout";
        Checks checks = pairing();
        assertEquals(List.of("serverSwitchStopsTheAction"), checks.failed(), checks.results().toString());
    }

    @Test
    void failsWhenTheKeyStaysDownOnTheNewServer() {
        keepsWalkingAfterTheSwitch = true;
        Checks checks = pairing();
        assertEquals(List.of("serverSwitchStopsTheAction"), checks.failed(), checks.results().toString());
    }

    @Test
    void asksAgainWhileTheFrameIsUnsettledAndRecordsHowOften() {
        unsettled = 2;
        Checks checks = pairing();
        assertEquals(List.of(), checks.failed(), checks.results().toString());
        assertEquals(2, checks.notes().get("unsettledRetries"));
    }
}
