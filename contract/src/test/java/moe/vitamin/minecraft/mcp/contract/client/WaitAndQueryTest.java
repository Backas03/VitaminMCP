package moe.vitamin.minecraft.mcp.contract.client;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Optional;
import org.junit.jupiter.api.Test;

class WaitAndQueryTest {

    @Test
    void aTitleBelongsToAScreenOnly() {
        assertDoesNotThrow(() -> new WaitRequest(WaitRequest.SCREEN_OPEN, "Shop", 1));
        assertThrows(IllegalArgumentException.class, () -> new WaitRequest(WaitRequest.SETTLED, "Shop", 1));
        assertThrows(IllegalArgumentException.class, () -> new WaitRequest(WaitRequest.PACK_LOADED, "Shop", 1));
    }

    @Test
    void aBlankTitleWouldMatchEveryScreen() {
        assertDoesNotThrow(() -> new WaitRequest(WaitRequest.SCREEN_OPEN, null, 1));
        assertThrows(IllegalArgumentException.class, () -> new WaitRequest(WaitRequest.SCREEN_OPEN, "", 1));
        assertThrows(IllegalArgumentException.class, () -> new WaitRequest(WaitRequest.SCREEN_OPEN, " ", 1));
    }

    @Test
    void refusesAnUnknownConditionAndATimeoutOutOfRange() {
        assertThrows(IllegalArgumentException.class, () -> new WaitRequest("client_settled", null, 1));
        assertThrows(IllegalArgumentException.class, () -> new WaitRequest(WaitRequest.SETTLED, null, 0));
        assertThrows(IllegalArgumentException.class, () -> new WaitRequest(WaitRequest.SETTLED, null, 60_001));
    }

    @Test
    void aQueryTakesACursorOrATimeButNotBoth() {
        ClientLogCursor cursor = new ClientLogCursor("a", 1);
        assertDoesNotThrow(() -> new DiagnosticsQuery(cursor, null, 200));
        assertDoesNotThrow(() -> new DiagnosticsQuery(null, 0L, 1));
        assertThrows(IllegalArgumentException.class, () -> new DiagnosticsQuery(cursor, 0L, 1));
        assertThrows(IllegalArgumentException.class, () -> new DiagnosticsQuery(null, -1L, 1));
        assertThrows(IllegalArgumentException.class, () -> new DiagnosticsQuery(null, null, 0));
        assertThrows(IllegalArgumentException.class, () -> new DiagnosticsQuery(null, null, 201));
    }

    @Test
    void everyPackStatusIsFoundAgainAndAFailureIsAlsoAnEnd() {
        for (PackStatus status : PackStatus.values()) {
            assertEquals(Optional.of(status), PackStatus.of(status.wire()));
            assertTrue(status.finished() || !status.failed(), status.wire());
        }
        assertFalse(PackStatus.DOWNLOADED.finished());
        assertFalse(PackStatus.SUCCESSFULLY_LOADED.failed());
        assertEquals("pack_failed_download", WaitReply.packFailed(PackStatus.FAILED_DOWNLOAD));
    }
}
