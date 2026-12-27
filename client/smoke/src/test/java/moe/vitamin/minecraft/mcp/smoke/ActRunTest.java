package moe.vitamin.minecraft.mcp.smoke;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.time.Duration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import moe.vitamin.minecraft.mcp.smoke.FakeGame.Fault;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class ActRunTest extends ActRunFixture {

    @Test
    void passesEveryCheckAgainstAGameThatBehaves() {
        Checks checks = linux();
        assertEquals(List.of(), checks.failed(), checks.results().toString());
        assertEquals(40, checks.results().size(), checks.results().toString());
        assertEquals(List.of("act", "act-rebound"), game.started);
    }

    @Test
    void startsTheGameOnceMoreWhenTheServerStallsItsJoin() {
        game.stallingStarts.add(1);

        Checks checks = act(new ActRun.Plan(false, false, "1.21.8"));

        assertEquals(List.of(), checks.failed(), checks.results().toString());
        assertEquals(List.of("act", "act"), game.started);
        assertEquals(Map.of("check", "client", "reason", ServerLines.stalls("MarkerClient")),
                checks.notes().get(Stall.NOTE));
    }

    @Test
    void failsWhenTheServerStallsTheJoinOfTheSecondGameToo() {
        game.stallingStarts.addAll(List.of(1, 2));

        Checks checks = act(new ActRun.Plan(false, false, "1.21.8"));

        assertEquals(List.of("client"), checks.failed(), checks.results().toString());
        assertEquals(List.of("act", "act"), game.started);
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
        Checks reduced = act(new ActRun.Plan(false, false, "1.21.8"));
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

    @ParameterizedTest
    @CsvSource({"1.21.6", "1.21.7", "1.21.11", "26.1.2"})
    void leavesNothingOutOnLinuxWhereAServerHasDialogs(String mc) {
        Checks checks = act(ActRun.Plan.of(mc, "Linux"));
        assertEquals(List.of(), checks.failed(), checks.results().toString());
        assertEquals(40, checks.results().size(), checks.results().toString());
        assertEquals(Map.of(), checks.skipped());
        assertEquals("a dialog", checks.notes().get("linkShownIn"));
    }

    @ParameterizedTest
    @CsvSource({"1.21.1", "1.21.3", "1.21.4", "1.21.5"})
    void leavesOnlyTheDialogOutOnLinuxWhereAServerHasNone(String mc) {
        Checks checks = act(ActRun.Plan.of(mc, "Linux"));
        assertEquals(List.of(), checks.failed(), checks.results().toString());
        assertEquals(39, checks.results().size(), checks.results().toString());
        assertEquals(Map.of("dialogButtonReachesTheServer", "servers have dialogs from 1.21.6 on"),
                checks.skipped());
        assertEquals("the chat", checks.notes().get("linkShownIn"));
        assertTrue(game.commands.stream().noneMatch(command -> command.startsWith("dialog ")),
                game.commands.toString());
    }

    @ParameterizedTest
    @CsvSource({"THE_LINK_OPENS", "THE_LINK_OPENS_THOUGH_REFUSED", "THE_STAND_IN_IS_NOT_ON_THE_PATH"})
    void failsTheLinkInTheChatOfAVersionWithoutDialogs(Fault fault) {
        game.with(fault);
        Checks checks = act(ActRun.Plan.of("1.21.1", "Linux"));
        assertEquals(List.of("linkDoesNotLeaveTheGame"), checks.failed(), checks.results().toString());
    }

    @Test
    void writesALinkInTheChatAsTheVersionReadsIt() {
        for (String mc : List.of("1.21.1", "1.21.4")) {
            assertEquals(Map.of("action", "open_url", "value", ActChecks.LINK),
                    Json.object(Json.parse(ActChecks.chatLink(mc))).get("clickEvent"), mc);
        }
        assertEquals(Map.of("action", "open_url", "url", ActChecks.LINK),
                Json.object(Json.parse(ActChecks.chatLink("1.21.5"))).get("click_event"));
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
        act(ActRun.Plan.of("26.1.2", "Linux"));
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
    void runsTheFullPlanOnLinuxAndWithTheProductVersionOnWindows() {
        for (String mc : List.of("1.21.1", "1.21.5", "1.21.8", "1.21.11", "26.1.2")) {
            assertEquals(new ActRun.Plan(true, true, mc), ActRun.Plan.of(mc, "Linux"));
        }
        assertEquals(new ActRun.Plan(true, false, "1.21.8"), ActRun.Plan.of("1.21.8", "Windows Server 2025"));
        assertEquals(new ActRun.Plan(false, false, "1.21.8"), ActRun.Plan.of("1.21.8", "Mac OS X"));
        assertEquals(new ActRun.Plan(false, false, "26.1.2"), ActRun.Plan.of("26.1.2", "Windows Server 2025"));
    }
}
