package moe.vitamin.minecraft.mcp.smoke;

import static moe.vitamin.minecraft.mcp.smoke.Checks.require;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;

final class ActRun {

    static final String CLIENT = "act";
    static final String REBOUND = "act-rebound";
    static final Map<String, String> REBOUND_KEYS = Map.of(
            "key_key.chat", "key.keyboard.keypad.1",
            "key_key.use", "key.keyboard.keypad.2",
            "key_key.attack", "key.keyboard.keypad.3",
            "key_key.inventory", "key.keyboard.keypad.4");
    private static final String DATA_VERSION = "version:4440";

    record Plan(boolean full, boolean linux, String mc) {

        static Plan of(String mc, String system) {
            String name = system.toLowerCase(java.util.Locale.ROOT);
            boolean linux = name.startsWith("linux");
            return new Plan(linux || mc.equals("1.21.8") && !name.startsWith("mac"), linux, mc);
        }
    }

    private final Spec spec;
    private final Launcher launcher;
    private final Supplier<Mcp> servers;
    private final Path out;
    private final Path marker;
    private final Function<String, ModConfigFile> configs;
    private final Function<RunningClient, Desktop> desktops;
    private final Hands hands;
    private final LinkTrap trap;
    private final Plan plan;
    private final int shortestLockout;
    private final SmokeRun.Timeouts timeouts;
    private final Scene.Patience patience;
    private final Checks checks = new Checks();
    private final Stall stall = Stall.noted(checks::running, checks::note);
    private final String nonce = UUID.randomUUID().toString().substring(0, 8);

    ActRun(Spec spec, Launcher launcher, Supplier<Mcp> servers, Path out, Path marker,
            Function<String, ModConfigFile> configs, Function<RunningClient, Desktop> desktops, Hands hands,
            LinkTrap trap, Plan plan, int shortestLockout, SmokeRun.Timeouts timeouts, Scene.Patience patience) {
        this.spec = spec;
        this.launcher = launcher;
        this.servers = servers;
        this.out = out;
        this.marker = marker;
        this.configs = configs;
        this.desktops = desktops;
        this.hands = hands;
        this.trap = trap;
        this.plan = plan;
        this.shortestLockout = shortestLockout;
        this.timeouts = timeouts;
        this.patience = patience;
    }

    Checks checks() {
        return checks;
    }

    void run(DiagnoseRun.Site first, Path serverLog, DiagnoseRun.ReadOnlyServer readOnly) {
        checks.note("full", plan.full());
        checks.note("humanInput", plan.full() && plan.linux());
        checks.run("client", () -> {
            try (RunningClient client = arrived(CLIENT, first, Map.of());
                    Mcp mcp = servers.get()) {
                ActStage stage = stage(first, serverLog, client, mcp, CLIENT);
                ActChecks act = new ActChecks(stage, nonce);
                ActHumanChecks human = new ActHumanChecks(stage, act, hands, shortestLockout);
                checks.run("helloAndToolsOfferAct", act::listed);
                basics(act);
                cursor(human, client);
                full(act);
                human(human);
                check(notFull(), "secondCallerGetsBusy", act::secondCallerIsBusy);
                check(notFull(), "controlOffRefusesAndNamesTheModConfig", act::controlOffIsNamed);
                check(noHuman(), "humanEscapeStopsTheActionAndLocksOutEveryHolder", human::escapeStopsAndLocksOut);
                if (notFull() == null) {
                    checks.run("readOnlyServer", () -> readOnly.during(site -> readOnly(first, site, client, mcp)));
                } else {
                    List.of("readOnlyServer", "readOnlyServerRefusesAndSaysReadOnly", "bothBlocksAreNamedAtOnce")
                            .forEach(name -> checks.skip(name, notFull()));
                }
            }
            check(notFull(), "reboundKeysRunTheSameScenario", () -> rebound(first, serverLog));
        });
    }

    private String notFull() {
        return plan.full() ? null : "only Linux, and Windows with 1.21.8, runs the full plan";
    }

    private String noDialogs() {
        if (notFull() != null) {
            return notFull();
        }
        return McVersion.hasDialogs(plan.mc()) ? null : "servers have dialogs from 1.21.6 on";
    }

