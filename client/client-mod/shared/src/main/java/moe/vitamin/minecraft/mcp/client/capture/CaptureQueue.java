package moe.vitamin.minecraft.mcp.client.capture;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.LongSupplier;
import moe.vitamin.minecraft.mcp.client.access.Place;
import moe.vitamin.minecraft.mcp.client.control.GameState;
import moe.vitamin.minecraft.mcp.client.control.Refusal;
import moe.vitamin.minecraft.mcp.contract.client.ClientError;
import moe.vitamin.minecraft.mcp.contract.client.ClientPhase;
import moe.vitamin.minecraft.mcp.contract.client.Screenshot;

public final class CaptureQueue {

    public interface Camera {

        void ping(long id);

        void grab(Capture capture, CompletableFuture<Screenshot> result);

        Refusal refusal(Place place);
    }

    private static final int SETTLED_FRAMES = 3;
    private static final int READ_MILLIS = 10_000;
    private static final int MARK_BITS = 32;

    private final Queue<Request> arrived = new ConcurrentLinkedQueue<>();
    private final List<Request> started = new ArrayList<>();
    private final int mark = ThreadLocalRandom.current().nextInt() | Integer.MIN_VALUE;
    private final Camera camera;
    private final LongSupplier nanos;
    private final int readMillis;

    private long frame;
    private int sent;

    public CaptureQueue(Camera camera, LongSupplier nanos) {
        this(camera, nanos, READ_MILLIS);
    }

    CaptureQueue(Camera camera, LongSupplier nanos, int readMillis) {
        this.camera = camera;
        this.nanos = nanos;
        this.readMillis = readMillis;
    }

    public Screenshot take(int timeoutMillis) {
        return take(add(timeoutMillis));
    }

    Screenshot take(Request request) {
        try {
            return request.await(readMillis);
        } catch (ExecutionException failure) {
            if (failure.getCause() instanceof Refusal refusal) {
                throw refusal;
            }
            throw new IllegalStateException(failure.getCause());
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new Refusal(ClientError.TIMEOUT, "The game is shutting down.");
        } finally {
            request.result.cancel(false);
        }
    }

    CompletableFuture<Screenshot> request(int timeoutMillis) {
        return add(timeoutMillis).result;
    }

    Request add(int timeoutMillis) {
        Request request = new Request(nanos.getAsLong(), timeoutMillis);
        arrived.add(request);
        return request;
    }

    public boolean ownsPing(long id) {
        return (int) (id >> MARK_BITS) == mark;
    }

    public void answered(long id) {
        for (Request request : started) {
            if (request.ping == id) {
                request.countsFrom = frame + 1;
            }
        }
    }

    public boolean waiting() {
        return !started.isEmpty();
    }

    public long frameStarted(Object session) {
        frame++;
        for (Request request = arrived.poll(); request != null; request = arrived.poll()) {
            started.add(request);
        }
        for (Request request : started) {
            if (request.session != session) {
                request.session = session;
                request.ping = 0;
                request.countsFrom = 0;
                if (session != null) {
                    request.ping = (long) mark << MARK_BITS | Integer.toUnsignedLong(++sent);
                    camera.ping(request.ping);
                }
            }
        }
        return frame;
    }

    public void frameFinished(GameState state, Place place) {
        for (Iterator<Request> requests = started.iterator(); requests.hasNext(); ) {
            if (finished(requests.next(), state, place)) {
                requests.remove();
            }
        }
    }

    private boolean finished(Request request, GameState state, Place place) {
        if (request.result.isDone()) {
            return true;
        }
        request.framesDrawn = request.framesDrawn + 1;
        if (!place.allowed()) {
            return request.refuse(camera.refusal(place));
        }
        if (state.minimized()) {
            return request.refuse(new Refusal(ClientError.NOT_RENDERING,
                    "The game window is minimized, so it draws nothing. Restore the window and try again."));
        }
        boolean play = place.phase() == ClientPhase.PLAY;
        boolean answered = play && request.countsFrom > 0;
        List<String> waitingFor = new ArrayList<>();
        if (play && !answered) {
            waitingFor.add(Screenshot.WAITING_SERVER);
        }
        if (state.reloading()) {
            waitingFor.add(Screenshot.WAITING_RESOURCE_RELOAD);
        }
        if ((play || state.inWorld()) && !state.terrainReady()) {
            waitingFor.add(Screenshot.WAITING_TERRAIN);
        }
        if (place.phase() != request.phase || !waitingFor.isEmpty()) {
            request.settled = 0;
        }
        request.phase = place.phase();
        if (waitingFor.isEmpty() && (!play || frame >= request.countsFrom)) {
            request.settled++;
        }
        long waitedMillis = TimeUnit.NANOSECONDS.toMillis(nanos.getAsLong() - request.arrivedAt);
        boolean settled = request.settled >= SETTLED_FRAMES;
        if (!settled && waitedMillis < request.timeoutMillis) {
            return false;
        }
        if (!settled) {
            waitingFor.add(Screenshot.WAITING_FRAMES);
        }
        String syncSkipped = answered ? null : play ? Screenshot.SKIPPED_NO_REPLY : Screenshot.SKIPPED_NOT_IN_PLAY;
        try {
            camera.grab(new Capture(state, place.phase(), place.visitNumber(), answered, syncSkipped, settled,
                    List.copyOf(waitingFor), request.framesDrawn, waitedMillis), request.result);
        } catch (RuntimeException failure) {
            request.result.completeExceptionally(failure);
        }
        return true;
    }

    static final class Request {
        private final CompletableFuture<Screenshot> result = new CompletableFuture<>();
        private final long arrivedAt;
        private final int timeoutMillis;
        private volatile long framesDrawn;
        private Object session;
        private long ping;
        private long countsFrom;
        private ClientPhase phase;
        private int settled;

        private Request(long arrivedAt, int timeoutMillis) {
            this.arrivedAt = arrivedAt;
            this.timeoutMillis = timeoutMillis;
        }

        private boolean refuse(Refusal refusal) {
            result.completeExceptionally(refusal);
            return true;
        }

        private Screenshot await(int readMillis) throws ExecutionException, InterruptedException {
            try {
                return result.get(timeoutMillis, TimeUnit.MILLISECONDS);
            } catch (TimeoutException late) {
                if (framesDrawn == 0) {
                    throw new Refusal(ClientError.TIMEOUT, "The game drew no frame in " + timeoutMillis + " ms.");
                }
            }
            try {
                return result.get(readMillis, TimeUnit.MILLISECONDS);
            } catch (TimeoutException stalled) {
                throw new Refusal(ClientError.TIMEOUT, "The game drew " + framesDrawn + " frames in " + timeoutMillis
                        + " ms and then stopped before one could be read. Try again when it responds.");
            }
        }
    }
}
