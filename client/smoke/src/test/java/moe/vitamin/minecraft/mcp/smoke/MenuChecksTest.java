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

class MenuChecksTest {

    @TempDir
    Path out;

    private FakeWorld world;
    private MenuChecks menu;

    @BeforeEach
    void start() throws IOException {
        world = new FakeWorld(out);
        menu = new MenuChecks(world.scene(), world.plan, "Diagnose 1");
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
    void passesWhenTheScenarioOpensTheMenuWithoutBots() {
        assertDoesNotThrow(menu::runsWithoutBots);
    }

    @Test
    void failsWhenTheMenuCommandWasNotDispatched() {
        menu.open();
        fails(Fault.CONSOLE_STEP_IS_NOT_DISPATCHED, menu::runsWithoutBots, "was not dispatched");
    }

    @Test
    void failsWhenThePictureStepNamesNoFile() {
        fails(Fault.PICTURE_STEP_NAMES_NO_FILE, menu::runsWithoutBots, "no new picture");
    }

    @Test
    void failsWhenThePictureDoesNotShowTheMenu() {
        fails(Fault.PICTURE_WITHOUT_THE_MENU, menu::runsWithoutBots, "the picture does not show the menu");
    }

    @Test
    void passesWhenEveryItemIsTheServers() {
        assertDoesNotThrow(menu::itemsMatch);
    }

    @Test
    void failsWhenTheClientHoldsAnotherItem() {
        fails(Fault.MENU_HAS_ANOTHER_ITEM, menu::itemsMatch,
                "menu 0: the server holds minecraft:diamond, the client minecraft:dirt");
    }

    @Test
    void failsWhenTheClientCountsWrong() {
        fails(Fault.COUNT_IS_ALWAYS_ONE, menu::itemsMatch, "menu 8: the server holds 3 of them, the client 1");
    }

    @Test
    void failsWhenTheLoreIsMissingFromTheTooltip() {
        fails(Fault.LORE_IS_MISSING, menu::itemsMatch,
                "it is described as [First slot, Top left corner], but by the client [First slot]");
    }

    @Test
    void failsWhenTheHotbarIsNotNumberedFirst() {
        fails(Fault.HOTBAR_COMES_LAST, menu::itemsMatch, "player 0: the server holds");
    }

    @Test
    void failsWhenThePlayersSlotsAreMissing() {
        fails(Fault.PLAYER_SLOTS_ARE_MISSING, menu::itemsMatch, "the slot numbers");
    }

    @Test
    void passesWhenTheCursorFindsEverySlotAtItsCentre() {
        assertDoesNotThrow(menu::cursorFindsEverySlot);
    }

    @Test
    void failsWhenTheSlotsAreSaidToBeARowLower() {
        fails(Fault.SLOTS_ARE_A_ROW_TOO_LOW, menu::cursorFindsEverySlot, "at the centre of slot 0 (");
    }

    @Test
    void failsWhenTwoSlotNumbersAreSwapped() {
        fails(Fault.TWO_NUMBERS_ARE_SWAPPED, menu::cursorFindsEverySlot, "at the centre of slot 31 (");
    }

    @Test
    void failsWhenTheGameNeverPointsAtASlot() {
        fails(Fault.HOVERED_SLOT_IS_STUCK, menu::cursorFindsEverySlot, "90 problem(s)");
    }

    @Test
    void failsWhenTheHarnessDoesNotTellTheHoveredSlot() {
        world.client.reportsHoveredSlot = false;
        String message = assertThrows(SmokeException.class, menu::cursorFindsEverySlot).getMessage();
        assertTrue(message.contains("has no hoveredSlot"), message);
    }

    @Test
    void passesWhenTheNumbersAreDrawnOnTheSlots() {
        assertDoesNotThrow(() -> menu.annotationsMatch(out));
    }

    @Test
    void failsWhenTheAnnotatedSlotsAreNotThoseOfTheState() {
        fails(Fault.ANNOTATED_SLOTS_DIFFER, () -> menu.annotationsMatch(out),
                "the annotated slots against the state");
    }

    @Test
    void failsWhenTheSlotsAreAPixelOffInThePicture() {
        fails(Fault.SLOTS_ARE_A_PIXEL_OFF, () -> menu.annotationsMatch(out), "slot 0: the left edge at");
    }

    @Test
    void failsWhenASlotIsNotNumbered() {
        fails(Fault.ONE_SLOT_IS_NOT_NUMBERED, () -> menu.annotationsMatch(out), "nothing is drawn on slot 17");
    }

    @Test
    void failsWhenSomethingIsDrawnAwayFromTheSlots() {
        fails(Fault.SOMETHING_ELSE_IS_DRAWN, () -> menu.annotationsMatch(out),
                "25 pixels changed away from every slot, the first at 20,20");
    }

    @Test
    void failsWhenTheFileOnDiskWasDrawnOn() {
        fails(Fault.ORIGINAL_IS_DRAWN_ON, () -> menu.annotationsMatch(out), "slot 12: the left edge at");
    }

    @Test
    void closesTheMenuAndNoticesWhenItIsClosed() {
        menu.open();
        menu.close();
        assertDoesNotThrow(menu::close);
    }

    @Test
    void failsWhenAPlainItemIsNamedByItsId() {
        fails(Fault.PLAIN_ITEMS_ARE_NAMED_BY_THEIR_ID, menu::itemsMatch,
                "player 0: it is named Stone, but by the client minecraft:stone");
    }

    @Test
    void failsWhenTwoDrawnNumbersAreSwapped() {
        fails(Fault.TWO_DRAWN_NUMBERS_ARE_SWAPPED, () -> menu.annotationsMatch(out),
                "2 problem(s): [slot 45 is numbered '54', slot 54 is numbered '45']");
    }

    @Test
    void failsWhenEveryDrawnNumberIsOneTooHigh() {
        fails(Fault.DRAWN_NUMBERS_START_AT_ONE, () -> menu.annotationsMatch(out), "slot 0 is numbered '1'");
    }

    @Test
    void passesWhenLongTooltipsAreShortenedAndSaidToBe() {
        assertDoesNotThrow(menu::longTooltipsAreShortened);
    }

    @Test
    void writesLoreAsTheVersionReadsIt() {
        world.mc = "1.21.4";
        assertDoesNotThrow(() -> new MenuChecks(world.scene(), world.plan, "Diagnose 1").longTooltipsAreShortened());
        assertTrue(world.first.log.stream().anyMatch(command -> command.contains("lore=[\"\\\"00x")),
                world.first.log.toString());
    }

    @Test
    void failsWhenAShortenedStateSaysItIsWhole() {
        fails(Fault.SHORTENED_STATE_SAYS_IT_IS_WHOLE, menu::longTooltipsAreShortened, "'truncated' in the state");
    }

    @Test
    void failsWhenAShortenedStateDoesNotSayHow() {
        fails(Fault.SHORTENED_STATE_DOES_NOT_SAY_HOW, menu::longTooltipsAreShortened, "'shortened' is null");
    }

    @Test
    void failsWhenAShortenedTooltipLosesItsBeginning() {
        fails(Fault.SHORTENED_TOOLTIPS_KEEP_THE_END, menu::longTooltipsAreShortened,
                "the tooltips are not the first lines of the real ones");
    }

    @Test
    void failsWhenSlotsAreLeftOutInsteadOfTooltipLines() {
        fails(Fault.SLOTS_ARE_LEFT_OUT_INSTEAD, menu::longTooltipsAreShortened, "the slot numbers");
    }
}
