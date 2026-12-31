package moe.vitamin.minecraft.mcp.client.game;

import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL21;

record PixelPacking(int buffer, int[] values) {

    private static final int[] NAMES = {GL11.GL_PACK_ALIGNMENT, GL11.GL_PACK_ROW_LENGTH, GL11.GL_PACK_SKIP_ROWS,
            GL11.GL_PACK_SKIP_PIXELS, GL12.GL_PACK_IMAGE_HEIGHT, GL12.GL_PACK_SKIP_IMAGES};

    static PixelPacking tight(int target) {
        int[] values = new int[NAMES.length];
        for (int i = 0; i < NAMES.length; i++) {
            values[i] = GL11.glGetInteger(NAMES[i]);
        }
        PixelPacking before = new PixelPacking(GL11.glGetInteger(GL21.GL_PIXEL_PACK_BUFFER_BINDING), values);
        GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, target);
        for (int name : NAMES) {
            GL11.glPixelStorei(name, name == GL11.GL_PACK_ALIGNMENT ? 1 : 0);
        }
        return before;
    }

    void restore() {
        for (int i = 0; i < NAMES.length; i++) {
            GL11.glPixelStorei(NAMES[i], values[i]);
        }
        GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, buffer);
    }
}
