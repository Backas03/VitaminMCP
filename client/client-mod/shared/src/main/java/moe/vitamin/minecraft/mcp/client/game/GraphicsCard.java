package moe.vitamin.minecraft.mcp.client.game;

import com.mojang.blaze3d.systems.RenderSystem;

public final class GraphicsCard {

    private GraphicsCard() {
    }

    public static String name() {
        return RenderSystem.getDevice().getRenderer();
    }
}
