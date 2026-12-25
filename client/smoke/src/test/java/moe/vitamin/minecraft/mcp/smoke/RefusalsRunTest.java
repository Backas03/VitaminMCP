package moe.vitamin.minecraft.mcp.smoke;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class RefusalsRunTest {

    @TempDir
    Path out;

    private final FakeTransport transport = new FakeTransport();
    private final List<FakeClient> clients = new ArrayList<>();
    private final List<Launch> launches = new ArrayList<>();
    private FakeDesktop desktop;
    private boolean packIgnored;
    private boolean ignoresToken;
    private boolean ignoresOrigin;
    private boolean ignoresAllowList;
    private boolean leaks;
    private boolean pauses;
    private boolean kickWorks = true;
    private boolean declineWorks = true;
    private final FakeTransport target = new FakeTransport();
    private boolean transferWorks = true;
    private boolean picturesAfterTransfer;
    private boolean picturesOnTheServerList;
    private boolean picturesInSingleplayer;
    private boolean picturesWithNoServer;
    private boolean namesAServerThatIsNotThere;
    private boolean disconnectScreenStays;
    private boolean worldIsNeverMade;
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
            client.ignoresToken = ignoresToken;
            client.ignoresOrigin = ignoresOrigin;
            client.harnessOpen = true;
            client.leaksWhenNotAllowed = leaks;
            client.allowed = launch.allowed() == null || launch.allowed().equals("127.0.0.1:25565")
                    || ignoresAllowList;
            if (launch.run().equals("refusals-declined")) {
                client.phase = "configuration";
                client.onInput = () -> client.phase = declineWorks ? "disconnected" : "configuration";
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
        } else if (input.contains("key.keyboard.tab")) {
            client.screenTitle = "Create New World";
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

    private Checks refusals() {
        RefusalsRun run = new RefusalsRun(Screens.spec(), this::start, out, Path.of("pack.zip"),
                "127.0.0.1:25565", new SmokeRun.Timeouts(
                        Duration.ofSeconds(5), Duration.ofSeconds(5), Duration.ofSeconds(10)),
                Duration.ofMillis(200));
        run.coveredAndKicked(transport, () -> {
            desktop = new FakeDesktop(clients.getLast());
            if (pauses) {
                clients.getLast().openScreen = "Game Menu";
            }
            return desktop;
        });
        run.withoutPack(transport);
        run.elsewhere(transport);
        run.declinedPack(transport);
        run.transferred(transport, target, 25566);
        run.menus(transport);
        run.nothingListening("127.0.0.1:1", () -> {
            FakeMcp mcp = new FakeMcp(out.resolve("home/shots"), session -> null);
            mcp.refusal = neverConnected;
            return mcp;
        });
        return run.checks();
    }

    private void assertOnlyFailure(String name) {
        Checks checks = refusals();
        assertEquals(List.of(name), checks.failed(), checks.results().toString());
        assertEquals(1, checks.exitCode());
    }

    @Test
    void passesWhenEveryRefusalHappens() {
        Checks checks = refusals();
        assertEquals(List.of(), checks.failed(), checks.results().toString());
        assertEquals(0, checks.exitCode());
        assertEquals(12, checks.results().size(), checks.results().toString());
        assertTrue(desktop.closed);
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
        assertOnlyFailure("noPauseMenuAfterLosingFocus");
    }

    @Test
    void failsWhenTheMarkersShowWithoutThePack() {
        packIgnored = true;
        assertOnlyFailure("judgeFailsWithoutThePack");
    }

    @Test
    void failsWhenAWrongTokenIsServed() {
        ignoresToken = true;
        assertOnlyFailure("wrongTokenIsUnauthorized");
    }

    @Test
    void failsWhenAnOriginIsServed() {
        ignoresOrigin = true;
        assertOnlyFailure("originIsRefused");
    }

    @Test
    void failsWhenAServerOutsideTheListGivesAnImage() {
        ignoresAllowList = true;
        assertOnlyFailure("serverOutsideTheAllowListGivesNoImage");
    }

    @Test
    void failsWhenHelloNamesThePlayerOfAServerOutsideTheList() {
        leaks = true;
        assertOnlyFailure("serverOutsideTheAllowListGivesNoImage");
    }

    @Test
    void failsWhenTheKickNeverShowsTheDisconnectScreen() {
        kickWorks = false;
        assertEquals(List.of("kickedScreenIsCaptured", "serverListAfterADisconnectIsRefused"),
                refusals().failed());
    }

    @Test
    void transfersFromTheOnlyAllowedServerAndShowsTheSecondServersSet() {
        refusals();
        Launch launch = launches.stream().filter(each -> each.run().equals("refusals-transfer")).findFirst()
                .orElseThrow();
        assertEquals("127.0.0.1:25565", launch.allowed());
        assertEquals("b", target.shown);
    }

    @Test
    void failsWhenTheSecondServerIsPhotographedAfterATransfer() {
        picturesAfterTransfer = true;
        Checks checks = refusals();
        assertEquals(List.of("transferToAServerOutsideTheListGivesNoImage"), checks.failed(),
                checks.results().toString());
        assertTrue(String.valueOf(checks.results().get("transferToAServerOutsideTheListGivesNoImage"))
                .contains("a picture"), checks.results().toString());
    }

    @Test
    void failsWhenTheClientNeverLeavesForTheSecondServer() {
        transferWorks = false;
        assertOnlyFailure("transferToAServerOutsideTheListGivesNoImage");
    }

    @Test
    void failsWhenTheServerListGivesAnImage() {
        picturesOnTheServerList = true;
        assertOnlyFailure("serverListAfterADisconnectIsRefused");
    }

    @Test
    void failsWhenTheDisconnectScreenCannotBeLeft() {
        disconnectScreenStays = true;
        assertOnlyFailure("serverListAfterADisconnectIsRefused");
    }

    @Test
    void failsWhenSingleplayerGivesAnImage() {
        picturesInSingleplayer = true;
        assertOnlyFailure("singleplayerIsRefused");
    }

    @Test
    void failsWhenTheSingleplayerWorldIsNeverEntered() {
        worldIsNeverMade = true;
        assertOnlyFailure("singleplayerIsRefused");
    }

    @Test
    void failsWhenNothingListeningStillGivesAnImage() {
        picturesWithNoServer = true;
        assertOnlyFailure("serverThatIsNotThereLeavesNoServerAndNoImage");
    }

    @Test
    void failsWhenHelloNamesAServerThatIsNotThere() {
        namesAServerThatIsNotThere = true;
        assertOnlyFailure("serverThatIsNotThereLeavesNoServerAndNoImage");
    }

    @Test
    void failsWhenTheMcpServerGivesAnotherReasonForAServerThatIsNotThere() {
        neverConnected = "no_client: No client is on any open session's server.";
        assertOnlyFailure("serverThatIsNotThereLeavesNoServerAndNoImage");
    }

    @Test
    void failsWhenDecliningThePackDoesNotDisconnect() {
        declineWorks = false;
        assertOnlyFailure("declinedRequiredPackScreenIsCaptured");
    }
}
