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
        assertEquals("command_not_listed", ClientError.COMMAND_NOT_LISTED.wire());
        assertEquals(403, ClientError.COMMAND_NOT_LISTED.status());
        assertEquals("not_paired", ClientError.NOT_PAIRED.wire());
        assertEquals(409, ClientError.NOT_PAIRED.status());
        assertEquals("not_restarted", ClientError.NOT_RESTARTED.wire());
        assertEquals(409, ClientError.NOT_RESTARTED.status());
        assertEquals("not_recording", ClientError.NOT_RECORDING.wire());
        assertEquals(409, ClientError.NOT_RECORDING.status());
    }

    @Test
    void aCodeFromANewerModIsNotAnError() {
        assertEquals(Optional.empty(), ClientError.of("not_invented_yet"));
    }
}
