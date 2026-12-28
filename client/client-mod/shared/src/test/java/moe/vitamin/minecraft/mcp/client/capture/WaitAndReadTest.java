package moe.vitamin.minecraft.mcp.client.capture;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import moe.vitamin.minecraft.mcp.client.access.Place;
import moe.vitamin.minecraft.mcp.client.access.Visit;
import moe.vitamin.minecraft.mcp.client.access.Visits;
import moe.vitamin.minecraft.mcp.client.control.GameState;
import moe.vitamin.minecraft.mcp.client.control.Refusal;
import moe.vitamin.minecraft.mcp.contract.client.ClientError;
import moe.vitamin.minecraft.mcp.contract.client.ClientPhase;
import moe.vitamin.minecraft.mcp.contract.client.Screenshot;
import moe.vitamin.minecraft.mcp.contract.client.SlotArea;
import moe.vitamin.minecraft.mcp.contract.client.WaitReply;
import org.junit.jupiter.api.Test;

class WaitAndReadTest implements CaptureQueue.Camera {

    private static final Object SESSION = new Object();
    private static final Check NOT_YET = new Check(List.of("screen"), false);
    private static final Check MET = new Check(List.of(), false);
    private static final Place PLAY = place(ClientPhase.PLAY, 3, Visit.Access.ALLOWED);
    private static final Place DISCONNECTED = place(ClientPhase.DISCONNECTED, 3, Visit.Access.ALLOWED);
    private static final Place ELSEWHERE = place(ClientPhase.PLAY, 4, Visit.Access.NOT_LISTED);

    private final List<Long> pings = new ArrayList<>();
    private final AtomicReference<Check> check = new AtomicReference<>(NOT_YET);
    private final CaptureQueue queue = new CaptureQueue(this, () -> TimeUnit.MILLISECONDS.toNanos(this.now));

    private long now;
    private boolean minimized;
    private boolean terrainReady = true;

    @Test
    void settlesAfterTheSameFramesAsAPicture() throws Exception {
        CompletableFuture<WaitReply> settled = queue.settling(10_000).result;
        CompletableFuture<Screenshot> picture = queue.picture(10_000, false, null).result;
        frames(5, SESSION, PLAY);
        answerPings();
        terrainReady = false;
        frames(3, SESSION, PLAY);
        terrainReady = true;
        now = 60;
        for (int i = 0; i < 3; i++) {
            assertFalse(settled.isDone());
            assertFalse(picture.isDone());
            frames(1, SESSION, PLAY);
        }
        assertEquals(new WaitReply(true, 60, List.of(), "play", 3, "Shop"), settled.get());
        assertTrue(picture.isDone());
    }

    @Test
    void saysWhatItWaitedForWhenItNeverSettles() throws Exception {
        CompletableFuture<WaitReply> settled = queue.settling(500).result;
        terrainReady = false;
        frames(3, SESSION, PLAY);
        now = 500;
        frames(1, SESSION, PLAY);
        assertEquals(new WaitReply(false, 500, List.of("server", "terrain", "frames"), "play", 3, "Shop"),
                settled.get());
    }

    @Test
    void onlySettlingNeedsAWindowThatDraws() throws Exception {
        minimized = true;
        check.set(MET);
        CompletableFuture<WaitReply> settled = queue.settling(10_000).result;
        CompletableFuture<WaitReply> condition = condition(10_000);
        CompletableFuture<String> read = queue.reading(seen -> "read").result;
        frames(1, null, DISCONNECTED);
        assertEquals(ClientError.NOT_RENDERING.wire(), refusal(settled).code());
        assertTrue(condition.get().matched());
        assertEquals("read", read.get());
    }

    @Test
    void looksAtTheConditionOnlyAfterCatchingUpWithTheServer() throws Exception {
        check.set(MET);
        CompletableFuture<WaitReply> stale = condition(10_000);
        frames(20, SESSION, PLAY);
        assertFalse(stale.isDone());
        check.set(NOT_YET);
        answerPings();
        frames(5, SESSION, PLAY);
        assertFalse(stale.isDone());
        check.set(MET);
        now = 412;
        frames(1, SESSION, PLAY);
        assertEquals(new WaitReply(true, 412, List.of(), "play", 3, "Shop"), stale.get());
    }

    @Test
    void namesTheServerWhenItNeverAnswered() throws Exception {
        check.set(MET);
        CompletableFuture<WaitReply> condition = condition(500);
        frames(5, SESSION, PLAY);
        now = 500;
        frames(1, SESSION, PLAY);
        assertEquals(new WaitReply(false, 500, List.of("server"), "play", 3, "Shop"), condition.get());
    }

    @Test
    void givesUpAtOnceWhenTheConditionCannotCome() throws Exception {
        check.set(new Check(List.of("pack_failed_download"), true));
        CompletableFuture<WaitReply> condition = condition(60_000);
        frames(1, SESSION, PLAY);
        answerPings();
        now = 230;
        frames(1, SESSION, PLAY);
        assertEquals(new WaitReply(false, 230, List.of("pack_failed_download"), "play", 3, "Shop"), condition.get());
    }

    @Test
    void answersWithTheVisitItEndedOn() throws Exception {
        CompletableFuture<WaitReply> condition = condition(10_000);
        frames(1, SESSION, PLAY);
        answerPings();
        frames(1, SESSION, PLAY);
        check.set(MET);
        Object next = new Object();
        Place moved = place(ClientPhase.PLAY, 4, Visit.Access.ALLOWED);
        frames(3, next, moved);
        assertFalse(condition.isDone());
        answerPings();
        frames(1, next, moved);
        assertEquals(4, condition.get().visit());
    }

