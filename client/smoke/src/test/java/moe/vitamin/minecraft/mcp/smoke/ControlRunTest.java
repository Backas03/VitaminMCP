package moe.vitamin.minecraft.mcp.smoke;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ControlRunTest {

    @TempDir
    Path out;

    private Predicate<String> server = condition -> true;
    private boolean covers = true;
    private int coversNeeded = 1;
    private int coversOpened;
    private boolean takesFocus = true;
    private boolean uncoversLater;
    private boolean canMinimize;
    private boolean dumped;
    private boolean blockAppears = true;
    private FakeClient game;
    private String refusal = "not_rendering";

    private final class FakeTransport implements Transport {
        @Override
        public void run(List<String> commands) {
            if (blockAppears && commands.contains("setblock 0 151 2 minecraft:dirt")) {
                game.pointingAtBlock = "0 151 2";
            }
        }

        @Override
        public void awaitPlayer(String name) {
        }

        @Override
        public void awaitPlayerAt(String name, double x, double y, double z) {
        }

        @Override
        public void awaitBlock(int x, int y, int z, String block) {
        }

        @Override
        public void awaitTicks(int ticks) {
        }

        @Override
        public boolean reaches(String condition, Duration within) {
            return server.test(condition);
        }

        @Override
        public void close() {
        }
    }

    private final class FakeDesktop implements Desktop {
        private final FakeClient client;
        private boolean covered;

        private FakeDesktop(FakeClient client) {
            this.client = client;
            client.focused = true;
        }

        @Override
        public void cover() {
            coversOpened++;
            covered = covers && coversOpened >= coversNeeded;
        }

        @Override
        public void takeFocus() {
            client.focused = !takesFocus;
        }

        @Override
        public boolean covered() {
            return covered;
        }

        @Override
        public void photograph(Path file) {
        }

        @Override
        public String focusHolder() {
            return client.focused ? "game" : "cover";
        }

        @Override
        public void dumpGameThreads() {
            dumped = true;
        }

        @Override
        public boolean canMinimize() {
            return canMinimize;
        }

        @Override
        public void minimize() {
            client.refusal = refusal;
            client.minimized = true;
        }

        @Override
        public void restore() {
            client.minimized = false;
        }

        @Override
        public void close() {
        }
    }

    private ControlRun check() throws IOException {
        try (FakeClient client = new FakeClient(out, name -> Screens.titleScreen());
                ClientControl control = new ClientControl(client.port(), FakeClient.TOKEN)) {
            game = client;
            FakeDesktop desktop = new FakeDesktop(client);
            ControlRun run = new ControlRun(Screens.spec(), new FakeTransport(), control, desktop,
                    out.resolve("extra"), control::capture, Duration.ofMillis(200));
            run.beforeCaptures();
            if (uncoversLater) {
                desktop.covered = false;
            }
            run.afterCaptures();
            return run;
        }
    }

    private static Object passes(ControlRun run, String name) {
        return ((Map<?, ?>) run.report().get(name)).get("passed");
    }

    @Test
    void passesWhenTheServerSeesEveryAction() throws IOException {
        ControlRun run = check();
        assertTrue(run.passed(), run.report().toString());
        for (String name : List.of("walk", "breakBlock", "clickSlots", "shiftClick")) {
            assertEquals(ControlRun.ATTEMPTS, passes(run, name), name);
        }
    }

    @Test
    void failsWhenOneAttemptNeverReachesTheServer() throws IOException {
        int[] seen = {0};
        server = condition -> !condition.startsWith("block") || ++seen[0] != 7;
        ControlRun run = check();
        assertFalse(run.passed());
        assertEquals(ControlRun.ATTEMPTS - 1, passes(run, "breakBlock"));
        assertEquals(ControlRun.ATTEMPTS, passes(run, "walk"));
    }

    @Test
    void doesNotSwingBeforeTheGameSeesTheBlock() {
        blockAppears = false;
        SmokeException failure = assertThrows(SmokeException.class, this::check);
        assertTrue(failure.getMessage().contains("point at the block"), failure.getMessage());
    }

    @Test
    void failsWhenTheItemNeverMoves() throws IOException {
        server = condition -> !condition.startsWith("items");
        ControlRun run = check();
        assertFalse(run.passed());
        assertEquals(0, passes(run, "clickSlots"));
        assertEquals(0, passes(run, "shiftClick"));
    }

    @Test
    void refusesToStartWhileTheGameIsVisibleOrFocused() {
        covers = false;
        assertTrue(assertThrows(SmokeException.class, this::check).getMessage().contains("cover"));
        covers = true;
        takesFocus = false;
        assertTrue(assertThrows(SmokeException.class, this::check).getMessage().contains("focus"));
        assertTrue(dumped);
    }

    @Test
    void opensTheCoverAgainWhenItNeverAppearsAndSaysSo() throws IOException {
        coversNeeded = 2;
        ControlRun run = check();
        assertTrue(run.passed(), run.report().toString());
        assertEquals("game", run.report().get("firstCoverMissing"));
        assertEquals(2, coversOpened);
    }

    @Test
    void givesUpWhenTheSecondCoverIsMissingToo() {
        coversNeeded = 3;
        SmokeException failure = assertThrows(SmokeException.class, this::check);
        assertTrue(failure.getMessage().contains("cover to hide"), failure.getMessage());
        assertEquals(2, coversOpened);
    }

    @Test
    void recordsWhoHeldTheFocusBeforeAndAfter() throws IOException {
        ControlRun run = check();
        assertEquals("game", run.report().get("focusHolderBefore"));
        assertEquals("cover", run.report().get("focusHolderAfter"));
    }

    @Test
    void failsWhenTheCoverWentAwayPartWay() throws IOException {
        uncoversLater = true;
        assertFalse(check().passed());
    }

    @Test
    void wantsAMinimizedGameToRefuseTheCapture() throws IOException {
        canMinimize = true;
        assertTrue(check().passed());
        refusal = "timeout";
        assertFalse(check().passed());
    }
}
