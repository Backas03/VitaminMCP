package moe.vitamin.minecraft.mcp.orchestrator.client;

import java.io.IOException;

final class UnknownStartException extends IOException {

    private static final long serialVersionUID = 1L;

    UnknownStartException(String message) {
        super(message);
    }
}
