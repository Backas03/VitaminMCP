package moe.vitamin.minecraft.mcp.contract.client;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Optional;
import org.junit.jupiter.api.Test;

class ClientErrorTest {

    @Test
    void everyCodeIsFoundAgainByItsWireName() {
        for (ClientError error : ClientError.values()) {
            assertEquals(Optional.of(error), ClientError.of(error.wire()));
        }
        assertEquals("server_not_allowed", ClientError.SERVER_NOT_ALLOWED.wire());
        assertEquals(403, ClientError.SERVER_NOT_ALLOWED.status());
    }

    @Test
    void aCodeFromANewerModIsNotAnError() {
        assertEquals(Optional.empty(), ClientError.of("control_disabled"));
    }
}
