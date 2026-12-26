package moe.vitamin.minecraft.mcp.smoke;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import moe.vitamin.minecraft.mcp.smoke.FakeGame.Fault;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class ActRunTest {

    @TempDir
    Path out;

    private FakeGame game;

    @BeforeEach
    void start() throws IOException {
        game = new FakeGame(out);
    }

    @AfterEach
    void stop() {
        game.client.close();
    }

    private Checks act(ActRun.Plan plan) {
        ActRun run = new ActRun(Screens.spec(), game, () -> game, out, Path.of("pack.zip"), game.configs(),
                client -> game.desktop, plan.linux() ? game : null, plan.linux() ? game.trap() : null, plan, 2,
                new SmokeRun.Timeouts(Duration.ofSeconds(5), Duration.ofSeconds(5), Duration.ofSeconds(5)),
                new Scene.Patience(Duration.ofSeconds(2), Duration.ofMillis(700), Duration.ofSeconds(1)));
        run.run(new DiagnoseRun.Site("act", game, 25565, 25595), game.log(),
                visit -> visit.accept(new DiagnoseRun.Site("read-only", game, 25566, 25596)));
        return run.checks();
    }

    private Checks linux() {
        return act(new ActRun.Plan(true, true, "1.21.8"));
    }

    @Test
    void passesEveryCheckAgainstAGameThatBehaves() {
        Checks checks = linux();
        assertEquals(List.of(), checks.failed(), checks.results().toString());
        assertEquals(40, checks.results().size(), checks.results().toString());
        assertEquals(List.of("act", "act-rebound"), game.started);
    }

    @Test
    void aGameThatDrawsSlowlyIsNotTakenForOneWithAScreenOpen() {
        game.client.statesBehindAnInput = 3;

        Checks checks = linux();

        assertEquals(List.of(), checks.failed(), checks.results().toString());
    }

    @Test
    void namesEveryCheckItDidNotRunOutsideTheFullPlan() throws IOException {
        Checks full = linux();
        game.client.close();
        out = out.resolve("again");
        game = new FakeGame(out);
        Checks reduced = act(new ActRun.Plan(false, true, "26.1.2"));
        Set<String> named = new HashSet<>(reduced.results().keySet());
        named.addAll(reduced.skipped().keySet());
        assertEquals(full.results().keySet(), named);
        assertEquals(Map.of(), full.skipped());
    }

    @Test
    void saysWhatWasNotRunWhereNoHumanCanBeImitated() {
        Checks checks = act(new ActRun.Plan(true, false, "1.21.8"));
        assertEquals(List.of("linkDoesNotLeaveTheGame (the system's opener)", "slotOffTheScreenFails",
                        "slotUnderTheRecipeBookFails", "clickOnADownscaledNumberedPictureHitsTheSlot",
                        "heldShiftLeavesAPlainClickPlain", "heldWalkKeyIsIgnoredWhileActingAndNotStuckAfter",
                        "humanEscapeStopsTheActionAndLocksOutEveryHolder"),
                List.copyOf(checks.skipped().keySet()));
    }

    @Test
    void saysSoWhenATrappedCursorCouldNotBeLookedFor() {
        game.desktop.movable = false;
        Checks checks = linux();
        assertEquals(List.of("actingWithoutFocusLeavesTheCursorAlone (a trapped cursor)"),
                List.copyOf(checks.skipped().keySet()), checks.results().toString());
    }

    @Test
    void runsTheChecksEveryVersionShouldPassOnLinux() {
        Checks checks = act(new ActRun.Plan(false, true, "26.1.2"));
        assertEquals(List.of(), checks.failed(), checks.results().toString());
        assertEquals(List.of("helloAndToolsOfferAct", "menuScenarioReachesTheServerAndChangesThePicture",
                        "rightClickReachesTheServer",
                        "clicksOfACancelledMenuReachTheirOwnSlots", "typedTextReachesTheAnvil", "scrollReachesTheServer",
                        "lookReachesTheServer", "actingWithoutFocusLeavesTheCursorAlone",
                        "shiftClickIsRecordedAsShiftLeft", "signTextReachesTheServer",
                        "dialogButtonReachesTheServer", "breakBlockBreaksTheBlock",
                        "protectedBlockIsNotReportedBroken", "stackPickedUpByOneCallLandsInAnotherSlot", "client"),
                List.copyOf(checks.results().keySet()));
    }

    @ParameterizedTest
    @CsvSource({"1.21.1", "1.21.5"})
    void leavesTheDialogOutWhereAServerHasNone(String mc) {
        Checks checks = act(new ActRun.Plan(false, true, mc));
        assertEquals(List.of(), checks.failed(), checks.results().toString());
        assertEquals("servers have dialogs from 1.21.6 on", checks.skipped().get("dialogButtonReachesTheServer"));
    }

    @Test
    void runsOnlyTheBasicsAndTheCursorCheckOnMac() {
        Checks checks = act(new ActRun.Plan(false, false, "1.21.8"));
        assertEquals(List.of(), checks.failed(), checks.results().toString());
        assertEquals(10, checks.results().size(), checks.results().toString());
        assertEquals("passed", checks.results().get("packetMenuScenarioGetsThePluginsAnswer"));
        assertEquals(false, checks.skipped().containsKey("packetMenuScenarioGetsThePluginsAnswer"));
    }

    @Test
    void keepsAPictureOfTheDialogAndOfTheAnvil() {
        linux();
        for (String name : List.of("dialog", "anvil")) {
            assertTrue(Files.isRegularFile(out.resolve("home/pictures/" + name + ".png")), name);
        }
    }

    @Test
    void leavesTheHumanChecksOutWhereNoHumanCanBeImitatedAndSaysSo() {
        Checks checks = act(new ActRun.Plan(true, false, "1.21.8"));
        assertEquals(List.of(), checks.failed(), checks.results().toString());
        assertEquals(34, checks.results().size(), checks.results().toString());
        assertEquals(false, checks.notes().get("humanInput"));
    }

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

    @ParameterizedTest
    @CsvSource({
        "CLICKS_NEVER_REACH_THE_SERVER, menuScenarioReachesTheServerAndChangesThePicture",
        "ANVIL_DROPS_TEXT, typedTextReachesTheAnvil",
        "BREAK_DOES_NOTHING, breakBlockBreaksTheBlock",
        "LEVER_STAYS, rightClickReachesTheServer",
    })
    void failsTheBasicCheckThatGuardsWhatIsBroken(Fault fault, String check) {
        game.with(fault);
        Checks checks = linux();
        assertTrue(checks.failed().contains(check), fault + ": " + checks.results());
    }

    @Test
    void runsDeleteAndCancelWhereNoHumanCanBeImitated() {
        Checks checks = act(new ActRun.Plan(true, false, "1.21.8"));
        assertTrue(checks.results().keySet().containsAll(List.of("deleteStopsTheActionAndReleasesKeys",
                "cancelledToolCallStopsTheAction")), checks.results().toString());
    }

    @Test
    void installsAStandInThatRecordsWhatItIsAskedToOpen() throws IOException {
        LinkTrap trap = new LinkTrap(out.resolve("stand-in"));
        trap.install();
        assertEquals("", trap.what());
        String script = Files.readString(trap.directory().resolve("xdg-open"));
        assertTrue(script.startsWith("#!/bin/sh\n") && script.contains(trap.opened().toAbsolutePath().toString()),
                script);
    }

    @Test
    void putsTheStandInBeforeEverythingElseOnThePath() {
        Map<String, String> environment = new HashMap<>(Map.of("PATH", "usual"));
        GradleLauncher.putFirst(environment, out);
        assertEquals(out.toAbsolutePath() + File.pathSeparator + "usual", environment.get("PATH"));
    }

    @ParameterizedTest
    @CsvSource({
        "1.21.1, gamerule fallDamage false, gamerule doMobSpawning false, gamerule doImmediateRespawn true",
        "1.21.8, gamerule fallDamage false, gamerule doMobSpawning false, gamerule doImmediateRespawn true",
        "1.21.11, gamerule fall_damage false, gamerule spawn_mobs false, gamerule immediate_respawn true",
        "26.1.2, gamerule fall_damage false, gamerule spawn_mobs false, gamerule immediate_respawn true",
    })
    void namesEveryGameRuleAsTheVersionDoes(String mc, String fall, String mobs, String respawn) {
        assertEquals(List.of(fall, mobs, respawn), List.of(GameRule.FALL_DAMAGE.set(mc, false),
                GameRule.MOB_SPAWNING.set(mc, false), GameRule.IMMEDIATE_RESPAWN.set(mc, true)));
    }

    @Test
    void preparesANewerServerWithItsOwnGameRuleNames() {
        act(new ActRun.Plan(false, true, "26.1.2"));
        assertTrue(game.commands.containsAll(List.of("gamerule fall_damage false", "gamerule spawn_mobs false")),
                game.commands.toString());
    }

    @Test
    void sendsTheKeysAgainWhileTheGameIsLoadingResources() {
        AtomicInteger refusals = new AtomicInteger(2);
        game.client.inputRefusal = () -> refusals.getAndDecrement() > 0 ? loading() : null;
        game.client.control().inputOnceLoaded(Duration.ofSeconds(5), List.of());
        assertEquals(1, game.client.inputs.size());
    }

    @Test
    void takesNoOtherRefusalOfTheKeysForLoading() {
        game.client.inputRefusal = () -> new ClientControl.Response(409,
                "{\"error\":\"input_ignored\",\"message\":\"Nothing on screen takes text now.\"}");
        assertThrows(Refused.class, () -> game.client.control().inputUnlessLoading(List.of()));
    }

    private static ClientControl.Response loading() {
        return new ClientControl.Response(409, "{\"error\":\"input_ignored\",\"message\":\"" + ClientControl.LOADING
                + " and takes no input until that is done.\"}");
    }

    @Test
    void leavesNoScreenBehindThatWouldFailTheNextCheck() {
        game.with(Fault.DIALOG_BUTTON_DOES_NOTHING);
        Checks checks = linux();
        assertEquals(List.of("dialogButtonReachesTheServer"), checks.failed(), checks.results().toString());
    }

    @Test
    void countsOnlyTheLimeOfASlot() {
        BufferedImage picture = Screens.solid(new Color(94, 168, 24), 10, 10);
        assertEquals(1.0, ActChecks.limeShare(picture, new MenuPicture.Area(0, 0, 0, 10, 10)));
        assertEquals(0.0, ActChecks.limeShare(Screens.solid(new Color(0x8B8B8B), 10, 10),
                new MenuPicture.Area(0, 0, 0, 10, 10)));
    }

    @Test
    void runsTheFullPlanOnlyOnTheProductVersionOutsideMac() {
        assertEquals(new ActRun.Plan(true, true, "1.21.8"), ActRun.Plan.of("1.21.8", "Linux"));
        assertEquals(new ActRun.Plan(true, false, "1.21.8"), ActRun.Plan.of("1.21.8", "Windows Server 2025"));
        assertEquals(new ActRun.Plan(false, false, "1.21.8"), ActRun.Plan.of("1.21.8", "Mac OS X"));
        assertEquals(new ActRun.Plan(false, true, "26.1.2"), ActRun.Plan.of("26.1.2", "Linux"));
    }
}
