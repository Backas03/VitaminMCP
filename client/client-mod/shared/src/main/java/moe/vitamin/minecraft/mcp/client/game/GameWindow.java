package moe.vitamin.minecraft.mcp.client.game;

import com.mojang.blaze3d.systems.RenderSystem;
import moe.vitamin.minecraft.mcp.client.capture.PlainText;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.DirectJoinServerScreen;
import net.minecraft.client.gui.screens.EditServerScreen;
import net.minecraft.client.gui.screens.ReceivingLevelScreen;
import net.minecraft.client.gui.screens.Screen;
import org.lwjgl.glfw.GLFW;

public final class GameWindow {

    private GameWindow() {
    }

    static long handle() {
        return Minecraft.getInstance().getWindow().getWindow();
    }

    public static String renderer() {
        return RenderSystem.getDevice().getRenderer();
    }

    public static boolean focused() {
        return GLFW.glfwGetWindowAttrib(handle(), GLFW.GLFW_FOCUSED) == GLFW.GLFW_TRUE
                && Foreground.allows(handle());
    }

    public static boolean minimized() {
        return GLFW.glfwGetWindowAttrib(handle(), GLFW.GLFW_ICONIFIED) == GLFW.GLFW_TRUE;
    }

    public static boolean loadingTerrain(Screen screen) {
        return screen instanceof ReceivingLevelScreen;
    }

    static boolean asksForAnAddress(Screen screen) {
        return screen instanceof DirectJoinServerScreen || screen instanceof EditServerScreen;
    }

    public static String describe(Screen screen) {
        if (screen == null) {
            return null;
        }
        String title = screen.getTitle().getString(PlainText.LONGEST_READ);
        return title.isBlank() ? screen.getClass().getName() : title;
    }
}
