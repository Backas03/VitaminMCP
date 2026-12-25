package moe.vitamin.minecraft.mcp.smoke;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.function.IntBinaryOperator;
import java.util.zip.Adler32;
import java.util.zip.CRC32;

final class Png {

    private static final int STORED_BLOCK = 65535;

    private Png() {
    }

    static byte[] opaque(int width, int height, IntBinaryOperator rgbAt) throws IOException {
        ByteArrayOutputStream raw = new ByteArrayOutputStream();
        for (int y = 0; y < height; y++) {
            raw.write(0);
            for (int x = 0; x < width; x++) {
                int rgb = rgbAt.applyAsInt(x, y);
                raw.write(rgb >> 16);
                raw.write(rgb >> 8);
                raw.write(rgb);
                raw.write(255);
            }
        }
        ByteArrayOutputStream header = new ByteArrayOutputStream();
        DataOutputStream fields = new DataOutputStream(header);
        fields.writeInt(width);
        fields.writeInt(height);
        fields.write(new byte[] {8, 6, 0, 0, 0});

        ByteArrayOutputStream png = new ByteArrayOutputStream();
        png.write(new byte[] {(byte) 137, 80, 78, 71, 13, 10, 26, 10});
        chunk(png, "IHDR", header.toByteArray());
        chunk(png, "IDAT", stored(raw.toByteArray()));
        chunk(png, "IEND", new byte[0]);
        return png.toByteArray();
    }

    private static byte[] stored(byte[] data) throws IOException {
        ByteArrayOutputStream zlib = new ByteArrayOutputStream();
        zlib.write(0x78);
        zlib.write(0x01);
        int offset = 0;
        do {
            int length = Math.min(STORED_BLOCK, data.length - offset);
            zlib.write(offset + length == data.length ? 1 : 0);
            zlib.write(length);
            zlib.write(length >> 8);
            zlib.write(~length);
            zlib.write(~length >> 8);
            zlib.write(data, offset, length);
            offset += length;
        } while (offset < data.length);
        Adler32 checksum = new Adler32();
        checksum.update(data);
        new DataOutputStream(zlib).writeInt((int) checksum.getValue());
        return zlib.toByteArray();
    }

    private static void chunk(ByteArrayOutputStream png, String type, byte[] data) throws IOException {
        byte[] name = type.getBytes(StandardCharsets.US_ASCII);
        CRC32 crc = new CRC32();
        crc.update(name);
        crc.update(data);
        DataOutputStream out = new DataOutputStream(png);
        out.writeInt(data.length);
        out.write(name);
        out.write(data);
        out.writeInt((int) crc.getValue());
    }
}
