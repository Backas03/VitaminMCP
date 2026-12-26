package moe.vitamin.minecraft.mcp.smoke;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import moe.vitamin.minecraft.mcp.smoke.FakeGame.Fault;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class ActRunGuardTest extends ActRunFixture {

    @ParameterizedTest
    @CsvSource({
        "ACT_IS_NOT_OFFERED, helloAndToolsOfferAct",
        "CONTROL_OFF_STILL_ACTS, controlOffRefusesAndNamesTheModConfig",
        "READ_ONLY_STILL_ACTS, readOnlyServerRefusesAndSaysReadOnly",
        "ONLY_THE_FIRST_BLOCK_IS_NAMED, bothBlocksAreNamedAtOnce",
        "SECOND_CALLER_ACTS, secondCallerGetsBusy",
        "THE_MENU_PICTURE_DOES_NOT_CHANGE, menuScenarioReachesTheServerAndChangesThePicture",
        "PACKET_MENU_STAYS_SILENT, packetMenuScenarioGetsThePluginsAnswer",
        "SHIFT_IS_LOST, shiftClickIsRecordedAsShiftLeft",
        "AN_ITEM_STAYS_ON_THE_CURSOR, clicksOfACancelledMenuReachTheirOwnSlots",
        "A_CANCELLED_MENU_LOSES_ITS_ITEM, clicksOfACancelledMenuReachTheirOwnSlots",
        "SIGN_DROPS_TEXT, signTextReachesTheServer",
        "DIALOG_BUTTON_DOES_NOTHING, dialogButtonReachesTheServer",
        "PROTECTED_BLOCK_IS_REPORTED_BROKEN, protectedBlockIsNotReportedBroken",
        "FAR_BLOCK_IS_USED, blockOutOfReachFails",
        "ENTITY_IS_USED_THROUGH_THE_WALL, entityBehindAWallFails",
        "TEXT_GOES_NOWHERE_SILENTLY, textWithoutAScreenIsIgnored",
        "CHEST_SWALLOWS_TEXT, textWithAChestOpenIsIgnored",
        "SAME_TICK_ATTACK_IS_ACCEPTED, attackInTheSameTickAsAMissIsIgnored",
        "LATER_ATTACK_IS_IGNORED, attackThreeTicksAfterAMissLands",
        "SCROLL_DOES_NOTHING, scrollReachesTheServer",
        "LOOK_DOES_NOT_TURN, lookReachesTheServer",
        "FAILURE_LEAVES_THE_WALK_KEY, failedActionLeavesNoKeyDown",
        "FAILURE_LEAVES_SNEAK, failedActionLeavesNoKeyDown",
        "FAILURE_LEAVES_THE_ATTACK_KEY, failedActionLeavesNoKeyDown",
        "NOTHING_WALKS_BEFORE_THE_FAILURE, failedActionLeavesNoKeyDown",
    })
    void failsTheCheckThatGuardsWhatIsBroken(Fault fault, String check) {
        game.with(fault);
        Checks checks = linux();
        assertTrue(checks.failed().contains(check), fault + ": " + checks.results());
        assertEquals(1, checks.exitCode());
    }
}
