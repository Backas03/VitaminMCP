package moe.vitamin.minecraft.mcp.client.game;

import moe.vitamin.minecraft.mcp.contract.client.ActExpect;
import net.minecraft.client.Minecraft;
import net.minecraft.client.ToggleKeyMapping;

final class GameRules {

    static final Class<?>[] TYPED = {char.class, int.class};

    private GameRules() {
    }

    static String controlKey() {
        return Minecraft.ON_OSX ? "key.keyboard.left.win" : "key.keyboard.left.control";
    }

    static String attackRefusedByItem(Minecraft minecraft, ActExpect expect) {
        return null;
    }

    static boolean takeToggled(ToggleKeyMapping key) {
        return key.isDown();
    }

    static void handTogglesToScreen() {
    }
}
