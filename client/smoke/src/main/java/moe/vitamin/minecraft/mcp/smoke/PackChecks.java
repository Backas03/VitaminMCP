package moe.vitamin.minecraft.mcp.smoke;

import static moe.vitamin.minecraft.mcp.smoke.Checks.require;
import static moe.vitamin.minecraft.mcp.smoke.Scene.requireEqual;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

final class PackChecks {

    static final String WORKING = "/working.zip";
    static final String MISSING_TEXTURE = "/missing-texture.zip";
    static final String INVALID_JSON = "/invalid-json.zip";
    static final String MISSING_ITEM_AND_FONT = "/missing-item-and-font.zip";
    static final String FILTERED_DEFAULT_FONT = "/filtered-default-font.zip";

    private static final String LOADED = "successfully_loaded";
    private static final String FAILED = "failed_download";
    private static final String NOT_APPLIED = "failed_reload";
    private static final String RELOAD_FAILED = "reload_failed";
    private static final String CAUSE = "Default font failed to load";
    private static final String RECOVERY = "Caught error loading resourcepacks";
    private static final String PROMPT = "the use of a custom resource pack";
    private static final Set<String> FINISHED =
            Set.of(LOADED, "declined", FAILED, "invalid_url", NOT_APPLIED, "discarded");
    private static final long LONGEST_WAIT_MILLIS = 60_000;
    private static final int FRAMES = 5;

    private final Scene scene;
    private final PackHost host;
    private final String secret;

    PackChecks(Scene scene, PackHost host, String secret) {
        this.scene = scene;
        this.host = host;
        this.secret = secret;
    }

    static Map<String, byte[]> served(BrokenPacks packs) {
        return Map.of(
                WORKING, packs.working(),
                MISSING_TEXTURE, packs.missingTexture(),
                INVALID_JSON, packs.invalidJson(),
                MISSING_ITEM_AND_FONT, packs.missingItemAndFont(),
                FILTERED_DEFAULT_FONT, packs.filteredDefaultFont());
    }

    static String badge(String mc) {
        return McVersion.hasItemModels(mc)
                ? "minecraft:paper[minecraft:item_model=\"" + BrokenPacks.ITEM + "\"]"
                : "minecraft:paper";
    }

    static Set<String> drawnProblems(String mc) {
        Set<String> problems = new TreeSet<>(Set.of(
                "missing_font " + BrokenPacks.FONT, "missing_glyph " + BrokenPacks.GLYPH));
        if (McVersion.hasItemModels(mc)) {
            problems.add("missing_model " + BrokenPacks.ITEM);
        }
        return problems;
    }

    void working() {
        String address = host.url(WORKING);
        send(true, address + "?ticket=" + secret);
        accepted(address);
        waitForThePack();
        only(address, true, LOADED);
        requireEqual("the problems a working pack brings", Set.of(), problems());
    }

    void missingTexture() {
        loaded(MISSING_TEXTURE);
        requireEqual("the problems a missing texture brings",
                Set.of("missing_texture " + BrokenPacks.TEXTURE), problems());
    }

    void invalidJson() {
        loaded(INVALID_JSON);
        Set<String> problems = problems();
        require(problems.contains("invalid_json " + BrokenPacks.BROKEN_JSON),
                "expected invalid_json " + BrokenPacks.BROKEN_JSON + ", got " + problems);
        require(problems.stream().allMatch(problem ->
                        problem.startsWith("invalid_json ") || problem.startsWith("missing_model ")),
                "a file that cannot be read was also reported as something else: " + problems);
    }

    void unreachable(int closedPort) {
        String address = "http://127.0.0.1:" + Guard.port(closedPort) + "/pack.zip";
        String start = scene.inspector().endOfLog();
        send(false, address.replace("//", "//user:" + secret + "@") + "?ticket=" + secret + "#" + secret);
        long asked = System.nanoTime();
        Map<String, Object> waited = waitScenario();
        Duration took = Duration.ofNanos(System.nanoTime() - asked);
        require(Boolean.FALSE.equals(waited.get("passed")) && Json.write(waited).contains("pack_" + FAILED),
                "client_pack_loaded did not fail with pack_" + FAILED + ": " + Json.write(waited));
        require(took.toMillis() < loadMillis(),
                "client_pack_loaded used up its " + loadMillis() + " ms on a pack that had already failed");
        String[] wrong = {null};
        try {
            Await.until("the packs before it to be gone", scene.patience().loads(), () -> {
                scene.alive();
                wrong[0] = notOnly(address, false, FAILED);
                if (wrong[0] == null && !problems().isEmpty()) {
                    wrong[0] = "a pack that never arrived has the problems " + problems();
                }
                return wrong[0] == null ? true : null;
            });
        } catch (Await.TimedOut e) {
            throw new SmokeException(e.getMessage() + ": " + wrong[0]);
        }
        require(scene.inspector().pages(start, Inspector.MOST_LINES).stream()
                        .anyMatch(page -> Json.write(page.lines()).contains(address)),
                "the game's log does not name " + address + ", so nothing shows the query was taken out of it");
    }

