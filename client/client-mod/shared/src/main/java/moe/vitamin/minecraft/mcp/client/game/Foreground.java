package moe.vitamin.minecraft.mcp.client.game;

import org.lwjgl.glfw.GLFWNativeWin32;
import org.lwjgl.system.JNI;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.system.Platform;
import org.lwjgl.system.windows.User32;

final class Foreground {

    private static final long GET_FOREGROUND_WINDOW = Platform.get() == Platform.WINDOWS
            ? User32.getLibrary().getFunctionAddress("GetForegroundWindow")
            : MemoryUtil.NULL;

    private Foreground() {
    }

    static boolean asksTheSystem() {
        return GET_FOREGROUND_WINDOW != MemoryUtil.NULL;
    }

    static boolean allows(long window) {
        return !asksTheSystem()
                || JNI.callP(GET_FOREGROUND_WINDOW) == GLFWNativeWin32.glfwGetWin32Window(window);
    }
}
