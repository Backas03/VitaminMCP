package moe.vitamin.minecraft.mcp.client.control;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import moe.vitamin.minecraft.mcp.contract.client.ClientLogCursor;
import moe.vitamin.minecraft.mcp.contract.client.DiagnosticsQuery;

final class QueryParameters {

    private QueryParameters() {
    }

    static void none(String query) {
        if (query != null) {
            throw Refusal.badRequest("This request takes no parameters.");
        }
    }

    static String recording(String query, boolean needed) {
        Map<String, String> parameters = split(query);
        String id = parameters.get("recording");
        if (id == null && (needed || !parameters.isEmpty()) || parameters.size() > 1) {
            throw Refusal.badRequest("Say which recording to read, and nothing else: recording=<its id>.");
        }
        return id;
    }

    static DiagnosticsQuery diagnostics(String query) {
        ClientLogCursor cursor = null;
        Long since = null;
        int limit = DiagnosticsQuery.DEFAULT_LIMIT;
        for (Map.Entry<String, String> parameter : split(query).entrySet()) {
            switch (parameter.getKey()) {
                case "cursor" -> cursor = cursor(parameter.getValue());
                case "since" -> since = number(parameter);
                case "limit" -> limit = Math.toIntExact(Math.min(number(parameter), Integer.MAX_VALUE));
                default -> throw Refusal.badRequest("Unknown parameter \"" + parameter.getKey()
                        + "\". This mod knows cursor, since and limit.");
            }
        }
        try {
            return new DiagnosticsQuery(cursor, since, limit);
        } catch (IllegalArgumentException wrong) {
            throw Refusal.badRequest(wrong.getMessage());
        }
    }

    private static Map<String, String> split(String query) {
        Map<String, String> parameters = new LinkedHashMap<>();
        if (query == null) {
            return parameters;
        }
        for (String parameter : query.split("&")) {
            String[] sides = parameter.split("=", 2);
            String name = decode(sides[0]);
            if (parameters.put(name, sides.length < 2 ? "" : decode(sides[1])) != null) {
                throw Refusal.badRequest("Give " + name + " only once.");
            }
        }
        return parameters;
    }

    private static String decode(String text) {
        try {
            return URLDecoder.decode(text, StandardCharsets.UTF_8);
        } catch (IllegalArgumentException malformed) {
            throw Refusal.badRequest("The address has a broken escape: " + malformed.getMessage());
        }
    }

    private static ClientLogCursor cursor(String text) {
        try {
            return ClientLogCursor.parse(text);
        } catch (IllegalArgumentException wrong) {
            throw Refusal.badRequest(wrong.getMessage());
        }
    }

    private static long number(Map.Entry<String, String> parameter) {
        if (!parameter.getValue().matches("[0-9]{1,18}")) {
            throw Refusal.badRequest(parameter.getKey() + " must be a whole number, not \"" + parameter.getValue()
                    + "\".");
        }
        return Long.parseLong(parameter.getValue());
    }
}
