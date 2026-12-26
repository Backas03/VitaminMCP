package moe.vitamin.minecraft.mcp.client.game;

import moe.vitamin.minecraft.mcp.client.mixin.PickInvoker;
import net.minecraft.client.Minecraft;

final class CrosshairPick {

    private CrosshairPick() {
    }

    static void now() {
        ((PickInvoker) Minecraft.getInstance()).vitaminmcp$pick(1.0F);
    }
}
