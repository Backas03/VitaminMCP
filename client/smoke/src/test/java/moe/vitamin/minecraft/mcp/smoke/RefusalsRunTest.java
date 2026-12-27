package moe.vitamin.minecraft.mcp.smoke;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class RefusalsRunTest {

    @TempDir
    Path out;

    private final FakeTransport transport = new FakeTransport();
    private final List<FakeClient> clients = new ArrayList<>();
    private final List<Launch> launches = new ArrayList<>();
    private final List<Integer> stallingStarts = new ArrayList<>();
    private FakeDesktop desktop;
    private boolean packIgnored;
    private boolean ignoresToken;
    private boolean ignoresOrigin;
    private boolean ignoresAllowList;
    private boolean leaks;
    private boolean pauses;
    private boolean kickWorks = true;
    private boolean declineWorks = true;
    private boolean leavesBeforeThePrompt;
    private boolean stallIsLoggedLate;
    private ClientControl.Response declineRefusal;
    private final FakeTransport target = new FakeTransport();
    private boolean transferWorks = true;
    private boolean picturesAfterTransfer;
    private boolean picturesOnTheServerList;
    private boolean picturesInSingleplayer;
    private boolean picturesWithNoServer;
    private boolean namesAServerThatIsNotThere;
    private boolean disconnectScreenStays;
    private boolean worldIsNeverMade;
    private Duration patient = Duration.ofSeconds(10);
    private String neverConnected = "no_client: The game could not connect to a server, so there is nothing";

    @AfterEach
    void stop() {
        clients.forEach(FakeClient::close);
    }

    private RunningClient start(Launch launch) {
        try {
            FakeClient[] started = new FakeClient[1];
            boolean[] transferred = new boolean[1];
            FakeClient client = new FakeClient(number -> {
                if (transferred[0]) {
                    return target.shown.equals("none") ? Screens.titleScreen() : Screens.normal(target.shown);
                }
                boolean packed = launch.pack() != null || packIgnored;
                return packed ? Screens.normal(transport.shown) : Screens.titleScreen();
            });
            started[0] = client;
            clients.add(client);
            launches.add(launch);
            if (stallingStarts.contains(launches.size())) {
                client.phase = "disconnected";
                client.inWorld = false;
                if (stallIsLoggedLate) {
                    java.util.concurrent.atomic.AtomicInteger asked = new java.util.concurrent.atomic.AtomicInteger();
                    client.phase = "configuration";
                    client.configurationScreen = "Connecting to the server...";
                    client.onHello = () -> {
                        int times = asked.incrementAndGet();
                        if (times == 2) {
                            client.phase = "disconnected";
                        } else if (times == 3) {
                            transport.joins.read(ServerLines.stalls(launch.username()));
                        }
                    };
                } else {
                    transport.joins.read(ServerLines.stalls(launch.username()));
                }
                return client.running();
            }
            client.ignoresToken = ignoresToken;
            client.ignoresOrigin = ignoresOrigin;
            client.harnessOpen = true;
            client.leaksWhenNotAllowed = leaks;
            client.allowed = launch.allowed() == null || launch.allowed().equals("127.0.0.1:25565")
                    || ignoresAllowList;
            if (launch.run().equals("refusals-declined")) {
                client.phase = leavesBeforeThePrompt ? "disconnected" : "configuration";
                client.onInput = () -> client.phase = declineWorks ? "disconnected" : "configuration";
                java.util.concurrent.atomic.AtomicBoolean refused = new java.util.concurrent.atomic.AtomicBoolean();
                client.inputRefusal = () -> refused.getAndSet(true) ? null : declineRefusal;
            }
            if (launch.run().equals("refusals-down")) {
                client.phase = "disconnected";
                client.allowed = false;
                client.serverless = !namesAServerThatIsNotThere;
                client.servesWhenNotAllowed = picturesWithNoServer;
            }
            if (launch.run().startsWith("refusals-menus-")) {
                client.onInput = () -> menu(client);
            }
            transport.onCommand = command -> {
                if (command.startsWith("kick ") && kickWorks) {
                    client.phase = "disconnected";
                }
                if (command.startsWith("transfer 127.0.0.1 25566 ") && transferWorks) {
                    client.allowed = false;
                    client.servesWhenNotAllowed = picturesAfterTransfer;
                    transferred[0] = picturesAfterTransfer;
                }
            };
            return client.running();
        } catch (IOException e) {
            throw new AssertionError(e);
        }
    }

    private void menu(FakeClient client) {
        String input = client.inputs.getLast();
        if (client.phase.equals("disconnected")) {
            if (!disconnectScreenStays) {
                leave(client, "title", "Play Multiplayer", picturesOnTheServerList);
            }
        } else if (input.contains("key.keyboard.escape")) {
            client.screenTitle = "Title Screen";
        } else if (client.screenTitle.equals("Title Screen")) {
            client.screenTitle = input.contains("key.keyboard.tab") ? "Play Multiplayer" : "Create New World";
        } else if (!worldIsNeverMade) {
            leave(client, "singleplayer", null, picturesInSingleplayer);
        }
    }

    private static void leave(FakeClient client, String phase, String screen, boolean pictures) {
        client.allowed = false;
        client.serverless = true;
        client.servesWhenNotAllowed = pictures;
        client.screenTitle = screen;
        client.phase = phase;
    }

    private enum Part { ALLOWED, WITHOUT_PACK, ELSEWHERE, DECLINED, TRANSFER, MENUS, NOTHING_LISTENING }

    private Checks refusals(Part... parts) {
        RefusalsRun run = new RefusalsRun(Screens.spec(), this::start, out, Path.of("pack.zip"),
                "127.0.0.1:25565", new SmokeRun.Timeouts(Duration.ofSeconds(5), patient, patient),
                Duration.ofMillis(200));
        for (Part part : parts.length == 0 ? Part.values() : parts) {
            switch (part) {
                case ALLOWED -> run.coveredAndKicked(transport, () -> {
                    desktop = new FakeDesktop(clients.getLast());
                    if (pauses) {
                        clients.getLast().openScreen = "Game Menu";
                    }
                    return desktop;
                });
                case WITHOUT_PACK -> run.withoutPack(transport);
                case ELSEWHERE -> run.elsewhere(transport);
                case DECLINED -> run.declinedPack(transport);
                case TRANSFER -> run.transferred(transport, target, 25566);
                case MENUS -> run.menus(transport);
                case NOTHING_LISTENING -> run.nothingListening("127.0.0.1:1", () -> {
                    FakeMcp mcp = new FakeMcp(out.resolve("home/shots"), session -> null);
                    mcp.refusal = neverConnected;
                    return mcp;
                });
            }
        }
        return run.checks();
    }

    private void assertOnlyFailure(Part part, String name) {
        Checks checks = refusals(part);
        assertEquals(List.of(name), checks.failed(), checks.results().toString());
        assertEquals(1, checks.exitCode());
    }

    @Test
    void passesWhenEveryRefusalHappens() {
        Checks checks = refusals();
        assertEquals(List.of(), checks.failed(), checks.results().toString());
        assertEquals(0, checks.exitCode());
        assertEquals(13, checks.results().size(), checks.results().toString());
        assertTrue(desktop.closed);
    }

    @ParameterizedTest
    @CsvSource({"ALLOWED,allowedClient", "WITHOUT_PACK,judgeFailsWithoutThePack",
            "ELSEWHERE,serverOutsideTheAllowListGivesNoImage", "DECLINED,declinedRequiredPackScreenIsCaptured",
            "TRANSFER,transferToAServerOutsideTheListGivesNoImage", "MENUS,menusClient"})
    void startsTheGameOnceMoreWhenTheServerStallsItsJoin(Part part, String check) {
        stallingStarts.add(1);
        Checks checks = refusals(part);
        assertEquals(List.of(), checks.failed(), checks.results().toString());
        assertEquals(2, launches.size());
        assertEquals(launches.getFirst(), launches.getLast());
        assertEquals(List.of(1, 1), clients.stream().map(client -> client.quits).toList());
        assertEquals(Map.of("check", check, "reason", ServerLines.stalls("MarkerClient")),
                checks.notes().get(Stall.NOTE));
    }

    @ParameterizedTest
    @CsvSource({"ALLOWED,allowedClient", "ELSEWHERE,serverOutsideTheAllowListGivesNoImage",
            "DECLINED,declinedRequiredPackScreenIsCaptured", "MENUS,menusClient"})
    void failsWhenTheServerStallsTheJoinOfTheSecondGameToo(Part part, String check) {
        stallingStarts.addAll(List.of(1, 2));
        assertOnlyFailure(part, check);
        assertEquals(2, launches.size());
    }

    @Test
    void startsAGameOnceMoreOnlyOnceInAllItsChecks() {
        stallingStarts.addAll(List.of(1, 3));
        Checks checks = refusals(Part.ALLOWED, Part.WITHOUT_PACK);
        assertEquals(List.of("judgeFailsWithoutThePack"), checks.failed(), checks.results().toString());
        assertEquals(3, launches.size());
    }

    @Test
    void launchesEveryClientInItsOwnRunDirectory() {
        refusals();
        assertEquals(7, launches.stream().map(Launch::run).distinct().count());
        assertEquals(RefusalsRun.ELSEWHERE, launches.get(2).allowed());
    }

    @Test
    void failsWhenThePauseMenuIsInTheFirstCapture() {
        pauses = true;
        assertOnlyFailure(Part.ALLOWED, "noPauseMenuAfterLosingFocus");
    }

    @Test
    void failsWhenTheMarkersShowWithoutThePack() {
        packIgnored = true;
        assertOnlyFailure(Part.WITHOUT_PACK, "judgeFailsWithoutThePack");
    }

    @Test
    void failsWhenAWrongTokenIsServed() {
        ignoresToken = true;
        assertOnlyFailure(Part.ALLOWED, "wrongTokenIsUnauthorized");
    }

    @Test
    void failsWhenAnOriginIsServed() {
        ignoresOrigin = true;
        assertOnlyFailure(Part.ALLOWED, "originIsRefused");
    }

    @Test
    void failsWhenAServerOutsideTheListGivesAnImage() {
        ignoresAllowList = true;
        assertOnlyFailure(Part.ELSEWHERE, "serverOutsideTheAllowListGivesNoImage");
    }

    @Test
    void failsWhenHelloNamesThePlayerOfAServerOutsideTheList() {
        leaks = true;
        assertOnlyFailure(Part.ELSEWHERE, "serverOutsideTheAllowListGivesNoImage");
    }

    @Test
    void failsWhenTheKickNeverShowsTheDisconnectScreen() {
        patient = Duration.ofSeconds(2);
        kickWorks = false;
        assertEquals(List.of("kickedScreenIsCaptured", "serverListAfterADisconnectIsRefused"),
                refusals(Part.ALLOWED, Part.MENUS).failed());
    }

    @Test
    void transfersFromTheOnlyAllowedServerAndShowsTheSecondServersSet() {
        refusals(Part.TRANSFER);
        Launch launch = launches.stream().filter(each -> each.run().equals("refusals-transfer")).findFirst()
                .orElseThrow();
        assertEquals("127.0.0.1:25565", launch.allowed());
        assertEquals("b", target.shown);
    }

    @Test
    void failsWhenTheSecondServerIsPhotographedAfterATransfer() {
        picturesAfterTransfer = true;
        Checks checks = refusals(Part.TRANSFER);
        assertEquals(List.of("transferToAServerOutsideTheListGivesNoImage"), checks.failed(),
                checks.results().toString());
        assertTrue(String.valueOf(checks.results().get("transferToAServerOutsideTheListGivesNoImage"))
                .contains("a picture"), checks.results().toString());
    }

    @Test
    void failsWhenTheClientNeverLeavesForTheSecondServer() {
        patient = Duration.ofSeconds(2);
        transferWorks = false;
        assertOnlyFailure(Part.TRANSFER, "transferToAServerOutsideTheListGivesNoImage");
    }

    @Test
    void failsWhenTheServerListGivesAnImage() {
        picturesOnTheServerList = true;
        assertOnlyFailure(Part.MENUS, "serverListAfterADisconnectIsRefused");
    }

    @Test
    void failsWhenTheDisconnectScreenCannotBeLeft() {
        patient = Duration.ofSeconds(2);
        disconnectScreenStays = true;
        assertOnlyFailure(Part.MENUS, "serverListAfterADisconnectIsRefused");
    }

    @Test
    void failsWhenSingleplayerGivesAnImage() {
        picturesInSingleplayer = true;
        assertOnlyFailure(Part.MENUS, "singleplayerIsRefused");
    }

    @Test
    void failsWhenTheSingleplayerWorldIsNeverEntered() {
        patient = Duration.ofSeconds(2);
        worldIsNeverMade = true;
        assertOnlyFailure(Part.MENUS, "singleplayerIsRefused");
        assertTrue(String.valueOf(refusals(Part.MENUS).results().get("singleplayerIsRefused"))
                .endsWith("the last screen was 'Create New World'"));
    }

    @Test
    void failsWhenNothingListeningStillGivesAnImage() {
        picturesWithNoServer = true;
        assertOnlyFailure(Part.NOTHING_LISTENING, "serverThatIsNotThereLeavesNoServerAndNoImage");
    }

    @Test
    void failsWhenHelloNamesAServerThatIsNotThere() {
        namesAServerThatIsNotThere = true;
        assertOnlyFailure(Part.NOTHING_LISTENING, "serverThatIsNotThereLeavesNoServerAndNoImage");
    }

    @Test
    void failsWhenTheMcpServerGivesAnotherReasonForAServerThatIsNotThere() {
        neverConnected = "no_client: No client is on any open session's server.";
        assertOnlyFailure(Part.NOTHING_LISTENING, "serverThatIsNotThereLeavesNoServerAndNoImage");
    }

    @Test
    void pressesEscapeAgainWhileTheGameIsStillLoading() {
        declineRefusal = new ClientControl.Response(409, "{\"error\":\"input_ignored\",\"message\":\""
                + ClientControl.LOADING + " and takes no input until that is done.\"}");
        Checks checks = refusals(Part.DECLINED);
        assertEquals(List.of(), checks.failed(), checks.results().toString());
    }

    @Test
    void failsWhenEscapeIsRefusedForAnotherReason() {
        declineRefusal = new ClientControl.Response(409,
                "{\"error\":\"input_ignored\",\"message\":\"The game does not hold the mouse.\"}");
        assertOnlyFailure(Part.DECLINED, "declinedRequiredPackScreenIsCaptured");
    }

    @Test
    void failsWhenTheGameLeavesBeforeItIsAskedForThePack() {
        patient = Duration.ofSeconds(2);
        leavesBeforeThePrompt = true;
        Checks checks = refusals(Part.DECLINED);
        assertEquals(List.of("declinedRequiredPackScreenIsCaptured"), checks.failed());
        assertTrue(checks.results().toString().contains("last seen phase disconnected without the pack prompt"),
                checks.results().toString());
    }

    @Test
    void doesNotTakeAStallForADeclineWhenTheGameKnowsOfItFirst() {
        stallingStarts.add(1);
        stallIsLoggedLate = true;
        Checks checks = refusals(Part.DECLINED);
        assertEquals(List.of(), checks.failed(), checks.results().toString());
        assertEquals(2, launches.size());
        assertEquals(ServerLines.stalls("MarkerClient"), Json.at(checks.notes().get(Stall.NOTE), "reason"));
    }

    @Test
    void failsWhenDecliningThePackDoesNotDisconnect() {
        patient = Duration.ofSeconds(2);
        declineWorks = false;
        assertOnlyFailure(Part.DECLINED, "declinedRequiredPackScreenIsCaptured");
    }
}
