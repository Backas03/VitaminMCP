package moe.vitamin.minecraft.mcp.client.record;

import java.awt.Transparency;
import java.awt.color.ColorSpace;
import java.awt.image.BufferedImage;
import java.awt.image.ComponentColorModel;
import java.awt.image.DataBuffer;
import java.awt.image.DataBufferByte;
import java.awt.image.Raster;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.IntBuffer;
import java.util.Iterator;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.MemoryCacheImageOutputStream;

final class JpegPress implements AutoCloseable {

    private static final float QUALITY = 0.8f;
    private static final int CHANNELS = 3;

    private final FrameSize size;
    private final byte[] rgb;
    private final int[] row;
    private final IIOImage image;
    private final ImageWriter writer;
    private final ImageWriteParam settings;

    JpegPress(FrameSize size) throws IOException {
        this.size = size;
        rgb = new byte[size.width() * size.height() * CHANNELS];
        row = new int[size.width()];
        image = new IIOImage(new BufferedImage(
                new ComponentColorModel(ColorSpace.getInstance(ColorSpace.CS_sRGB), false, false, Transparency.OPAQUE,
                        DataBuffer.TYPE_BYTE),
                Raster.createInterleavedRaster(new DataBufferByte(rgb, rgb.length), size.width(), size.height(),
                        size.width() * CHANNELS, CHANNELS, new int[] {0, 1, 2}, null),
                false, null), null, null);
        Iterator<ImageWriter> writers = ImageIO.getImageWritersByFormatName("jpeg");
        if (!writers.hasNext()) {
            throw new IOException("This Java cannot write JPEG pictures");
        }
        writer = writers.next();
        settings = writer.getDefaultWriteParam();
        settings.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
        settings.setCompressionQuality(QUALITY);
    }

    byte[] press(ByteBuffer rgba) throws IOException {
        IntBuffer pixels = rgba.duplicate().order(ByteOrder.LITTLE_ENDIAN).asIntBuffer();
        for (int y = 0, at = 0; y < size.height(); y++) {
            pixels.get(row);
            for (int pixel : row) {
                rgb[at++] = (byte) pixel;
                rgb[at++] = (byte) (pixel >> 8);
                rgb[at++] = (byte) (pixel >> 16);
            }
        }
        ByteArrayOutputStream jpeg = new ByteArrayOutputStream(rgb.length / 8);
        try (MemoryCacheImageOutputStream out = new MemoryCacheImageOutputStream(jpeg)) {
            writer.setOutput(out);
            writer.write(null, image, settings);
        }
        return jpeg.toByteArray();
    }

    @Override
    public void close() {
        writer.dispose();
    }
}
