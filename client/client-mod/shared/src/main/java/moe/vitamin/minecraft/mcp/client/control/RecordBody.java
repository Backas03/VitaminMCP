package moe.vitamin.minecraft.mcp.client.control;

import com.google.gson.JsonElement;
import com.google.gson.JsonPrimitive;
import java.util.Map;
import moe.vitamin.minecraft.mcp.contract.client.RecordRequest;

final class RecordBody {

    private RecordBody() {
    }

    static RecordRequest parse(String body) {
        int maxMillis = RecordRequest.MAX_MILLIS;
        for (Map.Entry<String, JsonElement> field : ScreenshotBody.fields(body).entrySet()) {
            if (!field.getKey().equals("maxMillis")) {
                throw Refusal.badRequest("Unknown field \"" + field.getKey() + "\". This mod knows maxMillis.");
            }
            maxMillis = millis(field.getValue());
        }
        return new RecordRequest(maxMillis);
    }

    private static int millis(JsonElement value) {
        if (value instanceof JsonPrimitive number && number.isNumber()) {
            double millis = number.getAsDouble();
            if (millis == Math.rint(millis) && millis >= RecordRequest.MIN_MILLIS
                    && millis <= RecordRequest.MAX_MILLIS) {
                return (int) millis;
            }
        }
        throw Refusal.badRequest("maxMillis must be a whole number from " + RecordRequest.MIN_MILLIS + " to "
                + RecordRequest.MAX_MILLIS + ".");
    }
}
