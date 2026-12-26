package moe.vitamin.minecraft.mcp.client.game;

import org.lwjgl.glfw.GLFW;

public final class CursorGrab {

    private boolean postponed;
    private int mode;
    private double x;
    private double y;

    public boolean postpone(boolean away, int wantedMode, double wantedX, double wantedY) {
        postponed = away;
        mode = wantedMode;
        x = wantedX;
        y = wantedY;
        return away;
    }

    public void catchUp() {
        if (!postponed || !GameWindow.focused()) {
            return;
        }
        postponed = false;
        if (GLFW.glfwGetInputMode(GameWindow.handle(), GLFW.GLFW_CURSOR) != mode) {
            InputDispatch.grab(mode, x, y);
        }
    }
}
