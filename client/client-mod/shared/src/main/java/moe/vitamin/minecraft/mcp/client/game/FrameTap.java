package moe.vitamin.minecraft.mcp.client.game;

import com.mojang.blaze3d.platform.Window;
import java.nio.ByteBuffer;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.concurrent.TimeUnit;
import moe.vitamin.minecraft.mcp.client.record.Film;
import moe.vitamin.minecraft.mcp.client.record.FrameSize;
import moe.vitamin.minecraft.mcp.client.record.Lens;
import moe.vitamin.minecraft.mcp.client.record.Pointer;
import net.minecraft.client.Minecraft;
import org.lwjgl.glfw.GLFW;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL21;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL32;

public final class FrameTap implements Lens {

    private static final int BUFFERS = 3;
    private static final int MOST_ERRORS = 16;
    private static final long LONGEST_READ = TimeUnit.SECONDS.toNanos(1);

    private record Shot(int buffer, long fence, int millis) {
    }

    private final Deque<Integer> free = new ArrayDeque<>();
    private final Deque<Shot> pending = new ArrayDeque<>();

    private FrameSize size;
    private Canvas frame;
    private Canvas half;
    private boolean checked;

    @Override
    public FrameSize open() {
        if (size != null) {
            return size;
        }
        int[] window = windowSize();
        if (window[0] < 1 || window[1] < 1) {
            return null;
        }
        FrameSize fitting = FrameSize.of(window[0], window[1]);
        frame = Canvas.of(fitting.width(), fitting.height());
        int bound = GL11.glGetInteger(GL21.GL_PIXEL_PACK_BUFFER_BINDING);
        for (int i = 0; i < BUFFERS; i++) {
            int buffer = GL15.glGenBuffers();
            free.add(buffer);
            GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, buffer);
            GL15.glBufferData(GL21.GL_PIXEL_PACK_BUFFER, fitting.bytes(), GL15.GL_STREAM_READ);
        }
        GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, bound);
        size = fitting;
        return size;
    }

    @Override
    public boolean aim(int millis) {
        int[] window = windowSize();
        if (window[0] < 1 || window[1] < 1) {
            return true;
        }
        Integer buffer = free.poll();
        if (buffer == null) {
            return false;
        }
        if (!checked) {
            errors();
        }
        Painting before = Painting.now();
        try {
            draw(window[0], window[1]);
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, frame.framebuffer());
            PixelPacking packing = PixelPacking.tight(buffer);
            try {
                GL11.glReadPixels(0, 0, size.width(), size.height(), GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, 0);
            } finally {
                packing.restore();
            }
        } finally {
            before.restore();
        }
        pending.add(new Shot(buffer, GL32.glFenceSync(GL32.GL_SYNC_GPU_COMMANDS_COMPLETE, 0), millis));
        if (!checked) {
            int error = errors();
            if (error != GL11.GL_NO_ERROR) {
                throw new IllegalStateException("The graphics card refused to copy the window, error " + error);
            }
            checked = true;
        }
        return true;
    }

    private static int errors() {
        int first = GL11.glGetError();
        for (int i = 0, next = first; i < MOST_ERRORS && next != GL11.GL_NO_ERROR; i++) {
            next = GL11.glGetError();
        }
        return first;
    }

    private void draw(int windowWidth, int windowHeight) {
        GL11.glDisable(GL11.GL_SCISSOR_TEST);
        GL11.glColorMask(true, true, true, true);
        int source = 0;
        int width = windowWidth;
        int height = windowHeight;
        FrameSize shown = size.shown(windowWidth, windowHeight);
        if (width > 2 * shown.width() || height > 2 * shown.height()) {
            Canvas smaller = half(Math.ceilDiv(width, 2), Math.ceilDiv(height, 2));
            blit(source, width, height, smaller.framebuffer(), 0, 0, smaller.width(), smaller.height());
            source = smaller.framebuffer();
            width = smaller.width();
            height = smaller.height();
        }
        int left = (size.width() - shown.width()) / 2;
        int top = (size.height() - shown.height()) / 2;
        if (!shown.equals(size)) {
            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, frame.framebuffer());
            GL11.glClearColor(0, 0, 0, 1);
            GL11.glClear(GL11.GL_COLOR_BUFFER_BIT);
        }
        blit(source, width, height, frame.framebuffer(), left, top + shown.height(), left + shown.width(), top);
        point(left, top, shown);
    }

    private void point(int left, int top, FrameSize shown) {
        Minecraft minecraft = Minecraft.getInstance();
        Window window = minecraft.getWindow();
        if (minecraft.screen == null || window.getScreenWidth() < 1 || window.getScreenHeight() < 1) {
            return;
        }
        int x = left + (int) (minecraft.mouseHandler.xpos() * shown.width() / window.getScreenWidth());
        int y = top + (int) (minecraft.mouseHandler.ypos() * shown.height() / window.getScreenHeight());
        GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, frame.framebuffer());
        GL11.glEnable(GL11.GL_SCISSOR_TEST);
        for (Pointer.Run run : Pointer.at(x, y, size)) {
            float shade = run.white() ? 1 : 0;
            GL11.glClearColor(shade, shade, shade, 1);
            GL11.glScissor(run.x(), run.y(), run.width(), run.height());
            GL11.glClear(GL11.GL_COLOR_BUFFER_BIT);
        }
    }

    private Canvas half(int width, int height) {
        if (half != null && (half.width() != width || half.height() != height)) {
            half.delete();
            half = null;
        }
        if (half == null) {
            half = Canvas.of(width, height);
        }
        return half;
    }

    private static void blit(int from, int width, int height, int to, int left, int first, int right, int second) {
        GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, from);
        GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, to);
        GL30.glBlitFramebuffer(0, 0, width, height, left, first, right, second,
                GL11.GL_COLOR_BUFFER_BIT, GL11.GL_LINEAR);
    }

    @Override
    public void collect(Film film, boolean all) {
        for (Shot shot = pending.peek(); shot != null; shot = pending.peek()) {
            int state = all
                    ? GL32.glClientWaitSync(shot.fence(), GL32.GL_SYNC_FLUSH_COMMANDS_BIT, LONGEST_READ)
                    : GL32.glClientWaitSync(shot.fence(), 0, 0);
            if (state != GL32.GL_ALREADY_SIGNALED && state != GL32.GL_CONDITION_SATISFIED) {
                return;
            }
            ByteBuffer blank = all ? film.nextBlank() : film.blank();
            if (blank == null) {
                return;
            }
            int bound = GL11.glGetInteger(GL21.GL_PIXEL_PACK_BUFFER_BINDING);
            GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, shot.buffer());
            GL15.glGetBufferSubData(GL21.GL_PIXEL_PACK_BUFFER, 0, blank);
            GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, bound);
            pending.remove();
            GL32.glDeleteSync(shot.fence());
            free.add(shot.buffer());
            film.expose(blank, shot.millis());
        }
    }

    @Override
    public void close() {
        for (Shot shot : pending) {
            GL32.glDeleteSync(shot.fence());
            GL15.glDeleteBuffers(shot.buffer());
        }
        pending.clear();
        free.forEach(GL15::glDeleteBuffers);
        free.clear();
        if (frame != null) {
            frame.delete();
            frame = null;
        }
        if (half != null) {
            half.delete();
            half = null;
        }
        size = null;
        checked = false;
    }

    private static int[] windowSize() {
        int[] width = new int[1];
        int[] height = new int[1];
        GLFW.glfwGetFramebufferSize(GameWindow.handle(), width, height);
        return new int[] {even(width[0]), even(height[0])};
    }

    private static int even(int length) {
        return length > 1 ? length / 2 * 2 : length;
    }

    private record Canvas(int framebuffer, int pixels, int width, int height) {

        static Canvas of(int width, int height) {
            int bound = GL11.glGetInteger(GL30.GL_RENDERBUFFER_BINDING);
            int drawn = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
            Canvas made = new Canvas(GL30.glGenFramebuffers(), GL30.glGenRenderbuffers(), width, height);
            GL30.glBindRenderbuffer(GL30.GL_RENDERBUFFER, made.pixels);
            GL30.glRenderbufferStorage(GL30.GL_RENDERBUFFER, GL11.GL_RGBA8, width, height);
            GL30.glBindRenderbuffer(GL30.GL_RENDERBUFFER, bound);
            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, made.framebuffer);
            GL30.glFramebufferRenderbuffer(
                    GL30.GL_DRAW_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, GL30.GL_RENDERBUFFER, made.pixels);
            int state = GL30.glCheckFramebufferStatus(GL30.GL_DRAW_FRAMEBUFFER);
            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, drawn);
            if (state != GL30.GL_FRAMEBUFFER_COMPLETE) {
                made.delete();
                throw new IllegalStateException("The graphics card made no picture of " + width + "x" + height
                        + " to record into, state " + state);
            }
            return made;
        }

        void delete() {
            GL30.glDeleteFramebuffers(framebuffer);
            GL30.glDeleteRenderbuffers(pixels);
        }
    }

    private record Painting(int read, int drawn, boolean cut, int[] scissor, int[] mask, float[] clear) {

        static Painting now() {
            int[] scissor = new int[4];
            GL11.glGetIntegerv(GL11.GL_SCISSOR_BOX, scissor);
            int[] mask = new int[4];
            GL11.glGetIntegerv(GL11.GL_COLOR_WRITEMASK, mask);
            float[] clear = new float[4];
            GL11.glGetFloatv(GL11.GL_COLOR_CLEAR_VALUE, clear);
            return new Painting(GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING),
                    GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING), GL11.glIsEnabled(GL11.GL_SCISSOR_TEST),
                    scissor, mask, clear);
        }

        void restore() {
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, read);
            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, drawn);
            if (cut) {
                GL11.glEnable(GL11.GL_SCISSOR_TEST);
            } else {
                GL11.glDisable(GL11.GL_SCISSOR_TEST);
            }
            GL11.glScissor(scissor[0], scissor[1], scissor[2], scissor[3]);
            GL11.glColorMask(mask[0] != 0, mask[1] != 0, mask[2] != 0, mask[3] != 0);
            GL11.glClearColor(clear[0], clear[1], clear[2], clear[3]);
        }
    }
}
