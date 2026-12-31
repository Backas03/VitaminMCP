package moe.vitamin.minecraft.mcp.client.record;

import java.io.IOException;
import java.io.OutputStream;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.BooleanSupplier;
import java.util.function.LongSupplier;
import moe.vitamin.minecraft.mcp.client.control.Refusal;
import moe.vitamin.minecraft.mcp.contract.client.ClientError;
import moe.vitamin.minecraft.mcp.contract.client.Recording;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class Recorder {

    interface Studio {
        Film film(FrameSize size) throws IOException;
    }

    public interface Reel {

        long bytes();

        void writeTo(OutputStream out) throws IOException;
    }

    private static final Logger LOGGER = LoggerFactory.getLogger("vitaminmcp-client");
    private static final long INTERVAL = TimeUnit.SECONDS.toNanos(1) / Recording.FRAMES_PER_SECOND;
    private static final long KEPT = TimeUnit.MINUTES.toNanos(Recording.KEPT_MINUTES);
    private static final long LOOKED_UP_AGAIN = TimeUnit.SECONDS.toNanos(1);
    private static final int HUNG_MILLIS = 1_000;
    private static final int START_MILLIS = 5_000;
    private static final int STOP_MILLIS = 10_000;

    private final Lens lens;
    private final BooleanSupplier allowed;
    private final LongSupplier nanos;
    private final Studio studio;
    private final int startMillis;
    private final int stopMillis;

    private volatile Take take;
    private boolean lensOpen;

    public Recorder(Lens lens, BooleanSupplier allowed, LongSupplier nanos) {
        this(lens, allowed, nanos, Film::of, START_MILLIS, STOP_MILLIS);
    }

    Recorder(Lens lens, BooleanSupplier allowed, LongSupplier nanos, Studio studio, int startMillis,
            int stopMillis) {
        this.lens = lens;
        this.allowed = allowed;
        this.nanos = nanos;
        this.studio = studio;
        this.startMillis = startMillis;
        this.stopMillis = stopMillis;
    }

    public boolean running() {
        Take now = take;
        return now != null && now.running();
    }

    public Recording start(int maxMillis) {
        Take started = new Take(maxMillis);
        synchronized (this) {
            if (take != null && take.busy()) {
                throw new Refusal(ClientError.BUSY, "This game is being recorded already, or its last recording is "
                        + "being read. Stop that recording first.");
            }
            started.before = take;
            take = started;
        }
        try {
            return started.begun.get(startMillis, TimeUnit.MILLISECONDS);
        } catch (TimeoutException late) {
            giveUp(started);
            throw new Refusal(ClientError.NOT_RENDERING, "The game drew nothing to record in " + startMillis
                    + " ms. If its window is minimized, restore it and try again.");
        } catch (ExecutionException failure) {
            giveUp(started);
            throw failure.getCause() instanceof Refusal refusal
                    ? refusal : new IllegalStateException(failure.getCause());
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            giveUp(started);
            throw new Refusal(ClientError.TIMEOUT, "The game is shutting down.");
        }
    }

    private void giveUp(Take started) {
        started.endWithoutTheGame(Recording.ENDED_FAILED);
        synchronized (this) {
            if (take == started && started.before != null) {
                take = started.before;
                started.before = null;
            }
        }
    }

    public void personStopped() {
        Take now = take;
        if (now != null) {
            now.stopAsked = Recording.ENDED_PERSON;
        }
    }

    public Recording stop(String id) {
        Take now = id == null ? taken() : taken(id);
        if (now.stopAsked == null) {
            now.stopAsked = Recording.ENDED_STOPPED;
        }
        try {
            now.over.get(stopMillis, TimeUnit.MILLISECONDS);
        } catch (TimeoutException frozen) {
            now.endWithoutTheGame(Recording.ENDED_STOPPED);
        } catch (ExecutionException impossible) {
            throw new IllegalStateException(impossible.getCause());
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new Refusal(ClientError.TIMEOUT, "The game is shutting down.");
        }
        return now.finished();
    }

    public Reel reel(String id) {
        Take now = taken(id);
        if (now.running()) {
            throw new Refusal(ClientError.BUSY, "This recording is still running. Stop it first.");
        }
        now.finished();
        return new Reel() {
            @Override
            public long bytes() {
                return now.film.bytes();
            }

            @Override
            public void writeTo(OutputStream out) throws IOException {
                synchronized (Recorder.this) {
                    if (take != now) {
                        throw new IOException("Another recording has started");
                    }
                    now.readers++;
                }
                try {
                    now.film.copyTo(out);
                } finally {
                    synchronized (Recorder.this) {
                        now.readers--;
                    }
                }
            }
        };
    }

    private Take taken(String id) {
        Take now = taken();
        if (!now.id.equals(id)) {
            throw new Refusal(ClientError.NOT_RECORDING, "This recording is gone: the game keeps only its last one.");
        }
        return now;
    }

    private Take taken() {
        Take now = take;
        if (now == null || !now.begun.isDone() || now.begun.isCompletedExceptionally()) {
            throw new Refusal(ClientError.NOT_RECORDING, "This game has no recording. Start one first.");
        }
        return now;
    }

    public void beforeFlip() {
        Take now = take;
        if (now != null) {
            try {
                now.frame();
            } catch (IOException | RuntimeException | LinkageError | OutOfMemoryError failure) {
                now.fail(failure);
            }
        }
        if (lensOpen && (now == null || now.ended != null)) {
            lensOpen = false;
            lens.close();
        }
        if (now != null && now.outlived()) {
            synchronized (this) {
                if (take == now && now.readers == 0) {
                    take = null;
                    discard(now);
                }
            }
        }
    }

    private static void discard(Take old) {
        if (old != null && old.film != null) {
            try {
                old.film.discard();
            } catch (IOException failure) {
                LOGGER.warn("VitaminMCP could not remove an old recording", failure);
            }
        }
    }

    private final class Take {
        private final String id = UUID.randomUUID().toString();
        private final int maxMillis;
        private final CompletableFuture<Recording> begun = new CompletableFuture<>();
        private final CompletableFuture<Void> over = new CompletableFuture<>();

        private volatile Film film;
        private volatile String ended;
        private final ReentrantLock turn = new ReentrantLock();

        private volatile String stopAsked;
        private volatile int skipped;
        private volatile long first;
        private volatile long last;
        private long due;
        private Long barredFrom;
        private long spent;
        private int seen;
        private int readers;
        private Take before;

        private Take(int maxMillis) {
            this.maxMillis = maxMillis;
        }

        private boolean running() {
            return ended == null;
        }

        private boolean busy() {
            return running() || readers > 0 || film != null && !over.isDone();
        }

        private boolean outlived() {
            return film != null && over.isDone() && nanos.getAsLong() - last > KEPT;
        }

        private void frame() throws IOException {
            turn.lock();
            try {
                if (ended == null) {
                    takeTurn();
                }
            } finally {
                turn.unlock();
            }
        }

        private void takeTurn() throws IOException {
            long now = nanos.getAsLong();
            if (film == null) {
                begin(now);
                return;
            }
            String reason = reasonToEnd(now);
            if (reason == null && barredFrom == null && now - due >= 0) {
                shoot(now);
            }
            lens.collect(film, reason != null);
            spent += nanos.getAsLong() - now;
            if (reason != null) {
                end(reason);
            }
        }

        private void begin(long now) throws IOException {
            if (!allowed.getAsBoolean()) {
                return;
            }
            if (lensOpen) {
                lens.close();
            }
            lensOpen = true;
            FrameSize size = lens.open();
            if (size == null) {
                return;
            }
            first = now;
            due = now;
            film = studio.film(size);
            synchronized (Recorder.this) {
                discard(before);
                before = null;
            }
            shoot(now);
            begun.complete(recording());
        }

        private String reasonToEnd(long now) {
            if (allowed.getAsBoolean()) {
                barredFrom = null;
            } else if (barredFrom == null) {
                barredFrom = now;
            }
            if (Recording.ENDED_PERSON.equals(stopAsked)) {
                return stopAsked;
            }
            if (barredFrom != null && (stopAsked != null || now - barredFrom >= LOOKED_UP_AGAIN)) {
                return Recording.ENDED_LEFT_SERVER;
            }
            if (stopAsked != null) {
                return stopAsked;
            }
            if (film.failure() != null) {
                LOGGER.error("VitaminMCP could not keep a picture of the recording", film.failure());
                return Recording.ENDED_FAILED;
            }
            if (film.bytes() > Recording.MAX_BYTES) {
                return Recording.ENDED_SIZE_LIMIT;
            }
            return now - first >= TimeUnit.MILLISECONDS.toNanos(maxMillis) ? Recording.ENDED_TIME_LIMIT : null;
        }

        private void shoot(long now) {
            long at = now - due > INTERVAL ? now : due;
            due = at + INTERVAL;
            if (lens.aim((int) TimeUnit.NANOSECONDS.toMillis(at - first))) {
                seen++;
            } else {
                skipped = skipped + 1;
            }
        }

        private void fail(Throwable failure) {
            if (!(failure instanceof Refusal)) {
                LOGGER.error("VitaminMCP could not go on recording the game; everything else works", failure);
            }
            begun.completeExceptionally(failure);
            end(Recording.ENDED_FAILED);
        }

        private void end(String reason) {
            turn.lock();
            try {
                if (ended == null) {
                    finish(reason);
                }
            } finally {
                turn.unlock();
            }
        }

        private void endWithoutTheGame(String reason) {
            if (stopAsked == null) {
                stopAsked = reason;
            }
            boolean mine;
            try {
                mine = turn.tryLock(HUNG_MILLIS, TimeUnit.MILLISECONDS);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                mine = false;
            }
            if (!mine) {
                throw new Refusal(ClientError.TIMEOUT, "The game hangs in the middle of a picture, so the recording "
                        + "could not be ended. Try again when it responds.");
            }
            try {
                end(reason);
            } finally {
                turn.unlock();
            }
        }

        private void finish(String reason) {
            long until = barredFrom == null ? nanos.getAsLong() : barredFrom;
            last = film == null ? 0 : Math.min(until, first + TimeUnit.MILLISECONDS.toNanos(maxMillis));
            ended = reason;
            if (film == null) {
                over.complete(null);
                return;
            }
            film.develop().thenRun(() -> {
                LOGGER.info("VitaminMCP recorded {} frames of {}x{} in {} ms and skipped {}: {}. It took {} ms of the "
                        + "game's time a frame.", film.frames(), film.size().width(), film.size().height(),
                        recording().millis(), skipped, reason,
                        String.format("%.2f", spent / 1e6 / Math.max(1, seen)));
                over.complete(null);
            });
        }

        private Recording finished() {
            over.join();
            return recording();
        }

        private Recording recording() {
            String reason = ended;
            long until = reason == null ? nanos.getAsLong() : last;
            return new Recording(id, reason == null, reason, film.size().width(), film.size().height(),
                    film.frames(), skipped, TimeUnit.NANOSECONDS.toMillis(until - first), film.bytes());
        }
    }
}
