package moe.vitamin.minecraft.mcp.client.game;

import moe.vitamin.minecraft.mcp.client.input.TextField;
import moe.vitamin.minecraft.mcp.contract.client.ActExpect;
import net.minecraft.client.Minecraft;
import net.minecraft.client.ToggleKeyMapping;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.player.LocalPlayer;

final class GameRules {

    static final Class<?>[] TYPED = {char.class, int.class};

    private GameRules() {
    }

    static void pick() {
        Minecraft.getInstance().gameRenderer.pick(1.0F);
    }

    static boolean loaded(LocalPlayer player) {
        return player.hasClientLoaded();
    }

    static String controlKey() {
        return Minecraft.ON_OSX ? "key.keyboard.left.win" : "key.keyboard.left.control";
    }

    static String attackRefusedByItem(Minecraft minecraft, ActExpect expect) {
        return null;
    }

    static TextField ownField(Screen screen) {
        return null;
    }

    static boolean takeToggled(ToggleKeyMapping key) {
        return key.isDown();
    }

    static void handTogglesToScreen() {
    }
}