    private String noHuman() {
        if (notFull() != null) {
            return notFull();
        }
        return plan.linux() ? null : "a human at the game is imitated with xdotool, which is for Linux only";
    }

    private void check(String whyNot, String name, Checks.Body body) {
        if (whyNot == null) {
            checks.run(name, body);
        } else {
            checks.skip(name, whyNot);
        }
    }

    private void basics(ActChecks act) {
        checks.run("menuScenarioReachesTheServerAndChangesThePicture", act::menuScenario);
        checks.run("rightClickReachesTheServer", act::rightClick);
        checks.run("clicksOfACancelledMenuReachTheirOwnSlots", act::clicksOfACancelledMenu);
        checks.run("typedTextReachesTheAnvil", act::anvil);
        checks.run("scrollReachesTheServer", act::scroll);
        checks.run("lookReachesTheServer", act::look);
    }

    private void cursor(ActHumanChecks human, RunningClient client) {
        checks.run("actingWithoutFocusLeavesTheCursorAlone", () -> {
            try (Desktop desktop = desktops.apply(client)) {
                if (!human.cursorStaysWithoutFocus(desktop)) {
                    checks.skip("actingWithoutFocusLeavesTheCursorAlone (a trapped cursor)",
                            "the real pointer could not be moved before the action either");
                }
            }
        });
    }

    private void full(ActChecks act) {
        checks.run("packetMenuScenarioGetsThePluginsAnswer", act::packetMenuScenario);
        check(notFull(), "shiftClickIsRecordedAsShiftLeft", act::shiftClick);
        check(notFull(), "signTextReachesTheServer", act::sign);
        check(noDialogs(), "dialogButtonReachesTheServer", act::dialog);
        check(notFull(), "breakBlockBreaksTheBlock", act::breaks);
        check(notFull(), "protectedBlockIsNotReportedBroken", act::protectedBlock);
        check(notFull(), "blockOutOfReachFails", act::farBlock);
        check(notFull(), "entityBehindAWallFails", act::entityBehindAWall);
        check(notFull(), "textWithoutAScreenIsIgnored", act::textWithoutAScreen);
        check(notFull(), "textWithAChestOpenIsIgnored", act::textInAChest);
        check(notFull(), "attackInTheSameTickAsAMissIsIgnored", act::attackInTheSameTick);
        check(notFull(), "attackThreeTicksAfterAMissLands", act::attackThreeTicksAfterAMiss);
        check(notFull(), "failedActionLeavesNoKeyDown", act::failureLeavesNoKeyDown);
        check(notFull(), "stackPickedUpByOneCallLandsInAnotherSlot", act::stackMovesBetweenSlots);
        check(notFull(), "dropKeyWithAnItemOnTheCursorIsIgnored", act::dropWithAnItemOnTheCursor);
        check(notFull(), "linkDoesNotLeaveTheGame", () -> act.linkStaysInTheGame(trap, hands));
        if (notFull() == null) {
            checks.note("linkShownIn", McVersion.hasDialogs(plan.mc()) ? "a dialog" : "the chat");
        }
        if (notFull() == null && trap == null) {
            checks.skip("linkDoesNotLeaveTheGame (the system's opener)",
                    "there is no stand-in for it outside Linux, so only the mod's refusal was checked");
        }
        check(notFull(), "controlTurnedOffStopsTheWalk", act::controlTurnedOffStops);
        check(notFull(), "deleteStopsTheActionAndReleasesKeys", act::deleteStops);
        check(notFull(), "cancelledToolCallStopsTheAction", act::cancelledCallStops);
    }

    private void human(ActHumanChecks human) {
        check(noHuman(), "slotOffTheScreenFails", human::slotOffTheScreen);
        check(noHuman(), "slotUnderTheRecipeBookFails", human::slotUnderTheRecipeBook);
        check(noHuman(), "clickOnADownscaledNumberedPictureHitsTheSlot", human::downscaledPicture);
        check(noHuman(), "heldShiftLeavesAPlainClickPlain", human::heldShift);
        check(noHuman(), "heldWalkKeyIsIgnoredWhileActingAndNotStuckAfter", human::heldWalkKey);
    }

