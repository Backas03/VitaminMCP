package moe.vitamin.minecraft.mcp.client.game;

import java.nio.ByteBuffer;
import java.util.Base64;
import moe.vitamin.minecraft.mcp.client.control.WindowPicture;
import org.lwjgl.glfw.GLFW;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL21;
import org.lwjgl.opengl.GL30;
import org.lwjgl.system.MemoryUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class Border {

    private static final Logger LOGGER = LoggerFactory.getLogger("vitaminmcp-client");
    private static final float REACH = 0.06f;
    private static final int LEAST_REACH = 16;
    private static final int RGB = 3;
    private static final int[] SWITCHES = {GL11.GL_BLEND, GL11.GL_DEPTH_TEST, GL11.GL_CULL_FACE,
            GL11.GL_SCISSOR_TEST, GL11.GL_STENCIL_TEST, GL11.GL_COLOR_LOGIC_OP};
    private static final int[] PACKING = {GL11.GL_PACK_ALIGNMENT, GL11.GL_PACK_ROW_LENGTH, GL11.GL_PACK_SKIP_ROWS,
            GL11.GL_PACK_SKIP_PIXELS, GL12.GL_PACK_IMAGE_HEIGHT, GL12.GL_PACK_SKIP_IMAGES};
    private static final String VERTEX = """
            #version 150
            void main() {
                vec2 corner = vec2(float(gl_VertexID == 1), float(gl_VertexID == 2));
                gl_Position = vec4(corner * 4.0 - 1.0, 0.0, 1.0);
            }
            """;
    private static final String FRAGMENT = """
            #version 150
            uniform vec2 size;
            uniform float reach;
            uniform float strength;
            out vec4 color;
            void main() {
                vec2 inside = min(gl_FragCoord.xy, size - gl_FragCoord.xy);
                float glow = 1.0 - min(inside.x, inside.y) / reach;
                if (glow <= 0.0) {
                    discard;
                }
                color = vec4(0.851, 0.467, 0.341, strength * glow * glow);
            }
            """;

    private int program;
    private int vertices;
    private int size;
    private int reach;
    private int strength;
    private boolean broken;

    public void draw(float glow) {
        long window = GLFW.glfwGetCurrentContext();
        if (broken || glow <= 0 || window == 0) {
            return;
        }
        int[] width = new int[1];
        int[] height = new int[1];
        GLFW.glfwGetFramebufferSize(window, width, height);
        if (width[0] < 1 || height[0] < 1) {
            return;
        }
        try {
            Drawing before = Drawing.now();
            try {
                if (program == 0) {
                    prepare();
                }
                paint(width[0], height[0], glow);
            } finally {
                before.restore();
            }
        } catch (RuntimeException | LinkageError failure) {
            broken = true;
            LOGGER.error("VitaminMCP cannot draw the border that shows when it uses the game. The title of the window "
                    + "still says so; everything else works", failure);
        }
    }

    private void paint(int width, int height, float glow) {
        GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, 0);
        GL11.glViewport(0, 0, width, height);
        for (int one : SWITCHES) {
            GL11.glDisable(one);
        }
        GL11.glEnable(GL11.GL_BLEND);
        GL14.glBlendEquation(GL14.GL_FUNC_ADD);
        GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
        GL11.glColorMask(true, true, true, false);
        GL20.glUseProgram(program);
        GL30.glBindVertexArray(vertices);
        GL20.glUniform2f(size, width, height);
        GL20.glUniform1f(reach, Math.max(LEAST_REACH, Math.min(width, height) * REACH));
        GL20.glUniform1f(strength, glow);
        GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
    }

    private void prepare() {
        GL.getCapabilities();
        int linked = GL20.glCreateProgram();
        int vertex = shader(GL20.GL_VERTEX_SHADER, VERTEX);
        int fragment = shader(GL20.GL_FRAGMENT_SHADER, FRAGMENT);
        GL20.glAttachShader(linked, vertex);
        GL20.glAttachShader(linked, fragment);
        GL20.glLinkProgram(linked);
        GL20.glDeleteShader(vertex);
        GL20.glDeleteShader(fragment);
        if (GL20.glGetProgrami(linked, GL20.GL_LINK_STATUS) == GL11.GL_FALSE) {
            throw new IllegalStateException("The border's program does not link: " + GL20.glGetProgramInfoLog(linked));
        }
        size = GL20.glGetUniformLocation(linked, "size");
        reach = GL20.glGetUniformLocation(linked, "reach");
        strength = GL20.glGetUniformLocation(linked, "strength");
        vertices = GL30.glGenVertexArrays();
        program = linked;
    }

    private static int shader(int type, String source) {
        int shader = GL20.glCreateShader(type);
        GL20.glShaderSource(shader, source);
        GL20.glCompileShader(shader);
        if (GL20.glGetShaderi(shader, GL20.GL_COMPILE_STATUS) == GL11.GL_FALSE) {
            throw new IllegalStateException("The border's shader does not compile: "
                    + GL20.glGetShaderInfoLog(shader));
        }
        return shader;
    }

    public static WindowPicture picture(int drawnWidth, int drawnHeight, int drawnGuiScale) {
        int[] width = new int[1];
        int[] height = new int[1];
        GLFW.glfwGetFramebufferSize(GLFW.glfwGetCurrentContext(), width, height);
        int framebuffer = GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);
        int buffer = GL11.glGetInteger(GL21.GL_PIXEL_PACK_BUFFER_BINDING);
        int[] packing = new int[PACKING.length];
        for (int i = 0; i < PACKING.length; i++) {
            packing[i] = GL11.glGetInteger(PACKING[i]);
        }
        ByteBuffer pixels = MemoryUtil.memAlloc(width[0] * height[0] * RGB);
        try {
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, 0);
            GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, 0);
            for (int one : PACKING) {
                GL11.glPixelStorei(one, one == GL11.GL_PACK_ALIGNMENT ? 1 : 0);
            }
            GL11.glReadPixels(0, 0, width[0], height[0], GL11.GL_RGB, GL11.GL_UNSIGNED_BYTE, pixels);
            byte[] rgb = new byte[pixels.remaining()];
            pixels.get(rgb);
            return new WindowPicture(width[0], height[0], drawnWidth, drawnHeight, drawnGuiScale,
                    Base64.getEncoder().encodeToString(rgb));
        } finally {
            MemoryUtil.memFree(pixels);
            for (int i = 0; i < PACKING.length; i++) {
                GL11.glPixelStorei(PACKING[i], packing[i]);
            }
            GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, buffer);
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, framebuffer);
        }
    }

    record Drawing(int framebuffer, int program, int vertices, boolean[] switches, int[] viewport, int[] mask,
            int[] blend) {

        private static final int[] BLENDING = {GL14.GL_BLEND_SRC_RGB, GL14.GL_BLEND_DST_RGB, GL14.GL_BLEND_SRC_ALPHA,
                GL14.GL_BLEND_DST_ALPHA, GL20.GL_BLEND_EQUATION_RGB, GL20.GL_BLEND_EQUATION_ALPHA};

        static Drawing now() {
            boolean[] switches = new boolean[SWITCHES.length];
            for (int i = 0; i < SWITCHES.length; i++) {
                switches[i] = GL11.glIsEnabled(SWITCHES[i]);
            }
            int[] viewport = new int[4];
            GL11.glGetIntegerv(GL11.GL_VIEWPORT, viewport);
            int[] mask = new int[4];
            GL11.glGetIntegerv(GL11.GL_COLOR_WRITEMASK, mask);
            int[] blend = new int[BLENDING.length];
            for (int i = 0; i < BLENDING.length; i++) {
                blend[i] = GL11.glGetInteger(BLENDING[i]);
            }
            return new Drawing(GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING),
                    GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM), GL11.glGetInteger(GL30.GL_VERTEX_ARRAY_BINDING),
                    switches, viewport, mask, blend);
        }

        void restore() {
            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, framebuffer);
            GL20.glUseProgram(program);
            GL30.glBindVertexArray(vertices);
            for (int i = 0; i < SWITCHES.length; i++) {
                if (switches[i]) {
                    GL11.glEnable(SWITCHES[i]);
                } else {
                    GL11.glDisable(SWITCHES[i]);
                }
            }
            GL11.glViewport(viewport[0], viewport[1], viewport[2], viewport[3]);
            GL11.glColorMask(mask[0] != 0, mask[1] != 0, mask[2] != 0, mask[3] != 0);
            GL14.glBlendFuncSeparate(blend[0], blend[1], blend[2], blend[3]);
            GL20.glBlendEquationSeparate(blend[4], blend[5]);
        }
    }
}
