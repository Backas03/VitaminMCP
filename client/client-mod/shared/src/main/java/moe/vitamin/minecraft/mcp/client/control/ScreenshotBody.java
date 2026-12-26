package moe.vitamin.minecraft.mcp.client.control;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import java.util.List;
import java.util.Map;
import moe.vitamin.minecraft.mcp.contract.client.ScreenshotRequest;

final class ScreenshotBody {

    private static final List<String> ANNOTATIONS =
            List.of(ScreenshotRequest.ANNOTATE_NONE, ScreenshotRequest.ANNOTATE_SLOTS);

    private ScreenshotBody() {
    }

    static ScreenshotRequest parse(String body) {
        int timeoutMillis = ScreenshotRequest.DEFAULT_TIMEOUT_MILLIS;
        String annotate = ScreenshotRequest.ANNOTATE_NONE;
        for (Map.Entry<String, JsonElement> field : fields(body).entrySet()) {
            switch (field.getKey()) {
                case "timeoutMillis" -> timeoutMillis = timeout(field.getValue());
                case "annotate" -> annotate = annotation(field.getValue());
                default -> throw Refusal.badRequest("Unknown field \"" + field.getKey()
                        + "\". This mod knows timeoutMillis and annotate.");
            }
        }
        return new ScreenshotRequest(timeoutMillis, annotate);
    }

    static Map<String, JsonElement> fields(String body) {
        if (body.isBlank()) {
            return Map.of();
        }
        try {
            if (JsonParser.parseString(body) instanceof JsonObject object) {
                return object.asMap();
            }
        } catch (JsonParseException malformed) {
            throw Refusal.badRequest("The body is not JSON: " + malformed.getMessage());
        }
        throw Refusal.badRequest("The body must be a JSON object, or empty for the defaults.");
    }

    static int timeout(JsonElement value) {
        if (value instanceof JsonPrimitive number && number.isNumber()) {
            double millis = number.getAsDouble();
            if (millis == Math.rint(millis) && millis >= 1 && millis <= ScreenshotRequest.MAX_TIMEOUT_MILLIS) {
                return (int) millis;
            }
        }
        throw Refusal.badRequest(
                "timeoutMillis must be a whole number from 1 to " + ScreenshotRequest.MAX_TIMEOUT_MILLIS + ".");
    }

    private static String annotation(JsonElement value) {
        if (value instanceof JsonPrimitive text && text.isString() && ANNOTATIONS.contains(text.getAsString())) {
            return text.getAsString();
        }
        throw Refusal.badRequest("annotate must be one of " + ANNOTATIONS + ".");
    }
}