    void drawnProblemsEndWithThePack() {
        String player = scene.player();
        String badge = badge(scene.mc());
        scene.server().run(List.of(
                "clear " + player,
                "gamemode creative " + player,
                "item replace entity " + player + " hotbar.0 with " + badge,
                "scoreboard objectives add drawn dummy {\"text\":\"Badge\",\"font\":\"" + BrokenPacks.FONT + "\"}",
                "scoreboard players set " + BrokenPacks.CHARACTER + " drawn 1",
                "scoreboard objectives setdisplay sidebar drawn"));
        try {
            on("the hotbar to be drawn", "entity @a[name=" + player + ",gamemode=creative]");
            on("the item in the hotbar", "items entity " + player + " hotbar.0 " + badge);
            loaded(MISSING_ITEM_AND_FONT);
            scene.drawFrames(FRAMES);
            requireEqual("the problems of an item without its model and a sidebar without its font and glyph",
                    drawnProblems(scene.mc()), problems());
            loaded(WORKING);
            scene.drawFrames(FRAMES);
            requireEqual("the problems left once a pack with that model, font and glyph was applied",
                    Set.of(), problems());
        } finally {
            scene.server().run(List.of(
                    "scoreboard objectives remove drawn",
                    "clear " + player,
                    "gamemode spectator " + player));
        }
    }

    void failedReload() {
        String address = host.url(FILTERED_DEFAULT_FONT);
        String start = scene.inspector().endOfLog();
        send(false, address + "?ticket=" + secret);
        Map<String, Object> waited = waitScenario();
        require(Boolean.FALSE.equals(waited.get("passed")) && Json.write(waited).contains("pack_" + NOT_APPLIED),
                "client_pack_loaded did not fail with pack_" + NOT_APPLIED + ": " + Json.write(waited));
        only(address, false, NOT_APPLIED);
        require(scene.inspector().pages(start, Inspector.MOST_LINES).stream()
                        .anyMatch(page -> Json.write(page.lines()).contains(RECOVERY)),
                "the game's log does not say '" + RECOVERY + "', so nothing shows that the reload failed");
        String failure = failure();
        require(failure != null && failure.contains(CAUSE),
                "expected '" + CAUSE + "' in the reload's 'failure', got " + failure);
        requireEqual("the problems a reload that failed brings",
                Set.of(RELOAD_FAILED + " " + IllegalStateException.class.getName()), problems());
        loaded(WORKING);
        requireEqual("the reload's 'failure' once another pack was applied", null, failure());
        requireEqual("the problems left once another pack was applied", Set.of(), problems());
    }

    private String failure() {
        return (String) Json.object(scene.inspector().diagnostics().get("reload")).get("failure");
    }

    private void on(String what, String condition) {
        require(scene.server().reaches(condition, scene.patience().answers()),
                "the server never had " + what + ": " + condition);
    }

    void asked(String path) {
        require(host.requests().stream().anyMatch(request ->
                        request.startsWith(path) && request.contains(secret)),
                "the game never asked for " + path + " with the ticket: " + host.requests());
    }

    private void loaded(String path) {
        String address = host.url(path);
        send(false, address + "?ticket=" + secret);
        waitForThePack();
        only(address, false, LOADED);
    }

    private void send(boolean required, String url) {
        scene.server().run(List.of("vmcppack " + scene.player() + " " + required + " " + url));
    }

    private void accepted(String address) {
        String[] last = {"nothing"};
        try {
            Await.until("the game to finish with " + address, scene.patience().loads(), () -> {
                String screen = scene.screen();
                if (screen != null && screen.contains(PROMPT)) {
                    scene.client().control().inputUnlessLoading(List.of(
                            Map.of("type", "press", "key", "key.keyboard.tab", "ticks", 1),
                            Map.of("type", "press", "key", "key.keyboard.enter", "ticks", 1)));
                    return null;
                }
                List<Map<String, Object>> packs = packs(scene.inspector().diagnostics());
                last[0] = "the screen " + screen + " and the packs " + Json.write(packs);
                return packs.stream().anyMatch(pack ->
                        address.equals(pack.get("url")) && FINISHED.contains(pack.get("status"))) ? true : null;
            });
        } catch (Await.TimedOut e) {
            throw new SmokeException(e.getMessage() + "; last seen " + last[0]);
        }
    }

    private void waitForThePack() {
        ScenarioChecks.passed(waitScenario(), 1);
    }

    private Map<String, Object> waitScenario() {
        return scene.inspector().scenario(List.of(
                Map.of("action", "client_pack_loaded", "timeoutMillis", loadMillis())));
    }

    private long loadMillis() {
        return Math.min(LONGEST_WAIT_MILLIS, scene.patience().loads().toMillis());
    }

    private void only(String address, boolean required, String status) {
        String wrong = notOnly(address, required, status);
        require(wrong == null, wrong);
    }

    private String notOnly(String address, boolean required, String status) {
        Map<String, Object> diagnostics = scene.inspector().diagnostics();
        List<Map<String, Object>> packs = packs(diagnostics);
        if (packs.size() != 1
                || !address.equals(packs.getFirst().get("url"))
                || !status.equals(packs.getFirst().get("status"))
                || !Boolean.valueOf(required).equals(packs.getFirst().get("required"))) {
            return "expected only " + address + ", " + status + " and required=" + required
                    + ", in 'packs': " + Json.write(packs);
        }
        return Boolean.FALSE.equals(Json.at(diagnostics, "reload", "running"))
                ? null
                : "the game is still reloading for " + address;
    }

    private Set<String> problems() {
        Set<String> problems = new TreeSet<>();
        for (Object element : Json.array(scene.inspector().diagnostics().get("problems"))) {
            Map<String, Object> problem = Json.object(element);
            if (RELOAD_FAILED.equals(problem.get("kind"))
                    || BrokenPacks.concerns(String.valueOf(problem.get("subject")))) {
                problems.add(problem.get("kind") + " " + problem.get("subject"));
            }
        }
        return problems;
    }

    private static List<Map<String, Object>> packs(Map<String, Object> diagnostics) {
        return Json.array(diagnostics.get("packs")).stream().map(Json::object).toList();
    }
}
