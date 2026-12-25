package moe.vitamin.minecraft.mcp.client.capture;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import moe.vitamin.minecraft.mcp.client.control.GameState;
import moe.vitamin.minecraft.mcp.client.control.Refusal;

public final class CaptureQueue {

    public interface Grabber {
        void grab(Path file, long frame, CompletableFuture<Capture> result);
    }

    private static final int SETTLED_FRAMES = 3;

    private final Queue<Request> arrived = new ConcurrentLinkedQueue<>();
    private final List<Request> started = new ArrayList<>();
    private final Grabber grabber;

    private long frame;

    public CaptureQueue(Grabber grabber) {
        this.grabber = grabber;
    }

    public CompletableFuture<Capture> request(Path file) {
        Request request = new Request(file);
        arrived.add(request);
        return request.result;
    }

    public long frameStarted() {
        for (Request request = arrived.poll(); request != null; request = arrived.poll()) {
            started.add(request);
        }
        return ++frame;
    }

    public void frameFinished(GameState state, boolean terrainReady) {
        for (Iterator<Request> requests = started.iterator(); requests.hasNext(); ) {
            if (finished(requests.next(), state, terrainReady)) {
                requests.remove();
            }
        }
    }

    private boolean finished(Request request, GameState state, boolean terrainReady) {
        if (request.result.isDone()) {
            return true;
        }
        if (state.minimized()) {
            return request.refuse("not_rendering", "the window is minimized");
        }
        if (!state.reloading() && !state.inWorld()) {
            return request.refuse("no_world", "the client is not in a world");
        }
        request.settled = state.reloading() || !terrainReady ? 0 : request.settled + 1;
        if (request.settled < SETTLED_FRAMES) {
            return false;
        }
        try {
            grabber.grab(request.file, frame, request.result);
        } catch (RuntimeException failure) {
            request.result.completeExceptionally(failure);
        }
        return true;
    }

    private static final class Request {
        private final Path file;
        private final CompletableFuture<Capture> result = new CompletableFuture<>();
        private int settled;

        private Request(Path file) {
            this.file = file;
        }

        private boolean refuse(String code, String message) {
            result.completeExceptionally(Refusal.conflict(code, message));
            return true;
        }
    }
}
