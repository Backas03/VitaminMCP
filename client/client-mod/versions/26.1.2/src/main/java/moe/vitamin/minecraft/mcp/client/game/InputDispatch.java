package moe.vitamin.minecraft.mcp.client.game;

import com.mojang.blaze3d.platform.InputConstants;
import moe.vitamin.minecraft.mcp.client.mixin.KeyboardHandlerInvoker;
import moe.vitamin.minecraft.mcp.client.mixin.MouseHandlerInvoker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonInfo;
import org.lwjgl.glfw.GLFW;

final class InputDispatch {

    private InputDispatch() {
    }

    static void key(int keyCode, boolean down, int modifiers) {
        keyboard().vitaminmcp$keyPress(
                GameWindow.handle(),
                action(down),
                new KeyEvent(keyCode, GLFW.glfwGetKeyScancode(keyCode), modifiers));
    }

    static void button(int button, boolean down, int modifiers) {
        mouse().vitaminmcp$onButton(
                GameWindow.handle(), new MouseButtonInfo(button, modifiers), action(down));
    }

    static void cursor(double x, double y) {
        mouse().vitaminmcp$onMove(GameWindow.handle(), x, y);
    }

    static void scroll(double amount) {
        mouse().vitaminmcp$onScroll(GameWindow.handle(), 0, amount);
    }

    static void grab(int mode, double x, double y) {
        InputConstants.grabOrReleaseMouse(Minecraft.getInstance().getWindow(), mode, x, y);
    }

    static void character(int codePoint, int modifiers) {
        keyboard().vitaminmcp$charTyped(GameWindow.handle(), new CharacterEvent(codePoint));
    }

    private static KeyboardHandlerInvoker keyboard() {
        return (KeyboardHandlerInvoker) Minecraft.getInstance().keyboardHandler;
    }

    private static MouseHandlerInvoker mouse() {
        return (MouseHandlerInvoker) Minecraft.getInstance().mouseHandler;
    }

    private static int action(boolean down) {
        return down ? GLFW.GLFW_PRESS : GLFW.GLFW_RELEASE;
    }
}
