package moe.vitamin.minecraft.mcp.server;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import javax.imageio.ImageIO;
import moe.vitamin.minecraft.mcp.contract.client.RecordedFrame;
import moe.vitamin.minecraft.mcp.testkit.ClientLink;

final class Film implements ClientLink.Frames {

    private final Iterator<RecordedFrame> frames;

    Film(List<RecordedFrame> frames) {
        this.frames = frames.iterator();
    }

    @Override
    public RecordedFrame next() {
        return frames.hasNext() ? frames.next() : null;
    }

    @Override
    public void close() {
    }

    static List<RecordedFrame> of(int width, int height, int every, Color... colours)
            throws IOException {
        List<RecordedFrame> film = new ArrayList<>();
        for (Color colour : colours) {
            film.add(new RecordedFrame(film.size() * every, jpeg(width, height, colour)));
        }
        return film;
    }

    private static byte[] jpeg(int width, int height, Color colour) throws IOException {
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = image.createGraphics();
        graphics.setColor(colour);
        graphics.fillRect(0, 0, width, height);
        graphics.dispose();
        ByteArrayOutputStream jpeg = new ByteArrayOutputStream();
        ImageIO.write(image, "jpeg", jpeg);
        return jpeg.toByteArray();
    }
}
