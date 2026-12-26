package moe.vitamin.minecraft.mcp.client.game;

import com.mojang.blaze3d.platform.GlUtil;

public final class GraphicsCard {

    private GraphicsCard() {
    }

    public static String name() {
        return GlUtil.getRenderer();
    }
}
