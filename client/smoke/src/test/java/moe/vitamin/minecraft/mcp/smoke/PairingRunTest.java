package moe.vitamin.minecraft.mcp.smoke;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;

class PairingRunTest {

    @TempDir
    Path out;

    private final Map<String, FakeTransport> transports =
            Map.of("a", new FakeTransport(), "b", new FakeTransport(), "pack", new FakeTransport());
    private final Map<String, String> where = new HashMap<>();
    private final Map<String, FakeClient> clients = new HashMap<>();
    private final List<FakeMcp> opened = new ArrayList<>();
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
    private String unaskedPairedBy = "uuid";
    private final List<Launch> launches = new ArrayList<>();
    private final Map<String, String> pairedAtThePrompt = new HashMap<>();
    private final Map<String, String> pairedInTheWorld = new HashMap<>();
    private String wrongAt = "";
    private Wrong wrongClick;
    private Map<String, Object> wrongAnswer = Map.of();

    private enum Wrong {
        DOES_WHAT_IT_SHOULD_REFUSE,
        CLOSES_THE_PROMPT_THOUGH_IT_REFUSES,
        REFUSES_THE_RIGHT_CLICK,
        LEAVES_THE_PLAYER_BEHIND,
        TAKES_THE_PLAYER_ELSEWHERE
    }

    @AfterEach
    void stop() {
        clients.values().forEach(FakeClient::close);
    }

    private final CountDownLatch sent = new CountDownLatch(1);
    private volatile boolean walking;
    private volatile boolean keepsWalkingAfterTheSwitch;
    private volatile String endsWith = "cancelled";
    private double walked;

    private ModConfigFile config(String run) {
        return new ModConfigFile(out.resolve(run).resolve("config").resolve(ModConfigFile.NAME));
    }

