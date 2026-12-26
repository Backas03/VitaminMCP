package moe.vitamin.minecraft.mcp.smoke;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import moe.vitamin.minecraft.mcp.smoke.FakeGame.Fault;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class ActRunHumanGuardTest extends ActRunFixture {

    @ParameterizedTest
    @CsvSource({
        "THE_HUMANS_SHIFT_NEVER_ARRIVES, heldShiftLeavesAPlainClickPlain",
        "A_SHIFT_LET_GO_COMES_BACK, heldShiftLeavesAPlainClickPlain",
        "A_WALK_KEY_LET_GO_COMES_BACK, heldWalkKeyIsIgnoredWhileActingAndNotStuckAfter",
        "THE_LOCKOUT_IS_TOO_SHORT, humanEscapeStopsTheActionAndLocksOutEveryHolder",
        "CURSOR_JUMPS, actingWithoutFocusLeavesTheCursorAlone",
        "OFF_SCREEN_SLOT_IS_CLICKED, slotOffTheScreenFails",
        "COVERED_SLOT_IS_CLICKED, slotUnderTheRecipeBookFails",
        "CLICK_AT_MISSES, clickOnADownscaledNumberedPictureHitsTheSlot",
        "NUMBERS_ARE_WRONG, clickOnADownscaledNumberedPictureHitsTheSlot",
        "HUMAN_SHIFT_LEAKS, heldShiftLeavesAPlainClickPlain",
        "HUMAN_WALK_LEAKS, heldWalkKeyIsIgnoredWhileActingAndNotStuckAfter",
        "ESCAPE_IS_IGNORED, humanEscapeStopsTheActionAndLocksOutEveryHolder",
        "DELETE_LEAVES_THE_KEY, deleteStopsTheActionAndReleasesKeys",
        "CANCEL_IS_IGNORED, cancelledToolCallStopsTheAction",
        "KEYS_ARE_NOT_REBOUND, reboundKeysRunTheSameScenario",
        "ONLY_THE_STOPPED_HOLDER_IS_LOCKED_OUT, humanEscapeStopsTheActionAndLocksOutEveryHolder",
        "THE_LOCKOUT_NEVER_ENDS, humanEscapeStopsTheActionAndLocksOutEveryHolder",
        "CONTROL_OFF_LEAVES_THE_WALK_GOING, controlTurnedOffStopsTheWalk",
        "THE_STACK_STAYS_IN_ITS_SLOT, stackPickedUpByOneCallLandsInAnotherSlot",
        "A_CARRIED_ITEM_DOES_NOT_STOP_THE_DROP, dropKeyWithAnItemOnTheCursorIsIgnored",
        "THE_LINK_OPENS, linkDoesNotLeaveTheGame",
        "THE_LINK_OPENS_THOUGH_REFUSED, linkDoesNotLeaveTheGame",
        "THE_STAND_IN_IS_NOT_ON_THE_PATH, linkDoesNotLeaveTheGame",
        "REBOUND_KEYS_SHARE_ONE, reboundKeysRunTheSameScenario",
    })
    void failsTheCheckThatGuardsWhatIsBroken(Fault fault, String check) {
        game.with(fault);
        Checks checks = linux();
        assertTrue(checks.failed().contains(check), fault + ": " + checks.results());
        assertEquals(1, checks.exitCode());
    }
}
