package moe.vitamin.minecraft.mcp.smoke;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Path;
import moe.vitamin.minecraft.mcp.smoke.FakeWorld.Fault;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.api.io.TempDir;

class HudChecksTest {

    @TempDir
    Path out;

    private FakeWorld world;
    private HudChecks hud;

    @BeforeEach
    void start() throws IOException {
        world = new FakeWorld(out);
        hud = new HudChecks(world.scene());
    }

    @AfterEach
    void stop() {
        world.stop();
    }

    private void fails(Fault fault, Executable check, String said) {
        world.with(fault);
        String message = assertThrows(SmokeException.class, check).getMessage();
        assertTrue(message.contains(said), message);
    }

    @Test
    void passesWhenTheHudIsWhatTheServerSent() {
        assertDoesNotThrow(hud::shows);
    }

    @Test
    void failsWhenTheBossBarKeepsItsOldProgress() {
        fails(Fault.BOSS_BAR_KEEPS_ITS_OLD_PROGRESS, hud::shows, "progress is 0.0, expected 0.5");
    }

    @Test
    void failsWhenTheActionBarIsNeverRead() {
        fails(Fault.ACTION_BAR_IS_NEVER_READ, hud::shows, "the action bar to be on screen");
    }

    @Test
    void failsWhenTheSidebarIsInAnotherOrder() {
        fails(Fault.SIDEBAR_IS_UPSIDE_DOWN, hud::shows, "the sidebar: expected");
    }

    @Test
    void failsWhenTheStateIsNeverInStepWithTheServer() {
        fails(Fault.STATE_IS_NEVER_IN_STEP, hud::shows, "last syncSkipped: no_reply");
    }

    @Test
    void passesWhenTheHudIsEmptyAgain() {
        hud.shows();
        assertDoesNotThrow(hud::forgets);
    }

    @Test
    void failsWhenATitleOutlivesTheClear() {
        hud.shows();
        fails(Fault.TITLE_OUTLIVES_THE_CLEAR, hud::forgets, "the title after it was cleared");
    }

    @Test
    void passesWhenThePositionIsTheServers() {
        assertDoesNotThrow(hud::position);
    }

    @Test
    void failsWhenThePositionIsHalfABlockOff() {
        fails(Fault.POSITION_IS_OF_THE_BLOCK, hud::position, "the player's x is 0.5, expected 0.0");
    }
}
