package moe.vitamin.minecraft.mcp.client.record;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Random;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;
import moe.vitamin.minecraft.mcp.client.control.Refusal;
import moe.vitamin.minecraft.mcp.contract.client.RecordedFrame;
import moe.vitamin.minecraft.mcp.contract.client.Recording;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class RecorderTest {

    private static final FrameSize SIZE = new FrameSize(16, 8);

    @TempDir
    private Path folder;

    private final AtomicLong clock = new AtomicLong(1_000_000_000L);
    private final AtomicBoolean allowed = new AtomicBoolean(true);
    private final FakeLens lens = new FakeLens();
    private Recorder recorder = recorder(5_000, 10_000);

    private Recorder recorder(int startMillis, int stopMillis) {
        return new Recorder(lens, allowed::get, clock::get, size -> Film.of(size, 1, folder), startMillis, stopMillis);
    }

    @Test
    void takesThirtyPicturesASecondOfAFasterGame() throws Exception {
        Recording started = start(60_000);
        assertTrue(started.running());
        assertEquals(SIZE, new FrameSize(started.width(), started.height()));
        play(2_000, 7);
        Recording ended = stop();

        assertFalse(ended.running());
        assertEquals(Recording.ENDED_STOPPED, ended.ended());
        assertEquals(started.id(), ended.id());
        assertEquals(60, ended.frames(), 2);
        assertEquals(0, ended.skipped());
        assertEquals(2_000, ended.millis(), 20);
        List<RecordedFrame> frames = frames(ended.id());
        assertEquals(ended.frames(), frames.size());
        assertEquals(0, frames.getFirst().millis());
        for (int i = 0; i < frames.size(); i++) {
            assertEquals(i * 1_000.0 / 30, frames.get(i).millis(), 1);
        }
        assertFalse(lens.open);
    }

    @Test
    void givesEveryThirtiethOfASecondItsPictureWhateverTheGameDraws() throws Exception {
        for (double rate : new double[] {45, 60, 75, 144, 240}) {
            lens.aimed.clear();
            start(60_000);
            Random jitter = new Random(7);
            long begun = clock.get();
            for (int frame = 1; frame <= 10 * rate; frame++) {
                clock.set(begun + (long) ((frame + jitter.nextDouble() / 4) * 1e9 / rate));
                recorder.beforeFlip();
            }
            stop();
            assertEquals(300, lens.aimed.size(), 2, rate + " a second");
            for (int i = 0; i < lens.aimed.size(); i++) {
                assertEquals(i * 1_000.0 / 30, lens.aimed.get(i), 1, rate + " a second, picture " + i);
            }
        }
    }

    @Test
    void takesEveryPictureOfASlowerGame() throws Exception {
        start(60_000);
        play(1_000, 100);
        assertEquals(List.of(0, 100, 200, 300, 400, 500, 600, 700, 800, 900, 1_000), lens.aimed);
        assertEquals(0, stop().skipped());
    }

    @Test
    void endsByItselfWhenTheTimeIsOver() throws Exception {
        start(1_000);
        play(3_000, 10);
        assertFalse(recorder.running());
        assertFalse(lens.open);
        Recording ended = recorder.stop(null);
        assertEquals(Recording.ENDED_TIME_LIMIT, ended.ended());
        assertEquals(1_000, ended.millis());
        assertTrue(frames(ended.id()).getLast().millis() < 1_000);
        assertEquals(ended, recorder.stop(null));
    }

    @Test
    void takesNoPictureOutsideAnAllowedServer() throws Exception {
        start(60_000);
        play(500, 10);
        int before = lens.aimed.size();
        allowed.set(false);
        play(1_010, 10);
        assertFalse(recorder.running());
        allowed.set(true);
        play(500, 10);
        assertEquals(before, lens.aimed.size());
        Recording ended = recorder.stop(null);
        assertEquals(Recording.ENDED_LEFT_SERVER, ended.ended());
        assertEquals(before, ended.frames());
        assertEquals(510, ended.millis(), 10);
    }

    @Test
    void goesOnWhenTheListIsOnlyLookedUpAgain() throws Exception {
        start(60_000);
        play(500, 10);
        int before = lens.aimed.size();
        allowed.set(false);
        play(900, 10);
        assertEquals(before, lens.aimed.size());
        allowed.set(true);
        play(500, 10);
        assertEquals(before + 15, lens.aimed.size(), 2);
        Recording ended = stop();
        assertEquals(Recording.ENDED_STOPPED, ended.ended());
        assertEquals(1_900, ended.millis(), 20);
    }

    @Test
    void aStopWhileItIsNotAllowedSaysThatTheServerWasLeft() throws Exception {
        start(60_000);
        play(500, 10);
        allowed.set(false);
        play(100, 10);
        Recording ended = stop();
        assertEquals(Recording.ENDED_LEFT_SERVER, ended.ended());
        assertEquals(510, ended.millis(), 10);
    }

    @Test
    void theEscOfThePersonCountsMoreThanTheServerThatWasLeft() throws Exception {
        start(60_000);
        play(500, 10);
        allowed.set(false);
        play(100, 10);
        recorder.personStopped();
        play(10, 10);
        Recording ended = recorder.stop(null);
        assertEquals(Recording.ENDED_PERSON, ended.ended());
        assertEquals(510, ended.millis(), 10);
    }

    @Test
    void aStartThatWasRefusedBecauseTheGameHangsDoesNotGoOnLater() throws Exception {
        recorder = recorder(100, 100);
        CountDownLatch hangs = new CountDownLatch(1);
        CountDownLatch goesOn = new CountDownLatch(1);
        lens.onAim = () -> {
            hangs.countDown();
            goesOn.await();
            return null;
        };
        CompletableFuture<Recording> refused = CompletableFuture.supplyAsync(() -> recorder.start(60_000));
        CompletableFuture<Void> game = CompletableFuture.runAsync(() -> {
            while (hangs.getCount() > 0) {
                recorder.beforeFlip();
            }
        });
        assertEquals("timeout", refusal(refused).code());
        lens.onAim = null;
        goesOn.countDown();
        game.get(5, TimeUnit.SECONDS);
        play(100, 10);
        assertFalse(recorder.running());
        assertEquals(Recording.ENDED_FAILED, recorder.stop(null).ended());
        start(60_000);
        assertEquals(Recording.ENDED_STOPPED, stop().ended());
    }

    @Test
    void doesNotBeginOutsideAnAllowedServer() {
        recorder = recorder(200, 200);
        allowed.set(false);
        CompletableFuture<Recording> answer = CompletableFuture.supplyAsync(() -> recorder.start(60_000));
        while (!answer.isDone()) {
            recorder.beforeFlip();
        }
        assertEquals("not_rendering", refusal(answer).code());
        assertTrue(lens.aimed.isEmpty());
        assertFalse(recorder.running());
        assertEquals("not_recording", assertThrows(Refusal.class, () -> recorder.stop(null)).code());
    }

    @Test
    void countsThePicturesThatHadNoRoom() throws Exception {
        start(60_000);
        lens.full = true;
        play(1_000, 10);
        lens.full = false;
        play(1_000, 10);
        Recording ended = stop();
        assertEquals(30, ended.skipped(), 1);
        assertEquals(31, ended.frames(), 1);
    }

    @Test
    void recordsOnlyOnceAtATime() throws Exception {
        Recording first = start(60_000);
        assertEquals("busy", assertThrows(Refusal.class, () -> recorder.start(60_000)).code());
        assertEquals("busy", assertThrows(Refusal.class, () -> recorder.reel(first.id())).code());
        stop();
        Recording second = start(60_000);
        assertEquals("not_recording", assertThrows(Refusal.class, () -> recorder.reel(first.id())).code());
        stop();
        assertFalse(frames(second.id()).isEmpty());
    }

    @Test
    void stopsOnlyTheRecordingThatIsMeant() throws Exception {
        Recording first = start(60_000);
        stop();
        start(60_000);
        assertEquals("not_recording", assertThrows(Refusal.class, () -> recorder.stop(first.id())).code());
        assertTrue(recorder.running());
        stop();
    }

    @Test
    void isNotThrownAwayWhileSomeoneReadsIt() throws Exception {
        Recording recording = start(60_000);
        stop();
        recorder.reel(recording.id()).writeTo(new OutputStream() {
            @Override
            public void write(int one) {
                throw new AssertionError("written in parts");
            }

            @Override
            public void write(byte[] bytes, int from, int length) {
                assertEquals("busy", assertThrows(Refusal.class, () -> recorder.start(60_000)).code());
            }
        });
    }

    @Test
    void aReaderThatComesTooLateGetsNoHalfRecording() throws Exception {
        Recorder.Reel late;
        Recording recording = start(60_000);
        stop();
        late = recorder.reel(recording.id());
        start(60_000);
        assertThrows(IOException.class, () -> late.writeTo(new ByteArrayOutputStream()));
        stop();
    }

    @Test
    void stopsWithoutTheGameWhenItNoLongerDraws() throws Exception {
        recorder = recorder(5_000, 100);
        start(60_000);
        play(300, 10);
        Recording ended = recorder.stop(null);
        assertEquals(Recording.ENDED_STOPPED, ended.ended());
        assertTrue(ended.frames() > 0);
        assertTrue(lens.open);
        recorder.beforeFlip();
        assertFalse(lens.open);
    }

    @Test
    void aRecordingAfterAFreezeHasNothingOfTheOneBefore() throws Exception {
        recorder = recorder(5_000, 100);
        start(60_000);
        play(20_000, 10);
        lens.slow = true;
        play(100, 10);
        recorder.stop(null);
        lens.slow = false;
        lens.window = new FrameSize(32, 8);
        clock.addAndGet(TimeUnit.SECONDS.toNanos(30));

        Recording next = start(60_000);
        assertEquals(32, next.width());
        play(300, 10);
        Recording ended = stop();
        List<RecordedFrame> frames = frames(ended.id());
        assertEquals(0, frames.getFirst().millis());
        assertTrue(frames.getLast().millis() <= 300, frames.getLast().millis() + " ms");
    }

    @Test
    void aStartThatIsRefusedKeepsTheLastRecording() throws Exception {
        recorder = recorder(200, 10_000);
        Recording last = start(60_000);
        play(300, 10);
        stop();
        lens.window = null;
        assertEquals("not_rendering", refusal(starting()).code());
        assertEquals(last.id(), recorder.stop(null).id());
        assertFalse(frames(last.id()).isEmpty());
        lens.window = SIZE;
        lens.brokenFrom = 0;
        assertThrows(ExecutionException.class, starting()::get);
    }

    @Test
    void thePersonEndsItWithoutAnyRequest() throws Exception {
        start(60_000);
        play(300, 10);
        recorder.personStopped();
        play(10, 10);
        assertFalse(recorder.running());
        Recording ended = recorder.stop(null);
        assertEquals(Recording.ENDED_PERSON, ended.ended());
        assertEquals(310, ended.millis());
    }

    @Test
    void saysWhenTheGameHangsInTheMiddleOfAPicture() throws Exception {
        recorder = recorder(5_000, 100);
        start(60_000);
        CountDownLatch hangs = new CountDownLatch(1);
        CountDownLatch goesOn = new CountDownLatch(1);
        lens.onAim = () -> {
            hangs.countDown();
            goesOn.await();
            return null;
        };
        CompletableFuture<Void> game = CompletableFuture.runAsync(() -> play(40, 40));
        assertTrue(hangs.await(5, TimeUnit.SECONDS));
        assertEquals("timeout", assertThrows(Refusal.class, () -> recorder.stop(null)).code());
        lens.onAim = null;
        goesOn.countDown();
        game.get(5, TimeUnit.SECONDS);
        assertEquals(Recording.ENDED_STOPPED, stop().ended());
    }

    @Test
    void aFailureOfTheGraphicsCardEndsOnlyTheRecording() throws Exception {
        start(60_000);
        play(300, 10);
        lens.broken = true;
        play(300, 10);
        Recording ended = recorder.stop(null);
        assertEquals(Recording.ENDED_FAILED, ended.ended());
        assertFalse(lens.open);
        lens.broken = false;
        start(60_000);
        assertEquals(Recording.ENDED_STOPPED, stop().ended());
    }

    @Test
    void isForgottenTenMinutesLater() throws Exception {
        start(60_000);
        stop();
        clock.addAndGet(TimeUnit.MINUTES.toNanos(10) - 1);
        recorder.beforeFlip();
        recorder.stop(null);
        clock.addAndGet(TimeUnit.SECONDS.toNanos(1));
        recorder.beforeFlip();
        assertEquals("not_recording", assertThrows(Refusal.class, () -> recorder.stop(null)).code());
    }

    private Recording start(int maxMillis) throws Exception {
        return flipping(() -> recorder.start(maxMillis)).get();
    }

    private CompletableFuture<Recording> starting() {
        return flipping(() -> recorder.start(60_000));
    }

    private CompletableFuture<Recording> flipping(Supplier<Recording> request) {
        CompletableFuture<Recording> answer = CompletableFuture.supplyAsync(request);
        while (!answer.isDone()) {
            recorder.beforeFlip();
            Thread.onSpinWait();
        }
        return answer;
    }

    private Recording stop() throws Exception {
        return flipping(() -> recorder.stop(null)).get();
    }

    private void play(int millis, int frameMillis) {
        for (int passed = 0; passed < millis; passed += frameMillis) {
            clock.addAndGet(TimeUnit.MILLISECONDS.toNanos(frameMillis));
            recorder.beforeFlip();
        }
    }

    private static Refusal refusal(CompletableFuture<?> answer) {
        return (Refusal) assertThrows(ExecutionException.class, answer::get).getCause();
    }

    private List<RecordedFrame> frames(String id) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        recorder.reel(id).writeTo(bytes);
        DataInputStream in = new DataInputStream(new ByteArrayInputStream(bytes.toByteArray()));
        List<RecordedFrame> frames = new ArrayList<>();
        for (RecordedFrame frame = RecordedFrame.read(in); frame != null; frame = RecordedFrame.read(in)) {
            frames.add(frame);
        }
        return frames;
    }

    private static final class FakeLens implements Lens {
        private final List<Integer> aimed = new ArrayList<>();
        private final Deque<Integer> pending = new ArrayDeque<>();
        private boolean open;
        private boolean full;
        private boolean broken;
        private boolean slow;
        private int brokenFrom = Integer.MAX_VALUE;
        private FrameSize window = SIZE;
        private FrameSize opened;
        private volatile Callable<Void> onAim;

        @Override
        public FrameSize open() {
            open = true;
            if (opened == null) {
                opened = window;
            }
            return opened;
        }

        @Override
        public boolean aim(int millis) {
            Callable<Void> first = onAim;
            if (first != null) {
                try {
                    first.call();
                } catch (Exception failure) {
                    throw new IllegalStateException(failure);
                }
            }
            if (broken || millis >= brokenFrom) {
                throw new IllegalStateException("The graphics card is gone");
            }
            if (full) {
                return false;
            }
            aimed.add(millis);
            pending.add(millis);
            return true;
        }

        @Override
        public void collect(Film film, boolean all) {
            if (slow) {
                return;
            }
            for (Integer millis = pending.poll(); millis != null; millis = pending.poll()) {
                ByteBuffer blank = film.nextBlank();
                film.expose(blank.position(blank.limit()).flip(), millis);
            }
        }

        @Override
        public void close() {
            open = false;
            opened = null;
            pending.clear();
        }
    }
}
