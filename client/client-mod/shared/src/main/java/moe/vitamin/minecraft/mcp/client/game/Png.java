package moe.vitamin.minecraft.mcp.client.game;

import com.mojang.blaze3d.platform.NativeImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.channels.Channels;
import moe.vitamin.minecraft.mcp.client.mixin.NativeImageInvoker;

public final class Png {

    private Png() {
    }

    public static byte[] encode(NativeImage image) throws IOException {
        ByteArrayOutputStream png = new ByteArrayOutputStream();
        if (!((NativeImageInvoker) (Object) image).vitaminmcp$writeToChannel(Channels.newChannel(png))) {
            throw new IOException("The picture could not be encoded as PNG");
        }
        return png.toByteArray();
    }
}
