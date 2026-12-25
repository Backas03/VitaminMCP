package moe.vitamin.minecraft.mcp.smoke;

import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

final class ControlRun implements SmokeRun.Stage {

    static final int ATTEMPTS = 20;
    private static final int FOCUS_ATTEMPTS = 4;

    private interface Check {
        String failure();
    }

    private static final String LEFT = "key.mouse.left";
    private static final String INVENTORY = "key.keyboard.e";
    private static final String TARGET = "0 151 2";
    private static final int[] HOTBAR_SLOT = {496, 494};
    private static final int[] BACKPACK_SLOT = {496, 378};
    private static final String STONE_IN_BACKPACK = "container.9 minecraft:stone";

    private final Transport transport;
    private final ClientControl client;
    private final Desktop desktop;
    private final Path extra;
    private final Function<String, Path> capture;
    private final Duration patience;
    private final String player;
    private final Map<String, Object> report = new LinkedHashMap<>();
    private boolean passed;

    ControlRun(Spec spec, Transport transport, ClientControl client, Desktop desktop, Path extra,
            Function<String, Path> capture, Duration patience) {
        this.transport = transport;
        this.client = client;
        this.desktop = desktop;
        this.extra = extra;
        this.capture = capture;
        this.patience = patience;
        this.player = spec.text("server", "username");
    }

    Map<String, Object> report() {
        return report;
    }

    boolean passed() {
        return passed;
    }

    @Override
    public void beforeCaptures() {
        report.put("focusedBeforeCover", client.state().get("focused"));
        desktop.cover();
        try {
            Await.until("the cover to hide the game", patience, () -> desktop.covered() ? true : null);
            report.put("stateWhenCovered", client.state());
            takeFocus();
        } catch (SmokeException failure) {
            report.put("stateAfterWaiting", client.state());
            desktop.dumpGameThreads();
            throw failure;
        } finally {
            desktop.photograph(extra.resolve("desktop-covered.png"));
        }
    }

    @Override
    public void afterCaptures() {
        report.put("hiddenDuringCaptures", hidden());
        transport.run(List.of(
                "fill -3 149 -3 3 149 12 minecraft:stone",
                "gamemode survival " + player,
                "clear " + player));
        stand(-1.5);
        client.input(List.of(press(LEFT, 1), pause(2)));

        boolean all = count("walk", this::walk);
        all &= count("breakBlock", this::breakBlock);
        all &= count("clickSlots", this::clickSlots);
        all &= count("shiftClick", this::shiftClick);
        report.put("hiddenDuringControl", hidden());
        transport.run(List.of("clear " + player, "gamemode spectator " + player));
        boolean minimizes = !desktop.canMinimize() || minimized();
        passed = all && minimizes
                && Boolean.TRUE.equals(report.get("hiddenDuringCaptures"))
                && Boolean.TRUE.equals(report.get("hiddenDuringControl"));
    }

    private void takeFocus() {
        List<String> holders = new ArrayList<>(List.of(desktop.focusHolder()));
        report.put("focusHolders", holders);
        for (int attempt = 1; attempt <= FOCUS_ATTEMPTS; attempt++) {
            report.put("focusAttempts", attempt);
            desktop.takeFocus();
            try {
                Await.until("the game to lose focus", patience.dividedBy(FOCUS_ATTEMPTS), () -> focused() ? null : true);
                return;
            } catch (SmokeException stillFocused) {
                holders.add(desktop.focusHolder());
                if (attempt == FOCUS_ATTEMPTS) {
                    throw stillFocused;
                }
            }
        }
    }

