package moe.vitamin.minecraft.mcp.client.control;

import com.google.gson.JsonElement;
import com.google.gson.JsonPrimitive;
import java.util.Map;
import moe.vitamin.minecraft.mcp.contract.client.ScreenshotRequest;
import moe.vitamin.minecraft.mcp.contract.client.WaitRequest;

final class WaitBody {

    private WaitBody() {
    }

    static WaitRequest parse(String body) {
        String condition = null;
        String title = null;
        int timeoutMillis = ScreenshotRequest.DEFAULT_TIMEOUT_MILLIS;
        for (Map.Entry<String, JsonElement> field : ScreenshotBody.fields(body).entrySet()) {
            switch (field.getKey()) {
                case "condition" -> condition = text(field);
                case "title" -> title = field.getValue().isJsonNull() ? null : text(field);
                case "timeoutMillis" -> timeoutMillis = ScreenshotBody.timeout(field.getValue());
                default -> throw Refusal.badRequest("Unknown field \"" + field.getKey()
                        + "\". This mod knows condition, title and timeoutMillis.");
            }
        }
        if (condition == null) {
            throw Refusal.badRequest("Say what to wait for: condition is one of " + WaitRequest.CONDITIONS + ".");
        }
        try {
            return new WaitRequest(condition, title, timeoutMillis);
        } catch (IllegalArgumentException wrong) {
            throw Refusal.badRequest(wrong.getMessage());
        }
    }

    private static String text(Map.Entry<String, JsonElement> field) {
        if (field.getValue() instanceof JsonPrimitive text && text.isString()) {
            return text.getAsString();
        }
        throw Refusal.badRequest(field.getKey() + " must be text.");
    }
}
