package moe.vitamin.minecraft.mcp.client.control;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import java.io.IOException;
import java.util.List;
import moe.vitamin.minecraft.mcp.contract.client.RejoinRequest;
import org.junit.jupiter.api.Test;

class RejoinBodyTest {

    private static final String HOLDER = "f3c1c7de-2d0f-4c0e-8f3a-1b1f7d0f9a20";

    @Test
    void readsTheAgreedRequestAndFillsInWhatIsLeftOut() throws IOException {
        RejoinRequest agreed = new RejoinRequest(HOLDER, 0, 3, "127.0.0.1:25577", 8_250, 20_000);
        assertEquals(agreed, RejoinBody.parse(body().toString()));
        JsonObject shorter = body();
        shorter.remove("holdMillis");
        shorter.remove("timeoutMillis");
        assertEquals(agreed, RejoinBody.parse(shorter.toString()));
    }

    @Test
    void refusesWhatItDoesNotUnderstand() throws IOException {
        for (String needed : List.of("holder", "visit", "address", "serverUptimeMillis")) {
            JsonObject without = body();
            without.remove(needed);
            refused(without.toString());
            refused(with(needed, JsonNull.INSTANCE));
        }
        refused(with("holder", new JsonPrimitive("me")));
        refused(with("holdMillis", new JsonPrimitive(60_001)));
        refused(with("visit", new JsonPrimitive(1.5)));
        refused(with("address", new JsonPrimitive("localhost")));
        refused(with("serverUptimeMillis", new JsonPrimitive("8250")));
        refused(with("serverUptimeMillis", new JsonPrimitive(-1)));
        refused(with("timeoutMillis", new JsonPrimitive(0)));
        refused(with("server", new JsonPrimitive("localhost")));
        refused("");
        refused("[]");
    }

    private static JsonObject body() throws IOException {
        return WireFixturesTest.read("rejoin-request.json").getAsJsonObject();
    }

    private static String with(String name, JsonElement value) throws IOException {
        JsonObject body = body();
        body.add(name, value);
        return body.toString();
    }

    private static void refused(String body) {
        assertEquals(400, assertThrows(Refusal.class, () -> RejoinBody.parse(body), body).status(), body);
    }
}
