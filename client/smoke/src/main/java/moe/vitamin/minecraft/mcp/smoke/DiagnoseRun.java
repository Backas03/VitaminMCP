package moe.vitamin.minecraft.mcp.smoke;

import static moe.vitamin.minecraft.mcp.smoke.Checks.require;
import static moe.vitamin.minecraft.mcp.smoke.Scene.requireNone;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Supplier;

final class DiagnoseRun {

    record Site(String session, Transport server, int gamePort, int agentPort) {
    }

    interface ReadOnlyServer {
        void during(Consumer<Site> visit) throws IOException;
    }

    static final List<String> FEATURES = List.of("screenshot", "annotate", "state", "diagnostics", "wait");
    static final int MOST_BYTES = 25 * 1024;

    private final Spec spec;
    private final Launcher launcher;
    private final Supplier<Mcp> servers;
    private final Path out;
    private final Path marker;
    private final MenuPlan menu;
    private final SmokeRun.Timeouts timeouts;
    private final Scene.Patience patience;
    private final String mc;
    private final Checks checks = new Checks();
    private final Stall stall = Stall.noted(checks::running, checks::note);
    private final String nonce = UUID.randomUUID().toString().substring(0, 8);
    private final String secret = "ticket" + UUID.randomUUID().toString().replace("-", "");

    DiagnoseRun(Spec spec, Launcher launcher, Supplier<Mcp> servers, Path out, Path marker, MenuPlan menu,
            SmokeRun.Timeouts timeouts, Scene.Patience patience, String mc) {
        this.spec = spec;
        this.launcher = launcher;
        this.servers = servers;
        this.out = out;
        this.marker = marker;
        this.menu = menu;
        this.timeouts = timeouts;
        this.patience = patience;
        this.mc = mc;
    }

    Checks checks() {
        return checks;
    }

    void run(Site first, PackHost host, int closedPort, ReadOnlyServer readOnly) {
        checks.run("client", () -> {
            try (RunningClient client = stall.arrived(first.server().joins(), spec.text("server", "username"),
                            () -> launcher.start(new Launch("diagnose", spec.text("server", "username"),
                                    "127.0.0.1:" + first.gamePort(), marker, null)),
                            started -> arrive(first, started));
                    Overheard mcp = new Overheard(servers.get())) {
                game(first, client).warmUp();
                checks.run("helloListsWhatTheModCanDo", () -> {
                    Object features = client.control().hello().get("features");
                    require(Json.array(features).containsAll(FEATURES),
                            "hello lists " + Json.write(features) + ", expected " + FEATURES);
                });
                Scene scene = scene(first, client, mcp, false);
                ScenarioChecks scenarios = new ScenarioChecks(scene, nonce);
                hud(new HudChecks(scene));
                menu(new MenuChecks(scene, menu, "Diagnose " + nonce));
                PackChecks packs = new PackChecks(scene, host, secret);
                packs(packs, closedPort);
                checks.run("failedScenarioKeepsAPictureAndTheClientLog", scenarios::failureKeepsEvidence);
                checks.run("logPagesFollowTheCursor", scenarios::logPagesInOrder);
                checks.run("failedReloadIsReportedAndRecoveredFrom", packs::failedReload);
                checks.run("readOnlyServer", () -> readOnly.during(site -> readOnly(first, site, client, mcp)));
                checks.run("packTicketStaysOutOfEveryAnswer", () -> {
                    packs.asked(PackChecks.WORKING);
                    packs.asked(PackChecks.MISSING_TEXTURE);
                    packs.asked(PackChecks.INVALID_JSON);
                    packs.asked(PackChecks.MISSING_ITEM_AND_FONT);
                    packs.asked(PackChecks.FILTERED_DEFAULT_FONT);
                    requireNone("an answer holds the ticket in the pack's address", mcp.answersWith(secret));
                });
                checks.run("clientAnswersFitTheBudget", () -> {
                    int largest = mcp.largest("client_inspect");
                    checks.note("largestClientAnswer", largest);
                    require(largest <= MOST_BYTES, "a client_inspect answer took " + largest
                            + " bytes, more than " + MOST_BYTES);
                    require(largest > MOST_BYTES / 2, "the largest client_inspect answer took only " + largest
                            + " bytes, so nothing came near the limit of " + MOST_BYTES);
                });
            }
        });
    }

