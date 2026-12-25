package moe.vitamin.minecraft.mcp.client.control;

import java.io.IOException;
import java.nio.file.Files;
import moe.vitamin.minecraft.mcp.contract.client.ClientHandshake;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class HandshakeKeeper {

    private static final Logger LOGGER = LoggerFactory.getLogger("vitaminmcp-client");

    private final ClientHandshake handshake;

    private boolean removed;

    public HandshakeKeeper(ClientHandshake handshake) {
        this.handshake = handshake;
    }

    public synchronized void write() throws IOException {
        if (!removed) {
            handshake.write();
        }
    }

    public void restore() {
        try {
            if (Files.notExists(ClientHandshake.fileFor(handshake.instanceId()))) {
                write();
            }
        } catch (IOException | RuntimeException failure) {
            LOGGER.warn("The handshake file is gone and could not be written again: {}", failure.toString());
        }
    }

    public synchronized void remove() throws IOException {
        removed = true;
        ClientHandshake.remove(handshake.instanceId());
    }
}
