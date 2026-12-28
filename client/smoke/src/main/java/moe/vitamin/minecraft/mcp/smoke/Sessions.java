package moe.vitamin.minecraft.mcp.smoke;

import java.util.LinkedHashMap;
import java.util.Map;

final class Sessions {

    private Sessions() {
    }

    static Map<String, Object> open(Mcp mcp, String session, int agentPort) {
        return open(mcp, session, agentPort, Map.of());
    }

    static Map<String, Object> open(Mcp mcp, String session, int agentPort, Map<String, Object> more) {
        if (!mcp.tools().contains("client_inspect")) {
            throw new SmokeException("the MCP server does not list client_inspect");
        }
        Map<String, Object> arguments = new LinkedHashMap<>();
        arguments.put("session", session);
        arguments.put("mcpPort", agentPort);
        arguments.putAll(more);
        Mcp.Reply reply = mcp.call("session_start", arguments);
        if (reply.error()) {
            throw new SmokeException("session_start " + session + " failed: " + reply.text());
        }
        return Json.object(Json.parse(reply.text()));
    }
}
