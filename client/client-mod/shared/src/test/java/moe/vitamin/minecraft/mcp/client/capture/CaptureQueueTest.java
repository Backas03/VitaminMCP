package moe.vitamin.minecraft.mcp.client.capture;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.common.net.InetAddresses;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;
import moe.vitamin.minecraft.mcp.client.access.FakeWire;
import moe.vitamin.minecraft.mcp.client.access.ModConfig;
import moe.vitamin.minecraft.mcp.client.access.Place;
import moe.vitamin.minecraft.mcp.client.access.ServerAccess;
import moe.vitamin.minecraft.mcp.client.access.Whereabouts;
import moe.vitamin.minecraft.mcp.client.control.GameState;
import moe.vitamin.minecraft.mcp.client.control.Refusal;
import moe.vitamin.minecraft.mcp.contract.client.ClientError;
import moe.vitamin.minecraft.mcp.contract.client.ClientPhase;
import moe.vitamin.minecraft.mcp.contract.client.Screenshot;
import moe.vitamin.minecraft.mcp.contract.client.SlotArea;
import org.junit.jupiter.api.Test;

class CaptureQueueTest implements CaptureQueue.Camera {

    private static final byte[] PNG = {1, 2, 3};
    private static final List<SlotArea> SLOTS = List.of(new SlotArea(13, 624, 268, 32, 32));
    private static final Object SESSION = new Object();
    private static final Path CONFIG = Path.of("capture-queue", ModConfig.FILE_NAME);
    private static final InetSocketAddress SERVER = new InetSocketAddress(InetAddress.getLoopbackAddress(), 25565);
    private static final InetSocketAddress OTHER_SERVER =
            new InetSocketAddress(InetAddresses.forString("192.0.2.7"), 25565);
    private static final Place PLAY = place(ClientPhase.PLAY, true);
    private static final Place CONFIGURATION = place(ClientPhase.CONFIGURATION, true);
    private static final Place DISCONNECTED = place(ClientPhase.DISCONNECTED, true);
    private static final Place ELSEWHERE = place(ClientPhase.PLAY, false);

    private final List<Long> pings = new ArrayList<>();
    private final List<Capture> grabbed = new ArrayList<>();
    private final CaptureQueue queue = new CaptureQueue(this, () -> TimeUnit.MILLISECONDS.toNanos(this.now));

    private Supplier<List<SlotArea>> slots = () -> SLOTS;
    private Object currentSession;
    private long now;
    private long frame;

    @Test
    void countsNoFrameBeforeTheServerAnswered() throws Exception {
        CompletableFuture<Screenshot> shot = request(10_000);
        frames(20, SESSION, world(true), PLAY);
        assertEquals(1, pings.size());
        assertFalse(shot.isDone());

        startFrame(SESSION);
        queue.answered(pings.getFirst());
        queue.frameFinished(world(true), PLAY);
        frames(2, SESSION, world(true), PLAY);
        assertFalse(shot.isDone());
        frames(1, SESSION, world(true), PLAY);

        Screenshot screenshot = shot.get();
        assertEquals(24, screenshot.frame());
        assertEquals(24, screenshot.framesDrawn());
        assertTrue(screenshot.synced());
        assertNull(screenshot.syncSkipped());
        assertTrue(screenshot.settled());
        assertEquals(List.of(), screenshot.waitingFor());
        assertArrayEquals(PNG, screenshot.image());
    }

    @Test
    void ignoresAFrameThatWasAlreadyBeingDrawn() throws Exception {
        startFrame(null);
        CompletableFuture<Screenshot> shot = request(10_000);
        queue.frameFinished(menu(), DISCONNECTED);
        frames(2, null, menu(), DISCONNECTED);
        assertFalse(shot.isDone());
        frames(1, null, menu(), DISCONNECTED);
        assertEquals(4, shot.get().frame());
        assertEquals(3, shot.get().framesDrawn());
    }

    @Test
    void waitsForThreeSettledFramesInARow() throws Exception {
        CompletableFuture<Screenshot> shot = answeredRequest(10_000);
        frames(2, SESSION, world(true), PLAY);
        frames(1, SESSION, world(false), PLAY);
        frames(2, SESSION, world(true), PLAY);
        frames(1, SESSION, reloading(), PLAY);
        frames(2, SESSION, world(true), PLAY);
        assertFalse(shot.isDone());
        frames(1, SESSION, world(true), PLAY);
        assertTrue(shot.get().settled());
        assertEquals(1, grabbed.size());
    }

