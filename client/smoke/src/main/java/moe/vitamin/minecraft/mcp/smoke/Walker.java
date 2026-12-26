package moe.vitamin.minecraft.mcp.smoke;

import static moe.vitamin.minecraft.mcp.smoke.Checks.require;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

record Walker(Transport server, String player, ClientControl control, Duration patience) {

    static final int LONG_PRESS = 1_200;

    private static final Pattern POSITION =
            Pattern.compile("\\[(-?[\\d.E]+)d, (-?[\\d.E]+)d, (-?[\\d.E]+)d]");
    private static final int STILL_TICKS = 10;
    private static final double STILL = 0.01;
    private static final double MOVED = 1.0;

    static String holder() {
        return UUID.randomUUID().toString();
    }

    static Map<String, Object> press(String key, int ticks) {
        Map<String, Object> step = new LinkedHashMap<>();
        step.put("type", "press");
        step.put("key", key);
        step.put("ticks", ticks);
        step.put("modifiers", new ArrayList<>());
        step.put("until", null);
        step.put("expect", null);
        return step;
    }

    String request(String holder, int holdMillis, List<Map<String, Object>> steps) {
        Map<String, Object> request = new LinkedHashMap<>();
        request.put("holder", holder);
        request.put("holdMillis", holdMillis);
        request.put("visit", control.hello().get("visit"));
        request.put("width", null);
        request.put("height", null);
        request.put("steps", steps);
        return Json.write(request);
    }

    ClientControl.Response act(String holder, int holdMillis, List<Map<String, Object>> steps) {
        return control.act(request(holder, holdMillis, steps));
    }

    CompletableFuture<ClientControl.Response> walking(String holder) {
        double[] start = position();
        String request = request(holder, 0, List.of(press("key.forward", LONG_PRESS)));
        CompletableFuture<ClientControl.Response> walking =
                CompletableFuture.supplyAsync(() -> control.act(request));
        awaitWalkingFrom(start, "the action to walk the player");
        return walking;
    }

    static void cancelled(CompletableFuture<ClientControl.Response> walking, String when) {
        ClientControl.Response answer;
        try {
            answer = walking.join();
        } catch (CompletionException e) {
            throw new SmokeException("the action never answered " + when + ": " + e.getCause());
        }
        require(ActAnswers.CANCELLED.equals(ClientControl.code(answer.body())),
                when + " the action answered " + answer.status() + " " + answer.body());
    }

    double[] position() {
        String said = server.whereIs(player);
        Matcher matcher = POSITION.matcher(said);
        require(matcher.find(), "the server did not say where the player is: " + said);
        return new double[] {
            Double.parseDouble(matcher.group(1)),
            Double.parseDouble(matcher.group(2)),
            Double.parseDouble(matcher.group(3))};
    }

    void awaitWalkingFrom(double[] start, String why) {
        Await.until(why, patience, () -> distance(start, position()) > MOVED ? true : null);
    }

    void standsStill(String why) {
        double[][] last = new double[3][];
        try {
            Await.until(why, patience, () -> {
                last[0] = position();
                server.awaitTicks(STILL_TICKS);
                last[1] = position();
                server.awaitTicks(STILL_TICKS);
                last[2] = position();
                return distance(last[0], last[1]) < STILL && distance(last[1], last[2]) < STILL ? true : null;
            });
        } catch (Await.TimedOut e) {
            throw new SmokeException(e.getMessage() + "; the player went on from " + Arrays.toString(last[0])
                    + " over " + Arrays.toString(last[1]) + " to " + Arrays.toString(last[2]));
        }
    }

    void requireMovedFrom(double[] start, double least, String otherwise) {
        double[] now = position();
        require(distance(start, now) > least,
                otherwise + ": " + Arrays.toString(start) + " to " + Arrays.toString(now));
    }

    private static double distance(double[] from, double[] to) {
        double sum = 0;
        for (int axis = 0; axis < from.length; axis++) {
            sum += (from[axis] - to[axis]) * (from[axis] - to[axis]);
        }
        return Math.sqrt(sum);
    }
}
