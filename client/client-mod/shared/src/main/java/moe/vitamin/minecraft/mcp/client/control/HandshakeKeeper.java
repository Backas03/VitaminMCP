package moe.vitamin.minecraft.mcp.client.control;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import moe.vitamin.minecraft.mcp.contract.client.ClientHandshake;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class HandshakeKeeper {

    private static final Logger LOGGER = LoggerFactory.getLogger("vitaminmcp-client");

    private final ClientHandshake handshake;
    private final Path home;
    private final Path file;

    private boolean removed;

    public HandshakeKeeper(ClientHandshake handshake) {
        this(handshake, ClientHandshake.directory().toAbsolutePath().getParent());
    }

    public HandshakeKeeper(ClientHandshake handshake, Path home) {
        this.handshake = handshake;
        this.home = home;
        this.file = home.resolve(ClientHandshake.directory().getFileName())
                .resolve(ClientHandshake.fileFor(handshake.instanceId()).getFileName());
    }

    public synchronized void write() throws IOException {
        if (!removed) {
            handshake.writeUnder(home);
        }
    }

    public void restore() {
        try {
            if (Files.notExists(file)) {
                write();
            }
        } catch (IOException | RuntimeException failure) {
            LOGGER.warn("The handshake file is gone and could not be written again: {}", failure.toString());
        }
    }

    public synchronized void remove() throws IOException {
        removed = true;
        ClientHandshake.removeUnder(home, handshake.instanceId());
    }
}