    @Test
    void takesAPictureWithoutAWorldAndSaysItDidNotAskTheServer() throws Exception {
        for (Place place : List.of(CONFIGURATION, DISCONNECTED)) {
            CompletableFuture<Screenshot> shot = request(10_000);
            frames(1, null, reloading(), place);
            frames(2, null, menu(), place);
            assertFalse(shot.isDone());
            frames(1, null, menu(), place);
            assertTrue(shot.get().settled());
            assertFalse(shot.get().synced());
            assertEquals(Screenshot.SKIPPED_NOT_IN_PLAY, shot.get().syncSkipped());
            assertEquals(place.phase().wire(), shot.get().phase());
        }
        assertEquals(List.of(), pings);
    }

    @Test
    void asksAgainWhenThePlayerEntersPlayWhileItWaits() throws Exception {
        CompletableFuture<Screenshot> shot = request(10_000);
        frames(2, null, menu(), CONFIGURATION);
        frames(5, SESSION, world(true), PLAY);
        assertEquals(1, pings.size());
        assertFalse(shot.isDone());

        frames(1, null, menu(), CONFIGURATION);
        queue.answered(pings.getFirst());
        frames(5, new Object(), world(true), PLAY);
        assertEquals(2, pings.size());
        assertNotEquals(pings.get(0), pings.get(1));
        assertFalse(shot.isDone());

        queue.answered(pings.get(1));
        frames(3, currentSession, world(true), PLAY);
        assertTrue(shot.get().synced());
    }

    @Test
    void givesTheLastFrameAndTheReasonsWhenItNeverSettles() throws Exception {
        CompletableFuture<Screenshot> shot = answeredRequest(500);
        frames(30, SESSION, world(false), PLAY);
        assertFalse(shot.isDone());
        now = 500;
        frames(1, SESSION, world(false), PLAY);

        Screenshot screenshot = shot.get();
        assertFalse(screenshot.settled());
        assertTrue(screenshot.synced());
        assertEquals(List.of(Screenshot.WAITING_TERRAIN, Screenshot.WAITING_FRAMES), screenshot.waitingFor());
        assertEquals(frame, screenshot.frame());
        assertEquals(500, screenshot.waitedMillis());
    }

    @Test
    void givesTheLastFrameWhenTheServerNeverAnswers() throws Exception {
        CompletableFuture<Screenshot> shot = request(500);
        frames(30, SESSION, world(true), PLAY);
        now = 501;
        frames(1, SESSION, world(true), PLAY);

        Screenshot screenshot = shot.get();
        assertFalse(screenshot.settled());
        assertFalse(screenshot.synced());
        assertEquals(Screenshot.SKIPPED_NO_REPLY, screenshot.syncSkipped());
        assertEquals(List.of(Screenshot.WAITING_SERVER, Screenshot.WAITING_FRAMES), screenshot.waitingFor());
        assertEquals(31, screenshot.framesDrawn());
        assertTrue(queue.ownsPing(pings.getFirst()));
    }

    @Test
    void timesOutOnlyWhenNoFrameWasDrawn() {
        Refusal refusal = assertThrows(Refusal.class, () -> queue.take(50, false));
        assertEquals(ClientError.TIMEOUT.wire(), refusal.code());
        assertEquals("The game drew no frame in 50 ms.", refusal.getMessage());
        frames(5, null, menu(), DISCONNECTED);
        assertEquals(List.of(), grabbed);
    }

    @Test
    void handsTheUnsettledFrameToTheRequestThatIsWaiting() throws Exception {
        CaptureQueue live = new CaptureQueue(this, System::nanoTime);
        AtomicBoolean drawing = new AtomicBoolean(true);
        CountDownLatch running = new CountDownLatch(1);
        Thread game = Thread.ofPlatform().daemon().start(() -> {
            while (drawing.get()) {
                live.frameStarted(SESSION);
                live.frameFinished(world(true), PLAY);
                running.countDown();
            }
        });
        try {
            assertTrue(running.await(10, TimeUnit.SECONDS));
            Screenshot screenshot = live.take(500, false);
            assertFalse(screenshot.settled());
            assertEquals(Screenshot.SKIPPED_NO_REPLY, screenshot.syncSkipped());
            assertTrue(screenshot.waitedMillis() >= 500);
        } finally {
            drawing.set(false);
            game.join();
        }
    }

    @Test
    void refusesWhenTheServerChangesWhileItWaits() {
        CompletableFuture<Screenshot> shot = answeredRequest(10_000);
        frames(2, SESSION, world(true), PLAY);
        frames(1, SESSION, world(true), ELSEWHERE);
        assertEquals(ClientError.SERVER_NOT_ALLOWED.wire(), refusal(shot).code());

        CompletableFuture<Screenshot> late = answeredRequest(500);
        frames(5, SESSION, world(false), PLAY);
        now = 1000;
        frames(1, SESSION, world(false), ELSEWHERE);
        assertEquals(ClientError.SERVER_NOT_ALLOWED.wire(), refusal(late).code());
        assertEquals(List.of(), grabbed);
    }

