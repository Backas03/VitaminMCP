package moe.vitamin.minecraft.mcp.client.game;

import com.mojang.blaze3d.platform.Window;
import moe.vitamin.minecraft.mcp.client.capture.View;
import moe.vitamin.minecraft.mcp.client.control.Refusal;
import moe.vitamin.minecraft.mcp.client.mixin.WindowInvoker;
import moe.vitamin.minecraft.mcp.contract.client.ClientError;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import org.lwjgl.glfw.GLFW;
import org.lwjgl.opengl.GL11;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class DrawnView {

    private static final Logger LOGGER = LoggerFactory.getLogger("vitaminmcp-client");

    private View wanted;
    private boolean leaving;
    private boolean failed;
    private Screen failedOn;
    private boolean layingOut;

    public void change(View view) {
        if (view != null) {
            requireFits(view);
        }
        wanted = view;
        leaving = view == null;
        failed = false;
        if (leaving) {
            applySafely();
        } else {
            apply();
        }
    }

    public void frameStarted() {
        boolean anotherChance = failed && wanted == null && Minecraft.getInstance().screen != failedOn;
        if (leaving || anotherChance || !failed && !shown()) {
            applySafely();
        }
    }

    public boolean layingOut() {
        return layingOut;
    }

    public boolean changed() {
        return wanted != null || leaving;
    }

    public boolean shown() {
        Window window = Minecraft.getInstance().getWindow();
        return wanted == null || wanted.width() == null
                || window.getWidth() == wanted.width() && window.getHeight() == wanted.height();
    }

    public int width() {
        return Minecraft.getInstance().getWindow().getWidth();
    }

    public int height() {
        return Minecraft.getInstance().getWindow().getHeight();
    }

    public int guiScale(int chosen) {
        View view = wanted;
        return view == null || view.guiScale() == null ? chosen : view.guiScale();
    }

    public static int guiScale() {
        double scale = Minecraft.getInstance().getWindow().getGuiScale();
        return (int) scale;
    }

    private static void requireFits(View view) {
        int most = GL11.glGetInteger(GL11.GL_MAX_TEXTURE_SIZE);
        if (view.width() != null && Math.max(view.width(), view.height()) > most) {
            throw new Refusal(ClientError.BAD_REQUEST, "The graphics card of this computer draws at most " + most
                    + " pixels a side. Ask for a smaller width and height.");
        }
    }

    private void applySafely() {
        failed = false;
        failedOn = null;
        try {
            apply();
        } catch (RuntimeException | LinkageError | OutOfMemoryError failure) {
            leaving = false;
            failed = true;
            failedOn = Minecraft.getInstance().screen;
            LOGGER.error("VitaminMCP could not lay out the open screen again around a screenshot at another size. "
                    + "Close that screen if it looks wrong", failure);
        }
    }

    private void apply() {
        Window window = Minecraft.getInstance().getWindow();
        int[] width = new int[1];
        int[] height = new int[1];
        if (wanted != null && wanted.width() != null) {
            width[0] = wanted.width();
            height[0] = wanted.height();
        } else {
            GLFW.glfwGetFramebufferSize(GameWindow.handle(), width, height);
        }
        if (width[0] < 1 || height[0] < 1) {
            return;
        }
        boolean sameSize = window.getWidth() == width[0] && window.getHeight() == height[0];
        layingOut = true;
        try {
            ((WindowInvoker) (Object) window).vitaminmcp$onFramebufferResize(GameWindow.handle(), width[0], height[0]);
            if (sameSize) {
                Layout.again();
            }
        } finally {
            layingOut = false;
        }
        leaving = false;
    }
}
