package moe.vitamin.minecraft.mcp.client.game;

import com.mojang.blaze3d.platform.InputConstants;
import java.util.List;
import moe.vitamin.minecraft.mcp.client.mixin.KeyRoutesAccessor;
import net.minecraft.client.KeyMapping;

final class KeyRoutes {

    private KeyRoutes() {
    }

    static List<KeyMapping> of(String key) {
        Object routed = KeyRoutesAccessor.vitaminmcp$routes().get(InputConstants.getKey(key));
        if (routed instanceof List<?> several) {
            return several.stream().map(KeyMapping.class::cast).toList();
        }
        return routed == null ? List.of() : List.of((KeyMapping) routed);
    }
}