    private boolean control(String run) {
        try {
            return Files.readString(config(run).file()).contains("control=true");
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
            launches.add(launch);
            FakeClient client = new FakeClient(number -> Screens.titleScreen());
            if (launch.username().equals(PairingRun.BEHIND_PROXY)) {
                client.onAct = this::act;
            }
            clients.put(launch.username(), client);
            where.put(launch.username(), "a");
            client.control = () -> control(launch.run());
            if (launch.username().equals(PairingRun.DIRECT)) {
                client.typed = "localhost";
            } else if (launch.username().equals(PairingRun.PACKED)) {
                where.put(PairingRun.PACKED, "pack");
                client.phase = promptOpens ? "configuration" : "play";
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

    private boolean joining(String player) {
        FakeClient client = clients.get(player);
        return client != null && client.quits == 0 && client.phase.equals("configuration");
    }

    private Mcp.Reply click(Set<String> open, Map<String, Object> arguments) {
        Launch launch = launches.getLast();
        FakeClient client = clients.get(launch.username());
        Object session = arguments.get("session");
        Object action = Json.object(Json.array(arguments.get("steps")).getFirst()).get("action");
        Wrong now = wrongAt.equals(launch.username()) ? wrongClick : null;
        String refusal = action.equals("jump") ? "bad_request: there is no world for [jump]"
                : !control(launch.run()) ? "control_disabled: ask for control=true in " + ModConfigFile.NAME
                : !open.contains("pack") || session != null && !session.equals("pack")
                        ? "not_paired: the game is still joining and session '" + session + "' does not show it"
                : now == Wrong.REFUSES_THE_RIGHT_CLICK ? "input_ignored: the button is not there" : null;
        if (refusal == null || now == Wrong.DOES_WHAT_IT_SHOULD_REFUSE
                || now == Wrong.CLOSES_THE_PROMPT_THOUGH_IT_REFUSES) {
            client.configurationScreen = "Joining world...";
            client.phase = now == Wrong.LEAVES_THE_PLAYER_BEHIND ? "configuration" : "play";
            where.put(launch.username(), now == Wrong.TAKES_THE_PLAYER_ELSEWHERE ? "a" : "pack");
        }
        if (refusal != null && now != Wrong.DOES_WHAT_IT_SHOULD_REFUSE) {
            return new Mcp.Reply(true, refusal, List.of());
        }
        Map<String, Object> answer = new HashMap<>(Map.of("client", client.instanceId, "session", "pack",
                "pairedBy", "uuid", "synced", false, "syncSkipped", "not_in_play"));
        if (wrongAt.equals(launch.username())) {
            answer.putAll(wrongAnswer);
        }
        return FakeMcp.text(answer);
    }

    private FakeMcp.Seen rightly(String session) {
        if (joining(PairingRun.PACKED)) {
            return new FakeMcp.Seen(clients.get(PairingRun.PACKED).instanceId,
                    pairedAtThePrompt.getOrDefault(PairingRun.PACKED, "uuid"), "configuration", Screens.titleScreen());
        }
        FakeClient waiting = clients.get(PairingRun.PROMPTED);
        if (joining(PairingRun.PROMPTED)) {
            return "a".equals(session) && behindProxyPrompt != null
                    ? new FakeMcp.Seen(waiting.instanceId, behindProxyPrompt, "configuration", Screens.titleScreen())
                    : null;
        }
        FakeClient moved = clients.get(PairingRun.TRANSFERRED);
        if (joining(PairingRun.TRANSFERRED)) {
            if ("a".equals(session) && claimsTheFirstServerAfterATransfer) {
                return new FakeMcp.Seen(moved.instanceId, "last_pair", "configuration", Screens.titleScreen());
            }
            if (session == null) {
                return unaskedAfterATransfer == null
                        ? null
                        : new FakeMcp.Seen(moved.instanceId, unaskedPairedBy, "configuration", Screens.titleScreen());
            }
            return session.equals("pack")
                    ? new FakeMcp.Seen(moved.instanceId,
                            pairedAtThePrompt.getOrDefault(PairingRun.TRANSFERRED, "uuid"), "configuration",
                            Screens.titleScreen())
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
                return new FakeMcp.Seen(client.instanceId, pairedInTheWorld.getOrDefault(
                        session + " " + entry.getKey(), "uuid"), "play", Screens.normal(set));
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
        PairingRun run = prepared(new Checks());
        run.run(new PairingRun.Backend("a", transports.get("a"), 25565, 25595, "a"),
                new PairingRun.Backend("b", transports.get("b"), 25566, 25596, "b"),
                packed(), 25577, () -> {
                    if (proxyStops) {
                        clients.get(PairingRun.BEHIND_PROXY).phase = "disconnected";
                        clients.get(PairingRun.BEHIND_PROXY).visit += disconnectCountsAsAVisit ? 1 : 0;
                    }
                });
        return run.checks();
    }

    private PairingRun.Backend packed() {
        return new PairingRun.Backend("pack", transports.get("pack"), 25567, 25597, "a");
    }

    private PairingRun prepared(Checks checks) {
        PairingRun run = new PairingRun(Screens.spec(), this::start, () -> {
            FakeMcp mcp = new FakeMcp(out.resolve("home/shots"), this::seen);
            mcp.settled = () -> unsettled-- <= 0;
            mcp.unasked = () -> unaskedAfterATransfer;
            Set<String> open = new HashSet<>();
            mcp.clients = session -> {
                open.add(session);
                return List.of();
            };
            mcp.act = arguments -> click(open, arguments);
            if (neverAnswersAfterArriving) {
                mcp.refusal = "client_moved: the client changed";
            }
            opened.add(mcp);
            return mcp;
        }, out, Path.of("pack.zip"), new SmokeRun.Timeouts(
                Duration.ofSeconds(5), joining, patient), this::config, this::console,
                new Scene.Patience(Duration.ofSeconds(2), Duration.ofSeconds(1), Duration.ofSeconds(1)), "1.21.8",
                checks);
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
        return run;
    }

    @Test
    void clicksThePromptOfTheFirstServerWithoutAProxyForTheRunOfAnotherCheck() {
        Checks shared = new Checks();
        List<String> phases = new ArrayList<>();
        prepared(shared).promptOfTheFirstServer(packed(),
                (mcp, client) -> phases.add(client.control().phase() + " " + mcp.tools().size()));
        assertEquals(Map.of("packPromptOfTheFirstServerIsClickedOnceControlIsOn", "passed"), shared.results());
        assertEquals(List.of("play 3"), phases);
        assertEquals(List.of(PairingRun.PACKED), List.copyOf(clients.keySet()));
    }

    @Test
    void passesWhenEverySessionSeesItsOwnClient() {
        Checks checks = pairing();
        assertEquals(List.of(), checks.failed(), checks.results().toString());
        assertEquals(17, checks.results().size(), checks.results().toString());
        assertEquals(5, opened.size());
        assertEquals(5, launches.size());
        assertEquals(8, switches);
        assertTrue(control("pairing-proxy"));
        List<?> moves = (List<?>) checks.notes().get("switchAnswers");
        assertEquals(4, moves.size());
        for (Object move : moves) {
            Map<String, Object> answers = Json.object(move);
            assertTrue((int) answers.get("callsDuringTheMove") > 0, answers.toString());
            assertTrue(answers.get("answersInOrder").toString().contains("no_client"), answers.toString());
        }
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
                "packScreenOfAnotherAddressIsNotTheFirstServer",
                "packPromptOfTheFirstServerIsClickedOnceControlIsOn"), checks.failed(), checks.results().toString());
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
    void failsWhenTheFirstQuestionAfterATransferIsNotPairedByUuid() {
        unaskedPairedBy = "address";
        Checks checks = pairing();
        assertEquals(List.of("packScreenOfAnotherAddressIsNotTheFirstServer"), checks.failed(),
                checks.results().toString());
    }

    @ParameterizedTest
    @CsvSource({PairingRun.TRANSFERRED + ",packScreenOfAnotherAddressIsNotTheFirstServer",
            PairingRun.PACKED + ",packPromptOfTheFirstServerIsClickedOnceControlIsOn"})
    void failsWhenThePackScreenIsPairedOnlyByAddress(String player, String check) {
        pairedAtThePrompt.put(player, "address");
        failsOnly(check);
    }

    private static final Map<String, String> CLICKED = Map.of(
            PairingRun.PROMPTED, "packPromptBehindTheProxyIsClickedOnlyForItsOwnServer",
            PairingRun.TRANSFERRED, "packPromptAfterATransferTakesAClickButNoWorldStep",
            PairingRun.PACKED, "packPromptOfTheFirstServerIsClickedOnceControlIsOn");

    private static Set<String> clicked() {
        return CLICKED.keySet();
    }

    private String failsOnly(String check) {
        Checks checks = pairing();
        assertEquals(List.of(check), checks.failed(), checks.results().toString());
        return String.valueOf(checks.results().get(check));
    }

    private String failsWhen(String player, Wrong happens) {
        wrongAt = player;
        wrongClick = happens;
        return failsOnly(CLICKED.get(player));
    }

    @Test
    void reachesTheWorldOfThePackServerAfterEveryClick() {
        pairing();
        assertTrue(transports.get("pack").log.containsAll(
                clicked().stream().map(player -> "await player " + player).toList()),
                transports.get("pack").log.toString());
        assertTrue(Files.isRegularFile(out.resolve("extra").resolve("pack-first-server.png")));
    }

    @Test
    void startsEveryGameThatRemembersItsAnswerInAFreshDirectory() {
        pairing();
        assertEquals(List.of("pairing-proxy", "pairing-direct"),
                launches.stream().map(Launch::run).filter(run -> !run.matches(".*-[0-9a-z]{8,}")).toList());
    }

    @ParameterizedTest
    @CsvSource({PairingRun.PROMPTED + ",not_paired", PairingRun.TRANSFERRED + ",bad_request",
            PairingRun.PACKED + ",control_disabled"})
    void failsWhenTheGameDoesWhatItShouldRefuse(String player, String code) {
        String said = failsWhen(player, Wrong.DOES_WHAT_IT_SHOULD_REFUSE);
        assertTrue(said.contains("was meant to fail with " + code), said);
    }

    @ParameterizedTest
    @MethodSource("clicked")
    void failsWhenThePromptClosesThoughTheActIsRefused(String player) {
        String said = failsWhen(player, Wrong.CLOSES_THE_PROMPT_THOUGH_IT_REFUSES);
        assertTrue(said.contains("did not stay open"), said);
    }

    @ParameterizedTest
    @MethodSource("clicked")
    void failsWhenTheRightClickIsRefused(String player) {
        String said = failsWhen(player, Wrong.REFUSES_THE_RIGHT_CLICK);
        assertTrue(said.contains("input_ignored"), said);
    }

    @ParameterizedTest
    @MethodSource("clicked")
    void failsWhenThePlayerNeverArrivesAfterTheClick(String player) {
        joining = Duration.ofSeconds(2);
        String said = failsWhen(player, Wrong.LEAVES_THE_PLAYER_BEHIND);
        assertTrue(said.contains("waiting for the client to be in the world"), said);
    }

    @ParameterizedTest
    @MethodSource("clicked")
    void failsWhenThePackServerDoesNotSeeThePlayerAfterTheClick(String player) {
        String said = failsWhen(player, Wrong.TAKES_THE_PLAYER_ELSEWHERE);
        assertTrue(said.contains("no_client"), said);
    }

    @ParameterizedTest
    @MethodSource("clicked")
    void failsWhenThePlayerIsNotPairedByUuidAfterTheClick(String player) {
        pairedInTheWorld.put("pack " + player, "last_pair");
        String said = failsOnly(CLICKED.get(player));
        assertTrue(said.contains("pairedBy is last_pair, expected uuid"), said);
    }

    @ParameterizedTest
    @CsvSource({PairingRun.PROMPTED + ",pairedBy,last_pair", PairingRun.TRANSFERRED + ",pairedBy,address",
            PairingRun.PACKED + ",pairedBy,address", PairingRun.PROMPTED + ",syncSkipped,no_reply",
            PairingRun.TRANSFERRED + ",session,a", PairingRun.PACKED + ",client,someone-else"})
    void failsWhenTheAnswerOfTheClickSaysSomethingElse(String player, String field, String said) {
        wrongAt = player;
        wrongAnswer = Map.of(field, said);
        String result = failsOnly(CLICKED.get(player));
        assertTrue(result.contains("the " + field + " of the click"), result);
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