    private void hud(HudChecks hud) {
        checks.run("hudShowsWhatTheServerSent", hud::shows);
        checks.run("hudDropsWhatIsNoLongerOnScreen", hud::forgets);
        checks.run("positionMatchesTheServer", hud::position);
    }

    private void menu(MenuChecks menu) {
        checks.run("scenarioRunsToTheEndWithoutBots", menu::runsWithoutBots);
        checks.run("itemsMatchTheServer", menu::itemsMatch);
        checks.run("cursorPointsAtEverySlot", menu::cursorFindsEverySlot);
        checks.run("annotatedSlotsMatchTheState", () -> menu.annotationsMatch(out.resolve("extra")));
        checks.run("longTooltipsAreShortenedAndSaidToBe", menu::longTooltipsAreShortened);
        checks.run("menuCloses", menu::close);
    }

    private void packs(PackChecks packs, int closedPort) {
        checks.run("workingPackHasNoProblems", packs::working);
        checks.run("missingTextureIsReported", packs::missingTexture);
        checks.run("brokenJsonIsReported", packs::invalidJson);
        checks.run("unreachablePackIsReported", () -> packs.unreachable(closedPort));
        checks.run("drawnProblemsEndWithThePackThatHadThem", packs::drawnProblemsEndWithThePack);
        if (!McVersion.hasItemModels(mc)) {
            checks.skip("drawnProblemsEndWithThePackThatHadThem (a missing item model)",
                    "items name their model from 1.21.2 on");
        }
        checks.skip("missingTextureIsReported (a #texture that no model names)",
                "no pack here has such a model");
    }

    private void readOnly(Site first, Site site, RunningClient client, Mcp mcp) {
        try {
            first.server().run(List.of("transfer 127.0.0.1 " + site.gamePort() + " "
                    + spec.text("server", "username")));
            arrive(site, client);
        } catch (IOException e) {
            throw new SmokeException("the client never arrived on the read-only server: " + e);
        }
        Scene scene = scene(site, client, mcp, true);
        ScenarioChecks scenarios = new ScenarioChecks(scene, nonce);
        MenuChecks menu = new MenuChecks(scene, this.menu, "Look " + nonce);
        checks.run("readOnlyAgentRunsAScenarioThatOnlyReads", () -> scenarios.readsWithoutWriting(menu));
        checks.run("readOnlyAgentRunsNothingOfAScenarioWithAConsoleStep", scenarios::writesNothing);
        checks.run("readOnlyAgentRunsNothingOfAScenarioWithAnUnknownStep", scenarios::runsNothingItDoesNotKnow);
        checks.run("kickReasonIsReported", scenarios::kickReason);
    }

    private void arrive(Site site, RunningClient client) throws IOException {
        String player = spec.text("server", "username");
        site.server().awaitPlayer(player);
        SmokeRun game = game(site, client);
        game.join(player);
        game.prepare(player);
    }

    private SmokeRun game(Site site, RunningClient client) {
        return new SmokeRun(spec, site.server(), client.control(), out, client::alive, timeouts);
    }

    private Scene scene(Site site, RunningClient client, Mcp mcp, boolean readOnly) {
        Map<String, Object> started = Sessions.open(mcp, site.session(), site.agentPort());
        checks.run("session" + (readOnly ? "OfTheReadOnlyAgent" : "") + "OpensWithoutABotRunner", () -> {
            require(Boolean.FALSE.equals(Json.at(started, "bots", "available")),
                    "the session has bots, so it proves nothing about one without: " + started.get("bots"));
            require(Boolean.valueOf(readOnly).equals(Json.at(started, "server", "readOnly")),
                    "the agent says readOnly is " + Json.at(started, "server", "readOnly"));
        });
        return new Scene(spec, site.server(), client, new Inspector(mcp, site.session()),
                new Shots(out.resolve("home").resolve("shots")), patience, mc);
    }
}
