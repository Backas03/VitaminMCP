package moe.vitamin.minecraft.mcp.client.record;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import moe.vitamin.minecraft.mcp.client.control.Refusal;
import moe.vitamin.minecraft.mcp.contract.client.RecordedFrame;
import moe.vitamin.minecraft.mcp.contract.client.Recording;
import org.lwjgl.system.MemoryUtil;

public final class Film {

    private static final int MOST_PRESSES = 3;
    private static final int CORES_FOR_A_PRESS = 2;
    private static final int SPARE_BLANKS = 2;
    private static final int LONGEST_PRESS_SECONDS = 1;
    private static final long SPACE_TO_LEAVE = 1024L * 1024 * 1024;
    private static final int COPY_BYTES = 1024 * 1024;

    private final FileChannel file;
    private final FrameSize size;
    private final List<ByteBuffer> buffers = new ArrayList<>();
    private final BlockingQueue<ByteBuffer> blanks;
    private final BlockingQueue<JpegPress> idle;
    private final ExecutorService pressing;
    private final ExecutorService storing = Executors.newSingleThreadExecutor(threads("VitaminMCP-client-film"));
    private final CompletableFuture<Void> developed = new CompletableFuture<>();

    private volatile long bytes;
    private volatile int frames;
    private volatile Throwable failure;

    private Film(FileChannel file, FrameSize size, int presses) throws IOException {
        this.file = file;
        this.size = size;
        idle = new ArrayBlockingQueue<>(presses);
        for (int i = 0; i < presses; i++) {
            idle.add(new JpegPress(size));
        }
        blanks = new ArrayBlockingQueue<>(presses + SPARE_BLANKS);
        try {
            for (int i = 0; i < presses + SPARE_BLANKS; i++) {
                buffers.add(MemoryUtil.memAlloc(size.bytes()));
            }
        } catch (OutOfMemoryError failure) {
            buffers.forEach(MemoryUtil::memFree);
            throw failure;
        }
        blanks.addAll(buffers);
        pressing = Executors.newFixedThreadPool(presses, threads("VitaminMCP-client-press"));
    }

    static Film of(FrameSize size) throws IOException {
        int cores = Runtime.getRuntime().availableProcessors();
        return of(size, Math.clamp(cores / CORES_FOR_A_PRESS, 1, MOST_PRESSES),
                Path.of(System.getProperty("java.io.tmpdir")));
    }

    static Film of(FrameSize size, int presses, Path folder) throws IOException {
        if (Files.getFileStore(folder).getUsableSpace() < SPACE_TO_LEAVE + Recording.MAX_BYTES) {
            throw Refusal.conflict("disk_full", "There is too little space left in " + folder
                    + " to record. Free " + (SPACE_TO_LEAVE + Recording.MAX_BYTES >> 20) + " MB there and try again.");
        }
        Path path = Files.createTempFile(folder, "vitaminmcp-recording-", ".tmp");
        FileChannel file = null;
        try {
            file = FileChannel.open(path, StandardOpenOption.READ, StandardOpenOption.WRITE,
                    StandardOpenOption.DELETE_ON_CLOSE);
            return new Film(file, size, presses);
        } catch (IOException | RuntimeException | LinkageError | OutOfMemoryError failure) {
            if (file != null) {
                file.close();
            }
            Files.deleteIfExists(path);
            throw failure;
        }
    }

    private static ThreadFactory threads(String name) {
        return task -> {
            Thread thread = new Thread(task, name);
            thread.setDaemon(true);
            return thread;
        };
    }

    public FrameSize size() {
        return size;
    }

    public ByteBuffer blank() {
        ByteBuffer blank = blanks.poll();
        return blank == null ? null : blank.clear();
    }

    public ByteBuffer nextBlank() {
        try {
            ByteBuffer blank = blanks.poll(LONGEST_PRESS_SECONDS, TimeUnit.SECONDS);
            return blank == null ? null : blank.clear();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return null;
        }
    }

    public void expose(ByteBuffer pixels, int millis) {
        CompletableFuture<byte[]> pressed = CompletableFuture.supplyAsync(() -> press(pixels), pressing)
                .whenComplete((jpeg, failed) -> blanks.add(pixels));
        storing.execute(() -> store(pressed, millis));
    }

    private byte[] press(ByteBuffer pixels) {
        JpegPress press = idle.remove();
        try {
            return press.press(pixels);
        } catch (IOException failed) {
            throw new CompletionException(failed);
        } finally {
            idle.add(press);
        }
    }

    private void store(CompletableFuture<byte[]> pressed, int millis) {
        try {
            byte[] jpeg = pressed.join();
            if (failure == null) {
                append(new RecordedFrame(millis, jpeg));
            }
        } catch (IOException | RuntimeException | LinkageError | OutOfMemoryError failed) {
            if (failure == null) {
                failure = failed;
            }
        }
    }

    private void append(RecordedFrame frame) throws IOException {
        ByteArrayOutputStream written = new ByteArrayOutputStream(RecordedFrame.HEADER_BYTES + frame.jpeg().length);
        frame.write(new DataOutputStream(written));
        ByteBuffer whole = ByteBuffer.wrap(written.toByteArray());
        long at = bytes;
        while (whole.hasRemaining()) {
            at += file.write(whole, at);
        }
        bytes = at;
        frames = frames + 1;
    }

    public CompletableFuture<Void> develop() {
        storing.execute(() -> {
            buffers.forEach(MemoryUtil::memFree);
            idle.forEach(JpegPress::close);
            developed.complete(null);
        });
        pressing.shutdown();
        storing.shutdown();
        return developed;
    }

    long bytes() {
        return bytes;
    }

    int frames() {
        return frames;
    }

    Throwable failure() {
        return failure;
    }

    void copyTo(OutputStream out) throws IOException {
        long length = bytes;
        ByteBuffer part = ByteBuffer.allocate(COPY_BYTES);
        for (long at = 0; at < length; ) {
            part.clear().limit((int) Math.min(part.capacity(), length - at));
            int read = file.read(part, at);
            if (read < 0) {
                throw new IOException("The recording is shorter than it was");
            }
            out.write(part.array(), 0, read);
            at += read;
        }
    }

    void discard() throws IOException {
        file.close();
    }
}
