package moe.vitamin.minecraft.mcp.server;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.Locale;
import java.util.function.Function;
import java.util.regex.Pattern;
import moe.vitamin.minecraft.mcp.contract.client.ClientHello;
import moe.vitamin.minecraft.mcp.testkit.AgentClient;

final class JoinLog {

    static final String LOGIN = "net.minecraft.server.network.ServerLoginPacketListenerImpl";
    static final String GAME = "net.minecraft.server.network.ServerGamePacketListenerImpl";

    private static final int LINES = 200;
    private static final int PAGES = 50;

    private JoinLog() {
    }

    static boolean saysJoining(ClientHello.Player player, Function<ObjectNode, JsonNode> logsQuery) {
        String login = "UUID of player " + player.name() + " is ";
        String line = login + player.uuid().toLowerCase(Locale.ROOT);
        boolean inTheWorld = false;
        boolean joining = false;
        String cursor = null;
        for (int page = 0; page < PAGES; page++) {
            ObjectNode query = AgentClient.arguments();
            query.put("pattern", pattern(player)).put("limit", LINES);
            if (cursor != null) {
                query.put("cursor", cursor);
            }
            JsonNode found = logsQuery.apply(query);
            for (JsonNode entry : found.path("items")) {
                String logger = entry.path("logger").asText();
                String message = entry.path("message").asText();
                if (message.startsWith(login)) {
                    joining |= line.equals(message) && LOGIN.equals(logger);
                } else if (message.startsWith(player.name() + "[")) {
                    inTheWorld = true;
                    joining = false;
                } else if (inTheWorld && GAME.equals(logger)) {
                    inTheWorld = false;
                } else {
                    joining = false;
                }
            }
            cursor = found.path("nextCursor").asText("");
            if (cursor.isEmpty() || "null".equals(cursor)) {
                return joining;
            }
        }
        throw new IllegalStateException("the server's log has too many lines about this player");
    }

    private static String pattern(ClientHello.Player player) {
        String name = Pattern.quote(player.name());
        return "(?s)\\A(?:UUID of player " + name + " is [0-9a-f-]{36}\\z"
                + "|" + name + "\\[.*\\] logged in with entity id "
                + "|" + name + "(?: \\([^)]*\\))? lost connection: "
                + "|\\S*GameProfile(?:@\\w+)?\\[id=[^,]*, ?name=" + name
                + ",.*\\] lost connection: )";
    }
}
