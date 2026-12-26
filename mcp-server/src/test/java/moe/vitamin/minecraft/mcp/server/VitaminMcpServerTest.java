package moe.vitamin.minecraft.mcp.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;

class VitaminMcpServerTest {

    @Test
    void echoesSupportedProtocolVersions() {
        assertEquals("2025-03-26",
                VitaminMcpServer.negotiateProtocolVersion("2025-03-26"));
    }

    @Test
    void countersAnUnsupportedProtocolVersionWithItsLatestSupportedVersion() {
        assertEquals("2025-06-18",
                VitaminMcpServer.negotiateProtocolVersion("2025-11-25"));
    }

    @Test
    void saysHowToAttachARealClientAndThatOnlyThePersonSwitchesControlOn() {
        String instructions = instructions(true);
        assertInOrder(instructions, "install the VitaminMCP client mod", "session_start",
                "client_inspect", "client_act", "ask them, never do it yourself");

        for (String bots : new String[] {"yes", "no"}) {
            String setup = setup(true, bots);
            assertInOrder(setup.substring(setup(false, bots).length()),
                    "vitaminmcp-client-mod-<Minecraft version>.jar", "session_start",
                    "take a screenshot with client_inspect", "client_act is off by default",
                    "only I switch it on", "do not change the mod's config yourself");
        }
    }

    @Test
    void aServerWithoutClientToolsDoesNotMentionTheRealClient() {
        for (String text : new String[] {
                instructions(false), setup(false, "yes"), setup(false, "no")}) {
            assertFalse(text.contains("client_"), text);
            assertFalse(text.contains("client mod"), text);
            assertFalse(text.contains("client-mod"), text);
        }
        assertTrue(instructions(true).startsWith(instructions(false)));
        assertTrue(setup(true, "yes").startsWith(setup(false, "yes")));
        assertTrue(setup(true, "no").startsWith(setup(false, "no")));
    }

    private static void assertInOrder(String text, String... parts) {
        int from = 0;
        for (String part : parts) {
            int at = text.indexOf(part, from);
            assertTrue(at >= 0, "'" + part + "' is missing or too early in: " + text);
            from = at + part.length();
        }
    }

    private static String instructions(boolean clientTools) {
        return ask(clientTools, "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\","
                + "\"params\":{}}").path("instructions").asText();
    }

    private static String setup(boolean clientTools, String bots) {
        return ask(clientTools, "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"prompts/get\","
                + "\"params\":{\"name\":\"setup\",\"arguments\":{\"bots\":\"" + bots + "\"}}}")
                .path("messages").path(0).path("content").path("text").asText();
    }

    private static JsonNode ask(boolean clientTools, String request) {
        VitaminMcpServer server = new VitaminMcpServer(clientTools);
        try {
            return server.handle(request).path("result");
        } finally {
            server.close();
        }
    }
}
