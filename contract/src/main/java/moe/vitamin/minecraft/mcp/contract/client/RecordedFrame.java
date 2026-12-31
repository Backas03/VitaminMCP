package moe.vitamin.minecraft.mcp.contract.client;

import java.io.DataInputStream;
import java.io.DataOutput;
import java.io.EOFException;
import java.io.IOException;

public record RecordedFrame(int millis, byte[] jpeg) {

    public static final int HEADER_BYTES = 2 * Integer.BYTES;
    public static final int MAX_JPEG_BYTES = 16 * 1024 * 1024;

    public RecordedFrame {
        if (millis < 0) {
            throw new IllegalArgumentException("millis must not be negative but was: " + millis);
        }
        if (jpeg.length < 1 || jpeg.length > MAX_JPEG_BYTES) {
            throw new IllegalArgumentException(
                    "a frame must have from 1 to " + MAX_JPEG_BYTES + " bytes but had: " + jpeg.length);
        }
    }

    public void write(DataOutput out) throws IOException {
        out.writeInt(millis);
        out.writeInt(jpeg.length);
        out.write(jpeg);
    }

    public static RecordedFrame read(DataInputStream in) throws IOException {
        int first = in.read();
        if (first < 0) {
            return null;
        }
        byte[] rest = new byte[HEADER_BYTES - 1];
        in.readFully(rest);
        int millis = first << 24 | whole(rest[0]) << 16 | whole(rest[1]) << 8 | whole(rest[2]);
        int length = whole(rest[3]) << 24 | whole(rest[4]) << 16 | whole(rest[5]) << 8 | whole(rest[6]);
        if (millis < 0 || length < 1 || length > MAX_JPEG_BYTES) {
            throw new IOException("These are not recorded frames: a frame of " + length + " bytes at " + millis + " ms");
        }
        byte[] jpeg = in.readNBytes(length);
        if (jpeg.length < length) {
            throw new EOFException("The recording broke off inside a frame");
        }
        return new RecordedFrame(millis, jpeg);
    }

    private static int whole(byte value) {
        return Byte.toUnsignedInt(value);
    }
}