    @Test
    void refusesToLookAtAServerThatIsNotAllowed() {
        check.set(MET);
        CompletableFuture<WaitReply> settled = queue.settling(10_000).result;
        CompletableFuture<WaitReply> condition = condition(10_000);
        CompletableFuture<String> read = queue.reading(seen -> "secret").result;
        frames(1, SESSION, PLAY);
        frames(1, null, ELSEWHERE);
        for (CompletableFuture<?> each : List.of(settled, condition, read)) {
            assertEquals(ClientError.SERVER_NOT_ALLOWED.wire(), refusal(each).code());
        }
    }

    @Test
    void readsAsSoonAsTheServerAnswered() throws Exception {
        CompletableFuture<Sighting> read = queue.reading(seen -> seen).result;
        frames(5, SESSION, PLAY);
        assertFalse(read.isDone());
        queue.frameStarted(SESSION);
        answerPings();
        queue.frameFinished(state(), PLAY);
        assertTrue(read.get().synced());
        assertNull(read.get().syncSkipped());
    }

    @Test
    void readsWithoutTheServerAfterTwoSeconds() throws Exception {
        CompletableFuture<Sighting> read = queue.reading(seen -> seen).result;
        now = 1999;
        frames(5, SESSION, PLAY);
        assertFalse(read.isDone());
        now = 2000;
        frames(1, SESSION, PLAY);
        assertFalse(read.get().synced());
        assertEquals("no_reply", read.get().syncSkipped());
    }

    @Test
    void readsAtOnceOutsidePlay() throws Exception {
        CompletableFuture<Sighting> read = queue.reading(seen -> seen).result;
        frames(1, null, DISCONNECTED);
        assertFalse(read.get().synced());
        assertEquals("not_in_play", read.get().syncSkipped());
        assertEquals(List.of(), pings);
    }

    @Test
    void passesOnAFailedReadWithoutStoppingTheOthers() throws Exception {
        CompletableFuture<String> broken = queue.<String>reading(seen -> {
            throw new IllegalStateException("broken");
        }).result;
        CompletableFuture<String> outdated = queue.<String>reading(seen -> {
            throw new NoSuchMethodError("outdated");
        }).result;
        CompletableFuture<WaitReply> wait = queue.waitingFor(10_000, seen -> {
            throw new NoSuchMethodError("outdated");
        }).result;
        CompletableFuture<String> fine = queue.reading(seen -> "read").result;
        frames(1, null, DISCONNECTED);
        assertEquals("read", fine.get());
        assertEquals("broken", assertThrows(ExecutionException.class, broken::get).getCause().getMessage());
        assertInstanceOf(LinkageError.class, assertThrows(ExecutionException.class, outdated::get).getCause());
        assertInstanceOf(LinkageError.class, assertThrows(ExecutionException.class, wait::get).getCause());
    }

    @Test
    void timesOutOnlyWhenTheGameNeverLooked() {
        CaptureQueue impatient = new CaptureQueue(this, () -> 0, 1);
        for (Runnable request : List.<Runnable>of(
                () -> impatient.settled(1),
                () -> impatient.await(1, seen -> MET),
                () -> impatient.read(seen -> "read"))) {
            assertEquals(ClientError.TIMEOUT.wire(), assertThrows(Refusal.class, request::run).code());
        }
    }

    @Test
    void tellsWhatItLastSawWhenTheGameStopsResponding() {
        CaptureQueue impatient = new CaptureQueue(this, () -> 0, 1);
        CaptureQueue.Request<WaitReply> condition = impatient.waitingFor(1, seen -> NOT_YET);
        CaptureQueue.Request<WaitReply> settled = impatient.settling(1);
        impatient.frameStarted(null);
        impatient.frameFinished(state(), DISCONNECTED);
        assertEquals(new WaitReply(false, 0, List.of("screen"), "disconnected", 3, "Shop"),
                impatient.answer(condition));
        assertEquals(new WaitReply(false, 0, List.of("frames"), "disconnected", 3, "Shop"),
                impatient.answer(settled));
    }

    @Override
    public boolean free() {
        return true;
    }

    @Override
    public void show(View view) {
        throw new AssertionError("nothing here asks for another size");
    }

    @Override
    public boolean shown() {
        return true;
    }

    @Override
    public void ping(long id) {
        pings.add(id);
    }

    @Override
    public void grab(Capture capture, CompletableFuture<Screenshot> result) {
        result.complete(capture.screenshot(new byte[0], 1, 1, 3));
    }

    @Override
    public List<SlotArea> slots() {
        return List.of();
    }

    @Override
    public Refusal refusal(Place place) {
        return new Refusal(ClientError.SERVER_NOT_ALLOWED, "not here");
    }

    private CompletableFuture<WaitReply> condition(int timeoutMillis) {
        return queue.waitingFor(timeoutMillis, seen -> check.get()).result;
    }

    private void answerPings() {
        pings.forEach(queue::answered);
    }

    private void frames(int count, Object session, Place place) {
        for (int i = 0; i < count; i++) {
            queue.frameStarted(session);
            queue.frameFinished(state(), place);
        }
    }

    private GameState state() {
        return new GameState(true, "Shop", false, minimized, false, terrainReady, null, null, 1, "gpu");
    }

    private static Place place(ClientPhase phase, long visit, Visit.Access access) {
        return new Place(phase, visit, "localhost", Visits.judged(access), null);
    }

    private static Refusal refusal(CompletableFuture<?> request) {
        return assertInstanceOf(Refusal.class, assertThrows(ExecutionException.class, request::get).getCause());
    }
}
