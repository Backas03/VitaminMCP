package moe.vitamin.minecraft.mcp.client.game;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.mojang.blaze3d.platform.NativeImage;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;

class PngTest {

    @Test
    void encodesInMemoryWithoutChangingAPixel() throws IOException {
        byte[] png;
        try (NativeImage image = new NativeImage(3, 2, false)) {
            image.fillRect(0, 0, 3, 2, 0xff0000ff);
            image.fillRect(2, 1, 1, 1, 0xff00ff00);
            png = Png.encode(image);
        }
        BufferedImage read = ImageIO.read(new ByteArrayInputStream(png));
        assertEquals(3, read.getWidth());
        assertEquals(2, read.getHeight());
        assertEquals(0xff00ff00, read.getRGB(2, 1));
        assertEquals(read.getRGB(0, 0), read.getRGB(1, 1));
        assertEquals(0xff, read.getRGB(0, 0) >>> 24);
    }
}