    @Test
    void refusesWhenTheServerHandsThePlayerOverWhileItWaits() {
        Whereabouts<FakeWire> whereabouts =
                new Whereabouts<>(new ServerAccess(CONFIG, name -> List.of(), Runnable::run));
        whereabouts.connecting("localhost", 25565);
        whereabouts.opened(new FakeWire(SERVER, SERVER));
        CompletableFuture<Screenshot> shot = answeredRequest(10_000);
        frames(2, SESSION, world(true), whereabouts.look(Place.ScreenKind.OTHER, true, false));
        assertFalse(shot.isDone());

        whereabouts.connecting("play.example.com", 25565);
        whereabouts.opened(new FakeWire(OTHER_SERVER, OTHER_SERVER));
        frames(1, new Object(), world(true), whereabouts.look(Place.ScreenKind.OTHER, true, false));
        assertEquals(ClientError.SERVER_NOT_ALLOWED.wire(), refusal(shot).code());
        assertEquals(List.of(), grabbed);
    }

    @Test
    void numbersThePictureLikeTheFrameItShows() throws Exception {
        Whereabouts<FakeWire> whereabouts =
                new Whereabouts<>(new ServerAccess(CONFIG, name -> List.of(), Runnable::run));
        whereabouts.connecting("localhost", 25565);
        FakeWire proxy = new FakeWire(SERVER, SERVER);
        whereabouts.opened(proxy);
        CompletableFuture<Screenshot> shot = answeredRequest(10_000);
        frames(2, SESSION, world(true), whereabouts.look(Place.ScreenKind.OTHER, true, false));

        proxy.phase = ClientPhase.CONFIGURATION;
        frames(1, null, menu(), whereabouts.look(Place.ScreenKind.CONNECTING, false, false));
        proxy.phase = ClientPhase.PLAY;
        proxy.play = new Object();
        Place moved = whereabouts.look(Place.ScreenKind.OTHER, true, false);
        frames(1, proxy.play, world(true), moved);
        assertFalse(shot.isDone());
        queue.answered(pings.getLast());
        frames(3, proxy.play, world(true), moved);
        assertEquals(3, shot.get().visit());
        assertEquals("play", shot.get().phase());

        CompletableFuture<Screenshot> kicked = request(10_000);
        proxy.open = false;
        frames(3, null, menu(), whereabouts.look(Place.ScreenKind.DISCONNECTED, false, false));
        assertEquals(3, kicked.get().visit());
        assertEquals("disconnected", kicked.get().phase());
    }

    @Test
    void addsTheSlotsOnlyWhenAskedFor() throws Exception {
        CompletableFuture<Screenshot> plain = request(10_000);
        CompletableFuture<Screenshot> annotated = queue.picture(10_000, true).result;
        frames(3, null, menu(), DISCONNECTED);
        assertNull(plain.get().slots());
        assertEquals(SLOTS, annotated.get().slots());
    }

    @Test
    void aSlotThatCannotBeReadFailsOnlyThePictureThatAskedForIt() throws Exception {
        CompletableFuture<Screenshot> plain = request(10_000);
        frames(1, null, menu(), DISCONNECTED);
        assertFalse(queue.wantsSlots());
        for (Throwable broken : List.of(new IllegalStateException("broken"), new NoSuchMethodError("broken"))) {
            slots = () -> {
                if (broken instanceof RuntimeException failure) {
                    throw failure;
                }
                throw (LinkageError) broken;
            };
            CompletableFuture<Screenshot> annotated = queue.picture(10_000, true).result;
            queue.frameStarted(null);
            assertTrue(queue.wantsSlots());
            queue.frameFinished(menu(), DISCONNECTED);
            frames(2, null, menu(), DISCONNECTED);
            assertSame(broken, assertThrows(ExecutionException.class, annotated::get).getCause());
            assertFalse(queue.wantsSlots());
        }
        assertNull(plain.get().slots());
    }

    @Test
    void refusesAMinimizedWindow() {
        CompletableFuture<Screenshot> shot = request(10_000);
        frames(1, null, new GameState(false, null, false, true, false, false, null, null, 0, "gpu"), DISCONNECTED);
        assertEquals(ClientError.NOT_RENDERING.wire(), refusal(shot).code());
    }

    @Test
    void forgetsARequestNobodyIsWaitingFor() {
        request(10_000).cancel(false);
        frames(5, null, menu(), DISCONNECTED);
        assertEquals(List.of(), grabbed);
    }

