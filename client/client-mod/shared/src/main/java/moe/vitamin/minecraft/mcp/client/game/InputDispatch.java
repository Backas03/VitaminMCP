package moe.vitamin.minecraft.mcp.client.game;

import com.mojang.blaze3d.platform.InputConstants;
import moe.vitamin.minecraft.mcp.client.mixin.KeyboardHandlerInvoker;
import moe.vitamin.minecraft.mcp.client.mixin.MouseHandlerInvoker;
import net.minecraft.client.Minecraft;
import org.lwjgl.glfw.GLFW;

final class InputDispatch {

    private InputDispatch() {
    }

    static void key(int keyCode, boolean down, int modifiers) {
        Minecraft.getInstance().keyboardHandler.keyPress(
                GameWindow.handle(), keyCode, GLFW.glfwGetKeyScancode(keyCode), action(down), modifiers);
    }

    static void button(int button, boolean down, int modifiers) {
        mouse().vitaminmcp$onPress(GameWindow.handle(), button, action(down), modifiers);
    }

    static void cursor(double x, double y) {
        mouse().vitaminmcp$onMove(GameWindow.handle(), x, y);
    }

    static void scroll(double amount) {
        mouse().vitaminmcp$onScroll(GameWindow.handle(), 0, amount);
    }

    static void grab(int mode, double x, double y) {
        InputConstants.grabOrReleaseMouse(GameWindow.handle(), mode, x, y);
    }

    static void character(int codePoint, int modifiers) {
        ((KeyboardHandlerInvoker) Minecraft.getInstance().keyboardHandler)
                .vitaminmcp$charTyped(GameWindow.handle(), codePoint, modifiers);
    }

    private static MouseHandlerInvoker mouse() {
        return (MouseHandlerInvoker) Minecraft.getInstance().mouseHandler;
    }

    private static int action(boolean down) {
        return down ? GLFW.GLFW_PRESS : GLFW.GLFW_RELEASE;
    }
}
