package moe.vitamin.minecraft.mcp.client.game;

import net.minecraft.client.Minecraft;

final class Layout {

    private Layout() {
    }

    static void again() {
        Minecraft.getInstance().resizeDisplay();
    }
}
