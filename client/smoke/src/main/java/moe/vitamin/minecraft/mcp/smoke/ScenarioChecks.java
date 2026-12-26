package moe.vitamin.minecraft.mcp.smoke;

import static moe.vitamin.minecraft.mcp.smoke.Checks.require;
import static moe.vitamin.minecraft.mcp.smoke.Scene.requireEqual;
import static moe.vitamin.minecraft.mcp.smoke.Scene.requireNone;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

final class ScenarioChecks {

    private static final int FAILS_AFTER_MILLIS = 5_000;
    private static final int TICKS_BETWEEN_LINES = 10;
    private static final int LINES = 12;
    private static final int LINES_IN_A_PAGE = 5;
    private static final String UNTOUCHED = "0 100 0";
    private static final String CHAT = "[CHAT] ";

    private final Scene scene;
    private final String nonce;

    ScenarioChecks(Scene scene, String nonce) {
        this.scene = scene;
        this.nonce = nonce;
    }

    static List<Map<String, Object>> passed(Map<String, Object> result, int expected) {
        List<Map<String, Object>> steps = steps(result);
        require(Boolean.TRUE.equals(result.get("passed")), "the scenario failed: " + Json.write(result));
        require(steps.size() == expected && steps.stream().allMatch(step -> Boolean.TRUE.equals(step.get("passed"))),
                "expected " + expected + " passed steps: " + Json.write(result));
        return steps;
    }

    static List<Map<String, Object>> steps(Map<String, Object> result) {
        require(result.get("steps") != null, "the scenario answered without steps: " + Json.write(result));
        return Json.array(result.get("steps")).stream().map(Json::object).toList();
    }

    void failureKeepsEvidence() {
        scene.server().run(scene.spec().texts("server", "setup"));
        scene.server().run(scene.spec().texts("server", "show", "a"));
        String before = "before-the-step-" + nonce;
        String during = "during-the-step-" + nonce;
        String start = scene.inspector().endOfLog();
        scene.say(before);
        logged(start, before);
        Set<Path> older = scene.shots().all();
        Map<String, Object> result = whileSaying(during, List.of(
                Map.of("action", "client_settled", "timeoutMillis", 60_000),
                Map.of("action", "client_screen_open", "title", "never-" + nonce,
                        "timeoutMillis", FAILS_AFTER_MILLIS)));
        List<Map<String, Object>> steps = steps(result);
        require(Boolean.FALSE.equals(result.get("passed")) && steps.size() == 2
                        && Boolean.TRUE.equals(steps.get(0).get("passed"))
                        && Boolean.FALSE.equals(steps.get(1).get("passed")),
                "expected the second step to fail: " + Json.write(result));
        String evidence = String.valueOf(steps.get(1).get("evidence"));
        Path picture = scene.shots().namedIn(evidence, older);
        requireNone("the picture in the evidence does not show what was on screen",
                new Judge(scene.spec()).mismatches(Shots.read(picture), "a"));
        require(evidence.contains(CHAT + during),
                "the evidence has no line the game logged during the step: " + evidence);
        require(!evidence.contains(before), "the evidence has a line from before the step: " + evidence);
    }

    private Map<String, Object> whileSaying(String line, List<Map<String, Object>> scenario) {
        CompletableFuture<Map<String, Object>> answer =
                CompletableFuture.supplyAsync(() -> scene.inspector().scenario(scenario));
        try {
            while (!answer.isDone()) {
                scene.say(line);
                scene.server().awaitTicks(TICKS_BETWEEN_LINES);
            }
            return answer.join();
        } catch (CompletionException e) {
            if (e.getCause() instanceof SmokeException failure) {
                throw failure;
            }
            throw e;
        }
    }

