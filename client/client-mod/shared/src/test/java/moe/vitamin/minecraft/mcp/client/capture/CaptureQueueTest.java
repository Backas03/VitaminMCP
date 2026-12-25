package moe.vitamin.minecraft.mcp.client.capture;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import moe.vitamin.minecraft.mcp.client.control.GameState;
import moe.vitamin.minecraft.mcp.client.control.Refusal;
import org.junit.jupiter.api.Test;

class CaptureQueueTest {

    private static final Path FILE = Path.of("01-a.png");
    private static final GameState PLAYING = new GameState(true, null, true, false, false, true, null, 0, "gpu");
    private static final GameState DRAWING = new GameState(true, null, true, false, false, false, null, 0, "gpu");
    private static final GameState TITLE = new GameState(false, "Title", true, false, false, true, null, 0, "gpu");
    private static final GameState MINIMIZED = new GameState(true, null, false, true, false, true, null, 0, "gpu");
    private static final GameState RELOADING = new GameState(false, null, true, false, true, false, null, 0, "gpu");

    private final List<Long> grabbed = new ArrayList<>();
    private final CaptureQueue queue = new CaptureQueue((file, frame, result) -> {
        grabbed.add(frame);
        result.complete(new Capture(file, frame, 1280, 720));
    });

    @Test
    void ignoresAFrameThatWasAlreadyBeingDrawn() throws Exception {
        queue.frameStarted();
        CompletableFuture<Capture> capture = queue.request(FILE);
        queue.frameFinished(PLAYING);
        assertFalse(capture.isDone());
        frames(PLAYING, 3);
        assertEquals(4, capture.get().frame());
    }

    @Test
    void waitsForThreeSettledFramesInARow() {
        CompletableFuture<Capture> capture = queue.request(FILE);
        frames(PLAYING, 2);
        frames(DRAWING, 1);
        frames(PLAYING, 2);
        assertFalse(capture.isDone());
        frames(PLAYING, 1);
        assertEquals(List.of(6L), grabbed);
    }

    @Test
    void waitsForAResourceReloadBeforeDecidingAnything() {
        CompletableFuture<Capture> capture = queue.request(FILE);
        frames(RELOADING, 50);
        assertFalse(capture.isDone());
        frames(PLAYING, 3);
        assertTrue(capture.isDone());
    }

    @Test
    void saysWhyThereIsNoImage() {
        assertEquals("not_rendering", refusal(MINIMIZED));
        assertEquals("no_world", refusal(TITLE));
        assertTrue(grabbed.isEmpty());
    }

    @Test
    void forgetsARequestNobodyIsWaitingFor() {
        queue.request(FILE).cancel(false);
        frames(PLAYING, 5);
        assertTrue(grabbed.isEmpty());
    }

    private String refusal(GameState state) {
        CompletableFuture<Capture> capture = queue.request(FILE);
        frames(state, 1);
        ExecutionException failure = assertThrows(ExecutionException.class, capture::get);
        return assertInstanceOf(Refusal.class, failure.getCause()).code();
    }

    private void frames(GameState state, int count) {
        for (int i = 0; i < count; i++) {
            queue.frameStarted();
            queue.frameFinished(state);
        }
    }
}
