package moe.vitamin.minecraft.mcp.client.input;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import moe.vitamin.minecraft.mcp.client.control.Refusal;
import org.junit.jupiter.api.Test;

class InputRunnerTest {

    private static final String W = "key.keyboard.w";
    private static final String SHIFT = "key.keyboard.left.shift";
    private static final String CLICK = "key.mouse.left";

    private final RecordingSink sink = new RecordingSink();
    private final InputRunner runner = new InputRunner(sink);

    @Test
    void holdsAKeyForExactlyTheTicksAsked() throws Exception {
        CompletableFuture<Integer> result = submit(
                new InputStep.Down(W), new InputStep.Wait(3), new InputStep.Up(W));
        runner.tick();
        assertEquals(List.of("+" + W + " 0"), sink.events);
        runner.tick();
        runner.tick();
        assertFalse(result.isDone());
        runner.tick();
        assertEquals(List.of("+" + W + " 0", "-" + W + " 0"), sink.events);
        assertEquals(3, result.get());
        assertFalse(runner.running());
    }

    @Test
    void tellsEveryEventWhichModifiersAreHeld() {
        submit(new InputStep.Down(SHIFT), new InputStep.Move(1, 2), new InputStep.Down(CLICK),
                new InputStep.Text("a"), new InputStep.Up(CLICK), new InputStep.Up(SHIFT));
        runner.tick();
        assertEquals(List.of("+" + SHIFT + " 1", "move 1.0 2.0", "+" + CLICK + " 1", "char 97 1",
                "-" + CLICK + " 1", "-" + SHIFT + " 0"), sink.events);
    }

    @Test
    void letsGoOfKeysTheScriptLeftDown() {
        CompletableFuture<Integer> result = submit(
                new InputStep.Down(SHIFT), new InputStep.Down(W), new InputStep.Wait(1));
        runner.tick();
        runner.tick();
        assertTrue(result.isDone());
        assertEquals(List.of("-" + W + " 1", "-" + SHIFT + " 0"), sink.events.subList(2, 4));
    }

    @Test
    void letsGoOfEveryKeyWhenAStepFails() {
        sink.failOn = "move";
        CompletableFuture<Integer> result = submit(
                new InputStep.Down(SHIFT), new InputStep.Down(CLICK), new InputStep.Move(1, 1));
        runner.tick();
        assertEquals("input_failed", refusal(result).code());
        assertEquals(List.of("-" + CLICK + " 1", "-" + SHIFT + " 0"), sink.events.subList(2, 4));
        assertFalse(runner.running());
    }

    @Test
    void letsGoOfTheOtherKeysWhenOneReleaseFails() {
        sink.failOn = "-" + CLICK;
        CompletableFuture<Integer> result = submit(new InputStep.Down(SHIFT), new InputStep.Down(CLICK));
        runner.tick();
        assertEquals("input_failed", refusal(result).code());
        assertEquals("-" + SHIFT + " 0", sink.events.getLast());
        assertFalse(runner.running());
    }

    @Test
    void letsGoOfEveryKeyWhenTheCallerGivesUp() {
        CompletableFuture<Integer> result = submit(
                new InputStep.Down(W), new InputStep.Wait(100), new InputStep.Up(W));
        runner.tick();
        result.cancel(false);
        runner.tick();
        assertEquals("-" + W + " 0", sink.events.getLast());
        assertFalse(runner.running());
    }

    @Test
    void pressesNothingWhenOneKeyIsUnknown() {
        CompletableFuture<Integer> result = submit(
                new InputStep.Down(W), new InputStep.Down("key.keyboard.nope"));
        runner.tick();
        assertEquals("bad_request", refusal(result).code());
        assertTrue(sink.events.isEmpty());
    }

    @Test
    void takesOneRequestAtATime() {
        submit(new InputStep.Wait(1));
        assertEquals("busy", assertThrows(Refusal.class, () -> submit(new InputStep.Wait(1))).code());
        runner.tick();
        runner.tick();
        assertFalse(submit(new InputStep.Wait(1)).isDone());
    }

    private CompletableFuture<Integer> submit(InputStep... steps) {
        return runner.submit(new InputScript(List.of(steps), 0));
    }

    private static Refusal refusal(CompletableFuture<Integer> result) {
        return assertInstanceOf(Refusal.class,
                assertThrows(ExecutionException.class, result::get).getCause());
    }

    private static final class RecordingSink implements InputSink {
        private final List<String> events = new ArrayList<>();
        private String failOn;

        @Override
        public boolean knows(String key) {
            return !key.endsWith("nope");
        }

        @Override
        public void key(String key, boolean down, int modifiers) {
            record((down ? "+" : "-") + key + " " + modifiers);
        }

        @Override
        public void cursor(double x, double y) {
            record("move " + x + " " + y);
        }

        @Override
        public void character(int codePoint, int modifiers) {
            record("char " + codePoint + " " + modifiers);
        }

        private void record(String event) {
            if (failOn != null && event.startsWith(failOn)) {
                throw new IllegalStateException(event);
            }
            events.add(event);
        }
    }
}
