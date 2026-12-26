package moe.vitamin.minecraft.mcp.smoke;

import static moe.vitamin.minecraft.mcp.smoke.Checks.require;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

final class Inspector {

    record Page(List<Map<String, Object>> lines, String next, boolean truncated, long dropped) {
    }

    static final int MOST_LINES = 200;

    private static final int MOST_PAGES = 200;

    private final Mcp mcp;
    private final String session;

    Inspector(Mcp mcp, String session) {
        this.mcp = mcp;
        this.session = session;
    }

    Map<String, Object> state() {
        return answer("client_inspect", Map.of("what", "state"));
    }

    Map<String, Object> diagnostics() {
        return answer("client_inspect", Map.of("what", "diagnostics"));
    }

    Page log(String cursor, int limit) {
        Map<String, Object> arguments = new LinkedHashMap<>();
        arguments.put("what", "diagnostics");
        arguments.put("limit", limit);
        if (cursor != null) {
            arguments.put("cursor", cursor);
        }
        Map<String, Object> log = Json.object(answer("client_inspect", arguments).get("log"));
        require(log.get("nextCursor") instanceof String, "the log has no nextCursor: " + Json.write(log));
        return new Page(
                Json.array(log.get("items")).stream().map(Json::object).toList(),
                (String) log.get("nextCursor"),
                Boolean.TRUE.equals(log.get("truncated")),
                ((Number) log.get("dropped")).longValue());
    }

    List<Page> pages(String cursor, int limit) {
        List<Page> pages = new ArrayList<>();
        String at = cursor;
        do {
            require(pages.size() < MOST_PAGES, "the log never ended, still at " + at);
            Page page = log(at, limit);
            pages.add(page);
            at = page.next();
        } while (pages.getLast().truncated());
        return pages;
    }

    String endOfLog() {
        return pages(null, MOST_LINES).getLast().next();
    }

    Inspection annotated() {
        Mcp.Reply reply = mcp.call("client_inspect", with(Map.of("what", "screenshot", "annotate", "slots",
                "timeoutMillis", ClientControl.SCREENSHOT_TIMEOUT_MILLIS)));
        require(!reply.error(), "client_inspect with annotate=slots failed: " + reply.text());
        return new Inspection(Json.object(Json.parse(reply.text())), reply);
    }

    Map<String, Object> onServer(Map<String, Object> query) {
        return answer("state_query", query);
    }

    Map<String, Object> scenario(List<Map<String, Object>> steps) {
        return answer("bot_run_scenario", Map.of("scenario", Json.write(steps)));
    }

    String refusedScenario(List<Map<String, Object>> steps) {
        Mcp.Reply reply = mcp.call("bot_run_scenario", with(Map.of("scenario", Json.write(steps))));
        require(reply.error(), "the scenario was meant to be refused but answered " + reply.text());
        return reply.text();
    }

    private Map<String, Object> answer(String tool, Map<String, Object> arguments) {
        Mcp.Reply reply = mcp.call(tool, with(arguments));
        require(!reply.error(), tool + " " + arguments + " failed: " + reply.text());
        return Json.object(Json.parse(reply.text()));
    }

    private Map<String, Object> with(Map<String, Object> arguments) {
        Map<String, Object> all = new LinkedHashMap<>(arguments);
        all.put("session", session);
        return all;
    }
}
