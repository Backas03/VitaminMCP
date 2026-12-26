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
import java.util.function.Function;
import java.util.function.LongFunction;
import java.util.function.LongSupplier;
import moe.vitamin.minecraft.mcp.client.access.Place;
import moe.vitamin.minecraft.mcp.client.control.GameState;
import moe.vitamin.minecraft.mcp.client.control.Refusal;
import moe.vitamin.minecraft.mcp.contract.client.ClientError;
import moe.vitamin.minecraft.mcp.contract.client.ClientPhase;
import moe.vitamin.minecraft.mcp.contract.client.Screenshot;
import moe.vitamin.minecraft.mcp.contract.client.SlotArea;
import moe.vitamin.minecraft.mcp.contract.client.WaitReply;

public final class CaptureQueue {

    public interface Camera {

        void ping(long id);

        void grab(Capture capture, CompletableFuture<Screenshot> result);

        List<SlotArea> slots();

        Refusal refusal(Place place);
    }

    private static final int SETTLED_FRAMES = 3;
    private static final int READ_MILLIS = 10_000;
    private static final int SYNC_MILLIS = 2_000;
    private static final int MARK_BITS = 32;

    private final Queue<Request<?>> arrived = new ConcurrentLinkedQueue<>();
    private final List<Request<?>> started = new ArrayList<>();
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

    public Screenshot take(int timeoutMillis, boolean slots) {
        return answer(picture(timeoutMillis, slots));
    }

    public WaitReply settled(int timeoutMillis) {
        return answer(settling(timeoutMillis));
    }

    public WaitReply await(int timeoutMillis, Function<Sighting, Check> condition) {
        return answer(waitingFor(timeoutMillis, condition));
    }

    public <T> T read(Function<Sighting, T> reader) {
        return answer(reading(reader));
    }

    public CompletableFuture<Boolean> synced() {
        return reading(Sighting::synced).result;
    }

    Request<Screenshot> picture(int timeoutMillis, boolean slots) {
        return add(new Picture(timeoutMillis, slots));
    }

    Request<WaitReply> settling(int timeoutMillis) {
        return add(new SettledWait(timeoutMillis));
    }

    Request<WaitReply> waitingFor(int timeoutMillis, Function<Sighting, Check> condition) {
        return add(new ConditionWait(timeoutMillis, condition));
    }

    <T> Request<T> reading(Function<Sighting, T> reader) {
        return add(new Reading<>(reader));
    }

    private <T> Request<T> add(Request<T> request) {
        arrived.add(request);
        return request;
    }

