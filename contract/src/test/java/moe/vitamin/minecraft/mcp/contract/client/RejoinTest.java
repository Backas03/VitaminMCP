package moe.vitamin.minecraft.mcp.contract.client;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

class RejoinTest {

    private static final String HOLDER = "f3c1c7de-2d0f-4c0e-8f3a-1b1f7d0f9a20";
    private static final String ADDRESS = "127.0.0.1:25577";

    @Test
    void theAddressIsAHostWithItsPort() {
        for (String address : List.of(ADDRESS, "localhost:1", "test_server-2.example.com:65535", "[::1]:25565",
                "[fe80::1%eth0]:25565", "[::ffff:127.0.0.1]:25565")) {
            assertDoesNotThrow(() -> request(0, address, 0, 1), address);
        }
        for (String address : List.of("", "localhost", "localhost:", ":25565", "localhost:0", "localhost:65536",
                "localhost:999999", "localhost:-1", "::1:25565", "[]:25565", "[localhost]:25565", " localhost:25565",
                "localhost:25565 ", "localhost:25565\n", "a,b:25565", "localhost/127.0.0.1:25565",
                "a".repeat(254) + ":25565")) {
            refused(() -> request(0, address, 0, 1));
        }
        assertThrows(NullPointerException.class, () -> request(0, null, 0, 1));
    }

    @Test
    void theTimesAreBounded() {
        assertDoesNotThrow(() -> request(60_000, ADDRESS, Long.MAX_VALUE, 60_000));
        refused(() -> request(-1, ADDRESS, 0, 1));
        refused(() -> request(60_001, ADDRESS, 0, 1));
        refused(() -> request(0, ADDRESS, -1, 1));
        refused(() -> request(0, ADDRESS, 0, 0));
        refused(() -> request(0, ADDRESS, 0, 60_001));
    }

    @Test
    void theHolderIsTheOneOfTheControls() {
        refused(() -> new RejoinRequest("me", 0, 3, ADDRESS, 0, 1));
        refused(() -> new RejoinRequest("1-1-1-1-1", 0, 3, ADDRESS, 0, 1));
    }

    @Test
    void aReplyAlwaysNamesThePhase() {
        assertDoesNotThrow(() -> new RejoinReply(false, 0, "connecting", 4, null, null, null));
        assertThrows(NullPointerException.class, () -> new RejoinReply(true, 0, null, 4, null, null, null));
    }

    private static RejoinRequest request(
            int holdMillis, String address, long serverUptimeMillis, int timeoutMillis) {
        return new RejoinRequest(HOLDER, holdMillis, 3, address, serverUptimeMillis, timeoutMillis);
    }

    private static void refused(Executable made) {
        assertThrows(IllegalArgumentException.class, made);
    }
}
