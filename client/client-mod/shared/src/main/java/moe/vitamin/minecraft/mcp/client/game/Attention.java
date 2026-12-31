package moe.vitamin.minecraft.mcp.client.game;

import net.minecraft.client.Minecraft;

public final class Attention {

    private Attention() {
    }

    public static void keep() {
        Minecraft.getInstance().getFramerateLimitTracker().onInputReceived();
    }
}
