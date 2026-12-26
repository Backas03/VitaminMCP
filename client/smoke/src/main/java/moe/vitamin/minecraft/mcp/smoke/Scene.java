package moe.vitamin.minecraft.mcp.smoke;

import static moe.vitamin.minecraft.mcp.smoke.Checks.require;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Predicate;

record Scene(
        Spec spec,
        Transport server,
        RunningClient client,
        Inspector inspector,
        Shots shots,
        Patience patience,
        String mc) {

    record Patience(Duration loads, Duration answers, Duration draws) {
    }

    String player() {
        return spec.text("server", "username");
    }

    void alive() {
        require(client.alive(), "the client process exited");
    }

    void drawFrames(int frames) {
        long start = frame();
        Await.until("the game to draw " + frames + " frames", patience.draws(),
                () -> frame() >= start + frames ? true : null);
    }

    private long frame() {
        alive();
        return ((Number) client.control().state().get("frame")).longValue();
    }

    void say(String text) {
        server.run(List.of("tellraw " + player() + " " + Json.write(text)));
    }

    String screen() {
        alive();
        Object screen = client.control().state().get("screen");
        return screen == null ? null : screen.toString();
    }

    void awaitScreen(String what, Predicate<String> reached) {
        String[] last = {null};
        try {
            Await.until(what, patience.answers(), () -> {
                last[0] = screen();
                return reached.test(last[0]) ? true : null;
            });
        } catch (Await.TimedOut e) {
            throw new SmokeException(e.getMessage() + "; the last screen was " + last[0]);
        }
    }

    Map<String, Object> state() {
        Object[] skipped = {null};
        try {
            return Await.until("a state read in step with the server", patience.answers(), () -> {
                alive();
                Map<String, Object> state = inspector.state();
                skipped[0] = state.get("syncSkipped");
                return Boolean.TRUE.equals(state.get("synced")) ? state : null;
            });
        } catch (Await.TimedOut e) {
            throw new SmokeException(e.getMessage() + "; last syncSkipped: " + skipped[0]);
        }
    }

    static void requireEqual(String what, Object expected, Object actual) {
        require(Objects.equals(expected, actual),
                what + ": expected " + Json.write(expected) + " but got " + Json.write(actual));
    }

    static void requireNone(String what, List<String> problems) {
        require(problems.isEmpty(), what + ": " + problems.size() + " problem(s): "
                + problems.stream().limit(8).toList());
    }
}