    private boolean count(String name, Check check) {
        List<String> failures = new ArrayList<>();
        for (int attempt = 0; attempt < ATTEMPTS; attempt++) {
            String failure = check.failure();
            if (failure != null) {
                failures.add(attempt + ": " + failure);
            }
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("passed", ATTEMPTS - failures.size());
        result.put("attempts", ATTEMPTS);
        result.put("failures", failures);
        report.put(name, result);
        return failures.isEmpty();
    }

    private String walk() {
        stand(-1.5);
        client.input(List.of(pause(3), press("key.keyboard.w", 12), pause(2)));
        return unless("entity @a[name=" + player + ",x=0.5,y=150,z=-1.5,distance=1..8]");
    }

    private String breakBlock() {
        stand(0.5);
        transport.run(List.of("setblock " + TARGET + " minecraft:dirt"));
        Await.until("the game to point at the block", patience, () -> pointingAt(TARGET) ? true : null);
        client.input(List.of(press(LEFT, 25), pause(2)));
        String failure = unless("block " + TARGET + " minecraft:air");
        if (failure == null) {
            Await.until("the game to see the block gone", patience, () -> pointingAt(TARGET) ? null : true);
            return null;
        }
        failure += ", the game points at " + client.state().get("pointingAtBlock");
        transport.run(List.of("setblock " + TARGET + " minecraft:air"));
        return failure;
    }

    private String clickSlots() {
        return inventory(List.of(
                move(HOTBAR_SLOT), press(LEFT, 1), pause(2),
                move(BACKPACK_SLOT), press(LEFT, 1), pause(2)));
    }

    private String shiftClick() {
        return inventory(List.of(
                move(HOTBAR_SLOT),
                Map.of("type", "press", "key", LEFT, "ticks", 1, "modifiers", List.of("shift")),
                pause(2)));
    }

    private String inventory(List<Map<String, Object>> clicks) {
        transport.run(List.of(
                "clear " + player,
                "item replace entity " + player + " hotbar.0 with minecraft:stone 1"));
        transport.awaitTicks(2);
        Object screen = client.input(List.of(pause(2), press(INVENTORY, 1), pause(3))).get("screen");
        if (screen == null) {
            return "the inventory did not open";
        }
        client.input(clicks);
        String failure = unless("items entity " + player + " " + STONE_IN_BACKPACK);
        if (!report.containsKey("inventoryScreen")) {
            report.put("inventoryScreen", screen);
            capture.apply("control-inventory");
        }
        Object left = client.input(List.of(press(INVENTORY, 1), pause(2))).get("screen");
        return failure != null ? failure : left == null ? null : "the inventory did not close";
    }

    private boolean minimized() {
        Map<String, Object> result = new LinkedHashMap<>();
        report.put("minimized", result);
        desktop.minimize();
        Await.until("the game to report it is minimized", patience, () -> stateIs("minimized") ? true : null);
        try {
            capture.apply("while-minimized");
            result.put("refusedWith", null);
        } catch (SmokeException refusal) {
            result.put("refusedWith", refusal.getMessage());
        }
        desktop.restore();
        Await.until("the game to come back", patience, () -> stateIs("minimized") ? null : true);
        capture.apply("after-restore");
        return String.valueOf(result.get("refusedWith")).contains("not_rendering");
    }

    private void stand(double z) {
        transport.run(List.of("tp " + player + " 0.5 150 " + z + " 0 0"));
        transport.awaitPlayerAt(player, 0.5, 150, z);
        transport.awaitTicks(2);
    }

    private String unless(String condition) {
        return transport.reaches(condition, patience) ? null : "never true: " + condition;
    }

    private boolean hidden() {
        return desktop.covered() && !focused();
    }

    private boolean focused() {
        return stateIs("focused");
    }

    private boolean pointingAt(String block) {
        return block.equals(client.state().get("pointingAtBlock"));
    }

    private boolean stateIs(String field) {
        return Boolean.TRUE.equals(client.state().get(field));
    }

    private static Map<String, Object> press(String key, int ticks) {
        return Map.of("type", "press", "key", key, "ticks", ticks);
    }

    private static Map<String, Object> move(int[] pixel) {
        return Map.of("type", "move", "x", pixel[0], "y", pixel[1]);
    }

    private static Map<String, Object> pause(int ticks) {
        return Map.of("type", "wait", "ticks", ticks);
    }
}