    void logPagesInOrder() {
        String start = scene.inspector().endOfLog();
        String stream = "client-" + scene.client().instanceId() + ":";
        require(start.startsWith(stream), "the cursor " + start + " does not start with " + stream);
        List<String> said = new ArrayList<>();
        for (int line = 0; line < LINES; line++) {
            said.add(String.format("page-%s-%02d", nonce, line));
        }
        said.forEach(scene::say);
        logged(start, said.getLast());
        List<Inspector.Page> pages = scene.inspector().pages(start, LINES_IN_A_PAGE);
        List<Long> sequences = pages.stream()
                .flatMap(page -> page.lines().stream())
                .map(line -> ((Number) line.get("sequence")).longValue())
                .toList();
        requireEqual("the lines the game logged, page by page", said, messages(pages).stream()
                .filter(message -> message.contains("page-" + nonce))
                .map(message -> message.substring(message.indexOf("page-" + nonce)))
                .toList());
        requireEqual("the log sequences", sequences.stream().sorted().distinct().toList(), sequences);
        require(pages.size() > 1 && pages.stream().allMatch(page -> page.lines().size() <= LINES_IN_A_PAGE),
                "expected pages of at most " + LINES_IN_A_PAGE + " lines, got "
                        + pages.stream().map(page -> page.lines().size()).toList());
        requireEqual("the lines dropped", 0L, pages.stream().mapToLong(Inspector.Page::dropped).sum());
    }

    void readsWithoutWriting(MenuChecks menu) {
        menu.open();
        List<Map<String, Object>> steps = new ArrayList<>(List.of(
                Map.of("action", "wait_for", "condition", "player_online", "name", scene.player()),
                Map.of("action", "assert_block", "x", 0, "y", -64, "z", 0, "material", "BEDROCK"),
                Map.of("action", "assert_player", "player", scene.player(), "gameMode", "SPECTATOR"),
                Map.of("action", "client_settled", "timeoutMillis", 60_000)));
        List<Map<String, Object>> reading = menu.opensAndReads();
        steps.addAll(reading.subList(1, reading.size()));
        Set<Path> older = scene.shots().all();
        List<Map<String, Object>> done = passed(scene.inspector().scenario(steps), steps.size());
        menu.shows(String.valueOf(done.get(steps.size() - 2).get("detail")), older);
    }

    void writesNothing() {
        runsNothing("console", Map.of("action", "console",
                "command", "setblock " + UNTOUCHED + " minecraft:gold_block"));
        require(scene.server().reaches("block " + UNTOUCHED + " minecraft:air", scene.patience().answers()),
                "the console step changed the block at " + UNTOUCHED);
    }

    void runsNothingItDoesNotKnow() {
        String unknown = "dance_" + nonce;
        runsNothing(unknown, Map.of("action", unknown));
    }

    private void runsNothing(String named, Map<String, Object> last) {
        Set<Path> older = scene.shots().all();
        String refusal = scene.inspector().refusedScenario(List.of(Map.of("action", "screenshot"), last));
        require(refusal.contains(named), "the refusal does not name the step " + named + ": " + refusal);
        requireEqual("the pictures after a refused scenario",
                older.stream().map(Path::toString).sorted().toList(),
                scene.shots().all().stream().map(Path::toString).sorted().toList());
    }

    void kickReason() {
        String reason = "goodbye-" + nonce;
        scene.server().run(List.of("kick " + scene.player() + " " + reason));
        Await.until("the kicked game to show the disconnect screen", scene.patience().loads(), () -> {
            scene.alive();
            return "disconnected".equals(scene.client().control().phase()) ? true : null;
        });
        Map<String, Object> diagnostics = scene.inspector().diagnostics();
        requireEqual("the phase after a kick", "disconnected", diagnostics.get("phase"));
        require(String.valueOf(diagnostics.get("disconnect")).contains(reason),
                "'disconnect' is " + diagnostics.get("disconnect") + ", expected " + reason);
    }

    private void logged(String cursor, String text) {
        Await.until("the game to log " + text, scene.patience().answers(), () -> {
            scene.alive();
            return messages(scene.inspector().pages(cursor, Inspector.MOST_LINES)).stream()
                    .anyMatch(line -> line.contains(text)) ? true : null;
        });
    }

    private static List<String> messages(List<Inspector.Page> pages) {
        return pages.stream()
                .flatMap(page -> page.lines().stream())
                .map(line -> String.valueOf(line.get("message")))
                .toList();
    }
}
