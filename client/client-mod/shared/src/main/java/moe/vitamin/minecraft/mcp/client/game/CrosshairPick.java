package moe.vitamin.minecraft.mcp.client.game;

import net.minecraft.client.Minecraft;

final class CrosshairPick {

    private CrosshairPick() {
    }

    static void now() {
        Minecraft.getInstance().gameRenderer.pick(1.0F);
    }
}