    private void readOnly(DiagnoseRun.Site first, DiagnoseRun.Site site, RunningClient client, Mcp mcp) {
        try {
            first.server().run(List.of("transfer 127.0.0.1 " + site.gamePort() + " "
                    + spec.text("server", "username")));
            arrive(site, client);
        } catch (IOException e) {
            throw new SmokeException("the client never arrived on the read-only server: " + e);
        }
        ActChecks act = new ActChecks(stage(site, null, client, mcp, CLIENT), nonce);
        checks.run("readOnlyServerRefusesAndSaysReadOnly", act::readOnlyIsNamed);
        checks.run("bothBlocksAreNamedAtOnce", act::bothBlocksAreNamed);
    }

    private void rebound(DiagnoseRun.Site first, Path serverLog) throws IOException {
        try (RunningClient client = arrived(REBOUND, first, REBOUND_KEYS);
                Mcp mcp = servers.get()) {
            ActStage stage = stage(first, serverLog, client, mcp, REBOUND);
            requireRebound(stage);
            ActChecks act = new ActChecks(stage, nonce);
            act.menuScenario();
            act.rightClick();
            act.breaks();
        }
    }

    private void requireRebound(ActStage stage) {
        stage.reset();
        stage.control().input(List.of(press(REBOUND_KEYS.get("key_key.chat")), Map.of("type", "wait", "ticks", 5)));
        stage.control().awaitNextFrame();
        require(stage.scene().screen() != null, "the client was not started with the rebound keys: "
                + "the new chat key opens nothing, so marker.options is not honoured");
        stage.closeScreens();
        for (String action : List.of("key.use", "key.inventory", "key.attack")) {
            ClientControl.Response pressed =
                    stage.walker().act(Walker.holder(), 0, List.of(Walker.press(action, 1)));
            require(pressed.status() == 200, "the rebound " + action + " cannot be pressed; if two actions "
                    + "are bound to one key, choose another in REBOUND_KEYS: " + pressed.body());
            stage.closeScreens();
        }
    }

    private static Map<String, Object> press(String key) {
        return Map.of("type", "press", "key", key, "ticks", 1);
    }

    private RunningClient arrived(String run, DiagnoseRun.Site site, Map<String, String> keys) throws IOException {
        return stall.arrived(site.server().joins(), spec.text("server", "username"),
                () -> start(run, site, keys), client -> arrive(site, client));
    }

    private RunningClient start(String run, DiagnoseRun.Site site, Map<String, String> keys) {
        List<String> options = keys.isEmpty()
                ? List.of()
                : java.util.stream.Stream.concat(java.util.stream.Stream.of(DATA_VERSION),
                        keys.entrySet().stream().map(key -> key.getKey() + ":" + key.getValue()).sorted())
                        .toList();
        RunningClient client = launcher.start(new Launch(run, spec.text("server", "username"),
                "127.0.0.1:" + site.gamePort(), marker, null, options));
        try {
            configs.apply(run).apply(true, client, patience);
        } catch (RuntimeException e) {
            client.close();
            throw e;
        }
        return client;
    }

    private void arrive(DiagnoseRun.Site site, RunningClient client) throws IOException {
        String player = spec.text("server", "username");
        site.server().awaitPlayer(player);
        SmokeRun game = new SmokeRun(spec, site.server(), client.control(), out, client::alive, timeouts);
        game.join(player);
        site.server().run(List.of(GameRule.FALL_DAMAGE.set(plan.mc(), false),
                GameRule.MOB_SPAWNING.set(plan.mc(), false),
                "forceload add -16 -16 15 31", ActStage.FLOOR, "tp " + player + " 0.5 150 0.5 0 0"));
        site.server().awaitPlayerAt(player, 0.5, 150, 0.5);
    }

    private ActStage stage(DiagnoseRun.Site site, Path serverLog, RunningClient client, Mcp mcp, String run) {
        Sessions.open(mcp, site.session(), site.agentPort());
        Scene scene = new Scene(spec, site.server(), client, new Inspector(mcp, site.session()),
                new Shots(out.resolve("home").resolve("shots")), patience, plan.mc());
        return new ActStage(scene, mcp, site.session(), serverLog == null ? null : new ServerLog(serverLog),
                configs.apply(run));
    }
}
