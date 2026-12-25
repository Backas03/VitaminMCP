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

    @AfterEach
    void stop() {
        clients.forEach(FakeClient::close);
    }

    private RunningClient start(Launch launch) {
        try {
            FakeClient client = new FakeClient(number -> {
                boolean packed = launch.pack() != null || packIgnored;
                return packed ? Screens.normal(transport.shown) : Screens.titleScreen();
            });
            clients.add(client);
            launches.add(launch);
            client.ignoresToken = ignoresToken;
            client.ignoresOrigin = ignoresOrigin;
            client.leaksWhenNotAllowed = leaks;
            client.allowed = launch.allowed() == null || ignoresAllowList;
            if (launch.run().equals("refusals-declined")) {
                client.phase = "configuration";
                client.onInput = () -> client.phase = declineWorks ? "disconnected" : "configuration";
            }
            transport.onCommand = command -> {
                if (command.startsWith("kick ") && kickWorks) {
                    client.phase = "disconnected";
                }
            };
            return client.running();
        } catch (IOException e) {
            throw new AssertionError(e);
        }
    }

    private Checks refusals() {
        RefusalsRun run = new RefusalsRun(Screens.spec(), this::start, out, Path.of("pack.zip"),
                "127.0.0.1:25565", new SmokeRun.Timeouts(
                        Duration.ofSeconds(5), Duration.ofSeconds(1), Duration.ofSeconds(2)),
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
        assertEquals(8, checks.results().size(), checks.results().toString());
        assertTrue(desktop.closed);
    }

    @Test
    void launchesEveryClientInItsOwnRunDirectory() {
        refusals();
        assertEquals(4, launches.stream().map(Launch::run).distinct().count());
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
        assertOnlyFailure("kickedScreenIsCaptured");
    }

    @Test
    void failsWhenDecliningThePackDoesNotDisconnect() {
        declineWorks = false;
        assertOnlyFailure("declinedRequiredPackScreenIsCaptured");
    }
}
