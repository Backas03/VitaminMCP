package moe.vitamin.minecraft.mcp.client.control;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import moe.vitamin.minecraft.mcp.contract.client.ClientHandshake;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class HandshakeKeeperTest {

    private final ClientHandshake handshake =
            new ClientHandshake(UUID.randomUUID().toString(), 40_000, "token", 1, "0.1.0", "1.21.8");
    private final Path file = ClientHandshake.fileFor(handshake.instanceId());
    private final HandshakeKeeper keeper = new HandshakeKeeper(handshake);

    @AfterEach
    void clean() throws IOException {
        Files.deleteIfExists(file);
    }

    @Test
    void writesTheFileAgainOnlyWhenItIsGone() throws IOException {
        keeper.write();
        assertTrue(ClientHandshake.readAll().contains(handshake));
        Files.delete(file);
        keeper.restore();
        assertTrue(ClientHandshake.readAll().contains(handshake));

        Files.writeString(file, "still here");
        keeper.restore();
        assertEquals("still here", Files.readString(file));
    }

    @Test
    void keepsTheFileOnlyUnderTheHomeThatItIsGiven(@TempDir Path home) throws IOException {
        HandshakeKeeper elsewhere = new HandshakeKeeper(handshake, home);
        Path there = home.resolve("clients").resolve(file.getFileName());
        elsewhere.write();
        String written = Files.readString(there);
        Files.delete(there);
        elsewhere.restore();
        assertEquals(written, Files.readString(there));
        assertFalse(Files.exists(file));
        elsewhere.remove();
        elsewhere.restore();
        assertFalse(Files.exists(there));
    }

    @Test
    void leavesNothingBehindOnceTheGameIsClosing() throws IOException {
        keeper.write();
        keeper.remove();
        assertFalse(Files.exists(file));
        keeper.restore();
        keeper.write();
        assertFalse(Files.exists(file));
    }
}
