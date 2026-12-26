package moe.vitamin.minecraft.mcp.contract.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

class ClientLogCursorTest {

    private static final String ID = "6f0f3f0e-6f7b-4a3e-9a53-0c1f6a2f9d11";

    @Test
    void readsBackWhatItWrote() {
        ClientLogCursor cursor = new ClientLogCursor(ID, 42);
        assertEquals("client-" + ID + ":42", cursor.toString());
        assertEquals(cursor, ClientLogCursor.parse(cursor.toString()));
    }

    @Test
    void refusesTheCursorOfAnotherStream() {
        for (String text : new String[] {"", "client:42", "log:42", "client-" + ID, "client-" + ID + ":",
                "client-" + ID + ":-1", "client-" + ID + ":42 ", "client-../x:1",
                "client-" + ID + ":99999999999999999999"}) {
            assertThrows(IllegalArgumentException.class, () -> ClientLogCursor.parse(text), text);
        }
    }
}
