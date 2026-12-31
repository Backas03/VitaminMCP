package moe.vitamin.minecraft.mcp.server;

import java.io.IOException;
import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;
import moe.vitamin.minecraft.mcp.contract.client.Recording;
import moe.vitamin.minecraft.mcp.testkit.ClientLink;

final class Videos {

    static final String MP4 = "mp4";
    static final String GIF = "gif";
    static final String A_GIF = "a GIF with fewer pixels and only 10 pictures a second";

    private static final int MAX_REASON_CHARS = 200;

    private final ShotStore store;
    private final Ffmpeg ffmpeg;

    Videos(ShotStore store, Ffmpeg ffmpeg) {
        this.store = store;
        this.ffmpeg = ffmpeg;
    }

    record Made(Path unfinished, String format, int width, int height, String note) {
    }

    private interface Making {
        void into(Path file, ClientLink.Frames frames) throws IOException;
    }

    Made make(Recording recording, Supplier<ClientLink.Frames> frames,
            CompletableFuture<Void> stopped) throws IOException {
        Ffmpeg.Found found = ffmpeg.find();
        String note = found.note();
        if (found.program() != null) {
            try {
                Path file = made(frames, (into, read) -> ffmpeg.encode(found.program(),
                        new Timeline(read, Recording.FRAMES_PER_SECOND, recording.millis()),
                        into, stopped));
                return new Made(file, MP4, recording.width(), recording.height(), null);
            } catch (IOException e) {
                note = "ffmpeg could not make an MP4 ("
                        + ClientReport.printable(e.getMessage(), MAX_REASON_CHARS)
                        + "), so the video is " + A_GIF + ".";
            }
        }
        Gif.Size size = Gif.Size.of(recording.width(), recording.height());
        Path file = made(frames,
                (into, read) -> Gif.write(into, size, recording.millis(), read));
        return new Made(file, GIF, size.width(), size.height(), note);
    }

    private Path made(Supplier<ClientLink.Frames> frames, Making making) throws IOException {
        Path file = store.unfinished();
        boolean done = false;
        try (ClientLink.Frames read = frames.get()) {
            making.into(file, read);
            done = true;
            return file;
        } finally {
            if (!done) {
                store.discard(file);
            }
        }
    }
}