    <T> T answer(Request<T> request) {
        try {
            return request.await();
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

    public boolean ownsPing(long id) {
        return (int) (id >> MARK_BITS) == mark;
    }

    public void answered(long id) {
        for (Request<?> request : started) {
            if (request.ping == id) {
                request.countsFrom = frame + 1;
            }
        }
    }

    public boolean waiting() {
        return !started.isEmpty();
    }

    public boolean wantsSlots() {
        return started.stream().anyMatch(Request::wantsSlots);
    }

    public long frameStarted(Object session) {
        frame++;
        for (Request<?> request = arrived.poll(); request != null; request = arrived.poll()) {
            started.add(request);
        }
        for (Request<?> request : started) {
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
        for (Iterator<Request<?>> requests = started.iterator(); requests.hasNext(); ) {
            if (finished(requests.next(), state, place)) {
                requests.remove();
            }
        }
    }

    private boolean finished(Request<?> request, GameState state, Place place) {
        if (request.result.isDone()) {
            return true;
        }
        request.framesSeen = request.framesSeen + 1;
        if (!place.allowed()) {
            return request.refuse(camera.refusal(place));
        }
        boolean synced = place.phase() == ClientPhase.PLAY && request.countsFrom > 0;
        try {
            return request.finish(new Sighting(state, place, synced, request.waitedMillis()));
        } catch (RuntimeException | LinkageError failure) {
            request.result.completeExceptionally(failure);
            return true;
        }
    }

    abstract class Request<T> {
        final CompletableFuture<T> result = new CompletableFuture<>();
        final int timeoutMillis;
        volatile LongFunction<T> latest;
        private final long arrivedAt = nanos.getAsLong();
        private volatile long framesSeen;
        private Object session;
        private long ping;
        private long countsFrom;

        private Request(int timeoutMillis) {
            this.timeoutMillis = timeoutMillis;
        }

        abstract boolean finish(Sighting now);

        boolean wantsSlots() {
            return false;
        }

        String unseen() {
            return "The game did not respond for " + timeoutMillis + " ms. Try again when it does.";
        }

        long framesSeen() {
            return framesSeen;
        }

        boolean refuse(Refusal refusal) {
            result.completeExceptionally(refusal);
            return true;
        }

        private long waitedMillis() {
            return TimeUnit.NANOSECONDS.toMillis(nanos.getAsLong() - arrivedAt);
        }

        private T await() throws ExecutionException, InterruptedException {
            try {
                return result.get(timeoutMillis, TimeUnit.MILLISECONDS);
            } catch (TimeoutException late) {
                if (framesSeen == 0) {
                    throw new Refusal(ClientError.TIMEOUT, unseen());
                }
            }
            try {
                return result.get(readMillis, TimeUnit.MILLISECONDS);
            } catch (TimeoutException stalled) {
                LongFunction<T> last = latest;
                if (last != null) {
                    return last.apply(waitedMillis());
                }
                throw new Refusal(ClientError.TIMEOUT, "The game drew " + framesSeen + " frames in " + timeoutMillis
                        + " ms and then stopped before one could be read. Try again when it responds.");
            }
        }
    }

    private abstract class Settling<T> extends Request<T> {
        private ClientPhase phase;
        private int settled;

        private Settling(int timeoutMillis) {
            super(timeoutMillis);
        }

        abstract void settled(Sighting now, boolean settled, List<String> waitingFor);

        void unsettled(Sighting now, List<String> waitingFor) {
        }

        @Override
        String unseen() {
            return "The game drew no frame in " + timeoutMillis + " ms.";
        }

        @Override
        boolean finish(Sighting now) {
            if (now.state().minimized()) {
                return refuse(new Refusal(ClientError.NOT_RENDERING,
                        "The game window is minimized, so it draws nothing. Restore the window and try again."));
            }
            boolean play = now.play();
            List<String> waitingFor = new ArrayList<>();
            if (play && !now.synced()) {
                waitingFor.add(Screenshot.WAITING_SERVER);
            }
            if (now.state().reloading()) {
                waitingFor.add(Screenshot.WAITING_RESOURCE_RELOAD);
            }
            if ((play || now.state().inWorld()) && !now.state().terrainReady()) {
                waitingFor.add(Screenshot.WAITING_TERRAIN);
            }
            if (now.place().phase() != phase || !waitingFor.isEmpty()) {
                settled = 0;
            }
            phase = now.place().phase();
            if (waitingFor.isEmpty() && (!play || frame >= super.countsFrom)) {
                settled++;
            }
            if (settled >= SETTLED_FRAMES) {
                settled(now, true, List.of());
                return true;
            }
            waitingFor.add(Screenshot.WAITING_FRAMES);
            if (now.waitedMillis() < timeoutMillis) {
                unsettled(now, List.copyOf(waitingFor));
                return false;
            }
            settled(now, false, List.copyOf(waitingFor));
            return true;
        }
    }

    private final class Picture extends Settling<Screenshot> {
        private final boolean slots;

        private Picture(int timeoutMillis, boolean slots) {
            super(timeoutMillis);
            this.slots = slots;
        }

        @Override
        boolean wantsSlots() {
            return slots;
        }

        @Override
        void settled(Sighting now, boolean settled, List<String> waitingFor) {
            camera.grab(new Capture(now.state(), now.place().phase(), now.place().visitNumber(), now.synced(),
                    now.syncSkipped(), settled, waitingFor, framesSeen(), now.waitedMillis(),
                    slots ? camera.slots() : null), result);
        }
    }

    private final class SettledWait extends Settling<WaitReply> {

        private SettledWait(int timeoutMillis) {
            super(timeoutMillis);
        }

        @Override
        void settled(Sighting now, boolean settled, List<String> waitingFor) {
            result.complete(reply(now, settled, waitingFor, now.waitedMillis()));
        }

        @Override
        void unsettled(Sighting now, List<String> waitingFor) {
            latest = waitedMillis -> reply(now, false, waitingFor, waitedMillis);
        }
    }

    private final class ConditionWait extends Request<WaitReply> {
        private final Function<Sighting, Check> condition;

        private ConditionWait(int timeoutMillis, Function<Sighting, Check> condition) {
            super(timeoutMillis);
            this.condition = condition;
        }

        @Override
        boolean finish(Sighting now) {
            Check check = now.play() && !now.synced()
                    ? new Check(List.of(Screenshot.WAITING_SERVER), false)
                    : condition.apply(now);
            boolean matched = check.waitingFor().isEmpty();
            if (matched || check.hopeless() || now.waitedMillis() >= timeoutMillis) {
                result.complete(reply(now, matched, check.waitingFor(), now.waitedMillis()));
                return true;
            }
            latest = waitedMillis -> reply(now, false, check.waitingFor(), waitedMillis);
            return false;
        }
    }

    private final class Reading<T> extends Request<T> {
        private final Function<Sighting, T> reader;

        private Reading(Function<Sighting, T> reader) {
            super(readMillis);
            this.reader = reader;
        }

        @Override
        boolean finish(Sighting now) {
            if (now.play() && !now.synced() && now.waitedMillis() < SYNC_MILLIS) {
                return false;
            }
            result.complete(reader.apply(now));
            return true;
        }
    }

    private static WaitReply reply(Sighting now, boolean matched, List<String> waitingFor, long waitedMillis) {
        return new WaitReply(matched, waitedMillis, waitingFor, now.place().phase().wire(),
                now.place().visitNumber(), PlainText.line(now.state().screen()));
    }
}