    @Test
    void knowsItsOwnPingsFromTheGames() {
        answeredRequest(10_000);
        request(10_000);
        frames(1, SESSION, world(true), PLAY);
        assertEquals(2, pings.size());
        assertTrue(pings.stream().allMatch(queue::ownsPing));
        assertTrue(pings.stream().allMatch(ping -> ping < 0));
        for (long games : new long[] {0, 123_456_789L, -1, -123_456_789L, Long.MAX_VALUE}) {
            assertFalse(queue.ownsPing(games));
        }
    }

    @Test
    void stillKnowsAPingWhoseReplyComesAfterTheRequestIsGone() {
        CompletableFuture<Screenshot> shot = request(500);
        now = 500;
        frames(1, SESSION, world(true), PLAY);
        assertTrue(shot.isDone());
        queue.answered(pings.getFirst());
        assertTrue(queue.ownsPing(pings.getFirst()));
    }

    @Test
    void waitsForAGameThatStoppedDrawingAndThenGivesUp() {
        CaptureQueue impatient = new CaptureQueue(this, () -> 0, 1);
        CaptureQueue.Request<Screenshot> request = impatient.picture(1, false);
        for (int i = 0; i < 5; i++) {
            impatient.frameStarted(SESSION);
            impatient.frameFinished(world(false), PLAY);
        }
        Refusal refusal = assertThrows(Refusal.class, () -> impatient.answer(request));
        assertEquals(ClientError.TIMEOUT.wire(), refusal.code());
        assertEquals("The game drew 5 frames in 1 ms and then stopped before one could be read. "
                + "Try again when it responds.", refusal.getMessage());

        impatient.frameStarted(SESSION);
        impatient.frameFinished(world(true), PLAY);
        assertFalse(impatient.waiting());
        assertEquals(List.of(), grabbed);
    }

    @Test
    void saysWhetherAnyFrameHasToBeLookedAt() {
        assertFalse(queue.waiting());
        CompletableFuture<Screenshot> shot = request(10_000);
        startFrame(null);
        assertTrue(queue.waiting());
        queue.frameFinished(menu(), DISCONNECTED);
        frames(2, null, menu(), DISCONNECTED);
        assertTrue(shot.isDone());
        assertFalse(queue.waiting());
        startFrame(null);
        assertFalse(queue.waiting());
    }

    @Override
    public void ping(long id) {
        pings.add(id);
    }

    @Override
    public void grab(Capture capture, CompletableFuture<Screenshot> result) {
        grabbed.add(capture);
        result.complete(capture.screenshot(PNG, 1280, 720));
    }

    @Override
    public Refusal refusal(Place place) {
        return new Refusal(ClientError.SERVER_NOT_ALLOWED, "not here");
    }

    @Override
    public List<SlotArea> slots() {
        return slots.get();
    }

    private CompletableFuture<Screenshot> request(int timeoutMillis) {
        return queue.picture(timeoutMillis, false).result;
    }

    private CompletableFuture<Screenshot> answeredRequest(int timeoutMillis) {
        CompletableFuture<Screenshot> shot = request(timeoutMillis);
        startFrame(SESSION);
        queue.answered(pings.getLast());
        queue.frameFinished(world(true), PLAY);
        assertFalse(shot.isDone());
        return shot;
    }

    private void frames(int count, Object session, GameState state, Place place) {
        for (int i = 0; i < count; i++) {
            startFrame(session);
            queue.frameFinished(state(state), place);
        }
    }

    private void startFrame(Object session) {
        currentSession = session;
        frame = queue.frameStarted(session);
    }

    private GameState state(GameState state) {
        return new GameState(state.inWorld(), state.screen(), state.focused(), state.minimized(), state.reloading(),
                state.terrainReady(), state.pointingAtBlock(), state.hoveredSlot(), frame,
                state.renderer());
    }

    private static Refusal refusal(CompletableFuture<Screenshot> shot) {
        ExecutionException failure = assertThrows(ExecutionException.class, shot::get);
        return assertInstanceOf(Refusal.class, failure.getCause());
    }

    private static GameState world(boolean terrainReady) {
        return new GameState(true, null, true, false, false, terrainReady, null, null, 0, "gpu");
    }

    private static GameState menu() {
        return new GameState(false, "Connection Lost", true, false, false, false, null, null, 0, "gpu");
    }

    private static GameState reloading() {
        return new GameState(false, null, true, false, true, false, null, null, 0, "gpu");
    }

    private static Place place(ClientPhase phase, boolean allowed) {
        ServerAccess access = new ServerAccess(CONFIG, name -> List.of(), Runnable::run);
        InetSocketAddress server = allowed ? SERVER : OTHER_SERVER;
        return new Place(phase, 3, "localhost", access.enter(server, server), null);
    }
}
