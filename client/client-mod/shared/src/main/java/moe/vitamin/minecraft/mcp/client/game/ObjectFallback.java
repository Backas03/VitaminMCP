package moe.vitamin.minecraft.mcp.client.game;

import java.util.Optional;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentContents;

final class ObjectFallback {

    private ObjectFallback() {
    }

    static Optional<Component> of(ComponentContents contents) {
        return Optional.empty();
    }
}
