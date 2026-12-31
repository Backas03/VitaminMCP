package moe.vitamin.minecraft.mcp.client.control;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.util.List;
import moe.vitamin.minecraft.mcp.contract.client.RecordRequest;
import org.junit.jupiter.api.Test;

class RecordBodyTest {

    @Test
    void readsTheAgreedRequestAndTakesAMinuteWhenNothingIsSaid() throws IOException {
        assertEquals(new RecordRequest(60_000),
                RecordBody.parse(WireFixturesTest.read("record-request.json").toString()));
        assertEquals(new RecordRequest(60_000), RecordBody.parse(""));
        assertEquals(new RecordRequest(1_500), RecordBody.parse("{\"maxMillis\":1500}"));
    }

    @Test
    void refusesWhatItDoesNotUnderstand() {
        for (String body : List.of("[]", "{\"maxMillis\":999}", "{\"maxMillis\":60001}", "{\"maxMillis\":1000.5}",
                "{\"maxMillis\":\"5000\"}", "{\"maxMillis\":null}", "{\"fps\":60}")) {
            assertEquals("bad_request", assertThrows(Refusal.class, () -> RecordBody.parse(body), body).code());
        }
    }
}
