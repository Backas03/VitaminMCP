package moe.vitamin.minecraft.mcp.smoke;

import static moe.vitamin.minecraft.mcp.smoke.Checks.require;

import java.util.List;
import java.util.Map;

record PackPrompt(Mcp mcp, RunningClient client) {

    static final Map<String, Object> PROCEED = ActCalls.clickWidget("Proceed");

    static boolean isOpen(String phase, Object screen) {
        return "configuration".equals(phase) && String.valueOf(screen).contains(PairingRun.PACK_PROMPT);
    }

    void refuses(String session, Map<String, Object> action, String code, String reason) {
        ActAnswers.refused(mcp.call(ActCalls.TOOL, ActCalls.arguments(session, List.of(action))), code, reason);
        client.control().awaitNextFrame();
        String phase = client.control().phase();
        Object screen = client.control().state().get("screen");
        require(isOpen(phase, screen), "the pack prompt did not stay open after " + code + ": phase " + phase
                + ", screen " + screen);
    }

    void proceed(String session) {
        proceed(ActCalls.arguments(session, List.of(PROCEED)), session);
    }

    void proceedUnasked(String expected) {
        proceed(Map.of("steps", List.of(PROCEED)), expected);
    }

    private void proceed(Map<String, Object> arguments, String session) {
        Mcp.Reply reply = mcp.call(ActCalls.TOOL, arguments);
        require(!reply.error(), "the click on the pack prompt of " + session + " failed: " + reply.text());
        Map<String, Object> answer = Json.object(Json.parse(reply.text()));
        Scene.requireEqual("the client of the click", client.instanceId(), answer.get("client"));
        Scene.requireEqual("the session of the click", session, answer.get("session"));
        Scene.requireEqual("the pairedBy of the click", "uuid", answer.get("pairedBy"));
        Scene.requireEqual("the syncSkipped of the click", "not_in_play", answer.get("syncSkipped"));
    }
}
