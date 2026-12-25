package moe.vitamin.minecraft.mcp.smoke;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

final class Sessions {

    private Sessions() {
    }

    static Map<String, Object> open(Mcp mcp, String session, int agentPort, Path noRunner) {
        if (!mcp.tools().contains("client_inspect")) {
            throw new SmokeException("the MCP server does not list client_inspect");
        }
        Map<String, Object> arguments = new LinkedHashMap<>();
        arguments.put("session", session);
        arguments.put("mcpPort", agentPort);
        arguments.put("runnerJar", noRunner.toString());
        Mcp.Reply reply = mcp.call("session_start", arguments);
        if (reply.error()) {
            throw new SmokeException("session_start " + session + " failed: " + reply.text());
        }
        return Json.object(Json.parse(reply.text()));
    }
}
