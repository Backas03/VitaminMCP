package moe.vitamin.minecraft.mcp.smoke;

import static moe.vitamin.minecraft.mcp.smoke.Checks.require;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

final class LaunchCalls {

    static final String TOOL = "client_launch";
    static final Duration ONE_CALL = Duration.ofSeconds(45);
    private static final String NOT_CONFIRMED = "not_confirmed";
    private static final Set<String> PASSING =
            Set.of("waiting_for_launcher", "starting", "joining", NOT_CONFIRMED);

    record Answer(Map<String, Object> facts, Mcp.Reply reply) {

        String status() {
            return String.valueOf(facts.get("status"));
        }
    }

    static final class Stall {

        private static final Set<String> KEEP_ALIVE = Set.of("ServerboundKeepAlivePacket", "class_2827@");

        private final Consumer<String> told;
        private boolean met;

        Stall(Consumer<String> told) {
            this.told = told;
        }

        boolean startsAgain(String reason) {
            if (met || !reason.contains("Pipeline has no outbound protocol configured")
                    || KEEP_ALIVE.stream().noneMatch(reason::contains)) {
                return false;
            }
            met = true;
            told.accept(reason);
            return true;
        }
    }

    private final Mcp mcp;
    private final String session;
    private final LongSupplier nanos;
    private final Stall stall;
    private long longestMillis;
    private final Map<String, Long> firstSeen = new LinkedHashMap<>();

    LaunchCalls(Mcp mcp, String session) {
        this(mcp, session, System::nanoTime);
    }

    LaunchCalls(Mcp mcp, String session, LongSupplier nanos) {
        this(mcp, session, nanos, new Stall(reason -> {
        }));
    }

    LaunchCalls(Mcp mcp, String session, LongSupplier nanos, Stall stall) {
        this.stall = stall;
        this.mcp = mcp;
        this.session = session;
        this.nanos = nanos;
    }

    long longestMillis() {
        return longestMillis;
    }

    Mcp.Reply raw(boolean stop) {
        Map<String, Object> arguments = new LinkedHashMap<>();
        arguments.put("session", session);
        if (stop) {
            arguments.put("stop", true);
        }
        long from = nanos.getAsLong();
        Mcp.Reply reply = mcp.call(TOOL, arguments);
        Duration took = Duration.ofNanos(nanos.getAsLong() - from);
        longestMillis = Math.max(longestMillis, took.toMillis());
        require(took.compareTo(ONE_CALL) <= 0,
                TOOL + " took " + took.toMillis() + " ms, the limit is " + ONE_CALL.toSeconds() + " s");
        return reply;
    }

    Answer call() {
        Mcp.Reply reply = raw(false);
        require(!reply.error(), TOOL + " failed: " + reply.text());
        Answer answer = new Answer(Json.object(Json.parse(reply.text())), reply);
        firstSeen.putIfAbsent(answer.status(), nanos.getAsLong());
        return answer;
    }

    Answer confirmed(Duration within) {
        long deadline = nanos.getAsLong() + within.toNanos();
        while (true) {
            Answer answer = call();
            if (!NOT_CONFIRMED.equals(answer.status())) {
                return answer;
            }
            require(nanos.getAsLong() < deadline,
                    "still " + NOT_CONFIRMED + " after " + within.toSeconds() + " s: " + answer.reply().text());
        }
    }

    OptionalLong millisBetween(String from, String to) {
        Long start = firstSeen.get(from);
        Long end = firstSeen.get(to);
        return start == null || end == null
                ? OptionalLong.empty()
                : OptionalLong.of(Duration.ofNanos(end - start).toMillis());
    }

    Answer stop() {
        Mcp.Reply reply = raw(true);
        require(!reply.error(), TOOL + " stop failed: " + reply.text());
        Answer answer = new Answer(Json.object(Json.parse(reply.text())), reply);
        require(answer.status().equals("stopped"), "stop answered " + reply.text());
        return answer;
    }

    Answer until(String wanted, Duration within) {
        List<String> seen = new java.util.ArrayList<>();
        long deadline = nanos.getAsLong() + within.toNanos();
        while (true) {
            Answer answer = call();
            if (seen.isEmpty() || !seen.getLast().equals(answer.status())) {
                seen.add(answer.status());
            }
            if (answer.status().equals(wanted)) {
                return answer;
            }
            if (wanted.equals("ready") && answer.status().equals("not_on_server")) {
                String reason = reason(answer);
                require(stall.startsAgain(reason), "waiting for " + wanted + " the statuses were " + seen
                        + ", the reason of the disconnect: " + reason + ": " + answer.reply().text());
                stop();
                deadline = nanos.getAsLong() + within.toNanos();
                continue;
            }
            require(PASSING.contains(answer.status()),
                    "waiting for " + wanted + " the statuses were " + seen + ": " + answer.reply().text());
            require(nanos.getAsLong() < deadline,
                    "no " + wanted + " in " + within.toSeconds() + " s, the statuses were " + seen);
        }
    }

    private String reason(Answer answer) {
        Object client = answer.facts().get("client");
        if (client == null) {
            return "no reason, the answer names no client";
        }
        Mcp.Reply reply = mcp.call("client_inspect", Map.of("what", "diagnostics", "client", client));
        if (reply.error()) {
            return "no reason, the diagnostics failed: " + reply.text();
        }
        Object shown = Json.object(Json.parse(reply.text())).get("disconnect");
        return shown == null ? "no reason in the diagnostics: " + reply.text() : String.valueOf(shown);
    }

    String refused(String code, Duration within) {
        long deadline = nanos.getAsLong() + within.toNanos();
        while (true) {
            Mcp.Reply reply = raw(false);
            if (reply.error()) {
                require(reply.text().contains(code + ":"), "expected " + code + " but got " + reply.text());
                return reply.text();
            }
            String status = String.valueOf(Json.object(Json.parse(reply.text())).get("status"));
            require(PASSING.contains(status), "expected " + code + " but the status is " + status);
            require(nanos.getAsLong() < deadline, "no " + code + " in " + within.toSeconds() + " s");
        }
    }
}
