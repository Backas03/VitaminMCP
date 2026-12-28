package moe.vitamin.minecraft.mcp.client.game;

import org.lwjgl.glfw.GLFW;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class KeptPicture {

    private static final Logger LOGGER = LoggerFactory.getLogger("vitaminmcp-client");

    private int framebuffer;
    private int pixels;
    private int width;
    private int height;
    private boolean broken;

    public void keep() {
        safely(() -> {
            int[] size = windowSize();
            if (size[0] < 1 || size[1] < 1) {
                return;
            }
            if (framebuffer == 0 || size[0] != width || size[1] != height) {
                make(size[0], size[1]);
            }
            copy(0, framebuffer, size, size);
        });
    }

    public void show() {
        if (framebuffer != 0) {
            safely(() -> copy(framebuffer, 0, new int[] {width, height}, windowSize()));
        }
    }

    public void forget() {
        if (framebuffer != 0) {
            GL30.glDeleteFramebuffers(framebuffer);
            GL30.glDeleteRenderbuffers(pixels);
            framebuffer = 0;
        }
    }

    private void make(int newWidth, int newHeight) {
        forget();
        width = newWidth;
        height = newHeight;
        framebuffer = GL30.glGenFramebuffers();
        pixels = GL30.glGenRenderbuffers();
        int bound = GL11.glGetInteger(GL30.GL_RENDERBUFFER_BINDING);
        GL30.glBindRenderbuffer(GL30.GL_RENDERBUFFER, pixels);
        GL30.glRenderbufferStorage(GL30.GL_RENDERBUFFER, GL11.GL_RGBA8, width, height);
        GL30.glBindRenderbuffer(GL30.GL_RENDERBUFFER, bound);
        GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, framebuffer);
        GL30.glFramebufferRenderbuffer(
                GL30.GL_DRAW_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, GL30.GL_RENDERBUFFER, pixels);
    }

    private static void copy(int from, int to, int[] size, int[] newSize) {
        GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, from);
        GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, to);
        GL30.glBlitFramebuffer(
                0, 0, size[0], size[1], 0, 0, newSize[0], newSize[1], GL11.GL_COLOR_BUFFER_BIT, GL11.GL_LINEAR);
    }

    private static int[] windowSize() {
        int[] width = new int[1];
        int[] height = new int[1];
        GLFW.glfwGetFramebufferSize(GLFW.glfwGetCurrentContext(), width, height);
        return new int[] {width[0], height[0]};
    }

    private void safely(Runnable drawing) {
        if (broken) {
            return;
        }
        int read = GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);
        int drawn = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
        boolean cut = GL11.glIsEnabled(GL11.GL_SCISSOR_TEST);
        GL11.glDisable(GL11.GL_SCISSOR_TEST);
        try {
            drawing.run();
        } catch (RuntimeException | LinkageError failure) {
            broken = true;
            LOGGER.error("VitaminMCP cannot keep the window's picture still while it draws another size for a "
                    + "screenshot. The window shows that size for a moment; everything else works", failure);
        } finally {
            if (cut) {
                GL11.glEnable(GL11.GL_SCISSOR_TEST);
            }
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, read);
            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, drawn);
        }
    }
}
