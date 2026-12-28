package moe.vitamin.minecraft.mcp.contract.client;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.Collections;
import java.util.List;
import java.util.Locale;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

class ActRequestTest {

    private static final String HOLDER = "f3c1c7de-2d0f-4c0e-8f3a-1b1f7d0f9a20";
    private static final ActStep JUMP = new ActStep.Press("key.jump", 1, null, null, null);

    @Test
    void aHolderIsAUuidInOneForm() {
        assertDoesNotThrow(() -> new ActRelease(HOLDER));
        refused(() -> new ActRelease("me"));
        refused(() -> new ActRelease("1-1-1-1-1"));
        refused(() -> new ActRelease(HOLDER.toUpperCase(Locale.ROOT)));
        refused(() -> request(0, null, null, List.of()));
    }

    @Test
    void aMoveNeedsTheSizeOfItsPictureAndNothingElseTakesOne() {
        ActStep move = new ActStep.Move(1, 1);
        assertDoesNotThrow(() -> request(0, 1280, 720, List.of(move)));
        assertDoesNotThrow(() -> request(0, null, null, List.of(JUMP)));
        refused(() -> request(0, null, null, List.of(move)));
        refused(() -> request(0, 1280, null, List.of(move)));
        refused(() -> request(0, 0, 720, List.of(move)));
        refused(() -> request(0, 1280, 720, List.of(JUMP)));
        refused(() -> request(0, null, 720, List.of(JUMP)));
    }

    @Test
    void theWholeRequestIsBounded() {
        assertDoesNotThrow(() -> request(60_000, null, null, Collections.nCopies(200, JUMP)));
        refused(() -> request(60_001, null, null, List.of(JUMP)));
        refused(() -> request(-1, null, null, List.of(JUMP)));
        refused(() -> request(0, null, null, Collections.nCopies(201, JUMP)));
        assertDoesNotThrow(() -> request(0, null, null, List.of(new ActStep.Wait(1_199), JUMP)));
        refused(() -> request(0, null, null, List.of(new ActStep.Wait(1_200), JUMP)));
    }

    @Test
    void beforeThePlayerIsInOnlyAScreenCanBeUsed() {
        assertDoesNotThrow(() -> joining(new ActStep.Widget("Proceed", null), new ActStep.Wait(20),
                new ActStep.Text("yes"), new ActStep.Scroll(-1),
                new ActStep.Press("key.keyboard.enter", 1, null, null, null),
                new ActStep.Press(ActStep.LEFT_CLICK, 1, null, null, ActExpect.ofScreenOpen(true)),
                new ActStep.Press(ActStep.LEFT_CLICK, 1, null, null, ActExpect.ofScreen("Pack"))));
        for (ActStep step : List.of(
                new ActStep.Slot(0, ActStep.LEFT_CLICK, null),
                new ActStep.Look(0, 0, 0),
                new ActStep.LookBlock("0 1 2", null),
                new ActStep.LookEntity(0, 0, 0, 2, null),
                new ActStep.Down("key.sneak"),
                new ActStep.Up("key.sneak"),
                new ActStep.Press("key.use", 1, null, null, ActExpect.ofBlock("0 1 2", null)),
                new ActStep.Press("key.use", 1, null, null, ActExpect.ofScreenOpen(false)))) {
            assertDoesNotThrow(() -> request(0, null, null, List.of(step)));
            refused(() -> joining(new ActStep.Wait(1), step));
        }
    }

    @Test
    void untilBrokenNeedsTheBlockItBreaks() {
        ActExpect block = ActExpect.ofBlock("0 -61 2", null);
        assertDoesNotThrow(() -> new ActStep.Press("key.attack", 600, null, ActStep.BROKEN, block));
        refused(() -> new ActStep.Press("key.attack", 600, null, ActStep.BROKEN, null));
        refused(() -> new ActStep.Press(
                "key.attack", 600, null, ActStep.BROKEN, ActExpect.ofScreenOpen(false)));
        refused(() -> new ActStep.Press("key.attack", 600, null, "gone", block));
    }

    @Test
    void untilClosedNeedsAScreenToClose() {
        assertDoesNotThrow(() -> new ActStep.Press(
                "key.keyboard.escape", 5, null, ActStep.CLOSED, ActExpect.ofScreenOpen(true)));
        assertDoesNotThrow(() -> new ActStep.Press(
                "key.keyboard.enter", 5, null, ActStep.CLOSED, ActExpect.ofScreen("Chat")));
        refused(() -> new ActStep.Press("key.keyboard.escape", 5, null, ActStep.CLOSED, null));
        refused(() -> new ActStep.Press(
                "key.keyboard.escape", 5, null, ActStep.CLOSED, ActExpect.ofScreenOpen(false)));
        refused(() -> new ActStep.Press(
                "key.keyboard.escape", 5, null, ActStep.CLOSED, ActExpect.ofBlock("0 1 2", null)));
    }

    @Test
    void anExpectationIsExactlyOneThing() {
        refused(() -> new ActExpect(null, null, null, null, null));
        refused(() -> new ActExpect("0 1 2", null, null, "Shop", null));
        refused(() -> ActExpect.ofScreen(" "));
        refused(() -> ActExpect.ofBlock("0 151", null));
        refused(() -> ActExpect.ofBlock("0.5 151 2", null));
        refused(() -> new ActExpect(null, null, "villager", null, null));
        refused(() -> new ActExpect(null, "up", null, "Shop", null));
        refused(() -> ActExpect.ofBlock("0 1 2", "top"));
        assertDoesNotThrow(() -> ActExpect.ofBlock("0 1 2", "up"));
        assertEquals("looked", ActExpect.lookedEntity().entity());
    }

    @Test
    void aStepRefusesWhatTheGameCouldNotDo() {
        refused(() -> new ActStep.Text(""));
        refused(() -> new ActStep.Text("two\nlines"));
        refused(() -> new ActStep.Text("a".repeat(1_025)));
        refused(() -> new ActStep.Scroll(0));
        refused(() -> new ActStep.Scroll(Double.NaN));
        refused(() -> new ActStep.Slot(-1, ActStep.LEFT_CLICK, null));
        refused(() -> new ActStep.Slot(0, ActStep.LEFT_CLICK, List.of("super")));
        refused(() -> new ActStep.Slot(0, ActStep.LEFT_CLICK, List.of("shift", "shift")));
        refused(() -> new ActStep.LookBlock("0 1 2", "top"));
        refused(() -> new ActStep.LookEntity(0, 0, 0, 2, "PLAYER"));
        refused(() -> new ActStep.LookEntity(0, 0, 0, 2, "villager"));
        refused(() -> new ActStep.LookEntity(0, 0, 0, 0, null));
        refused(() -> new ActStep.LookEntity(0, 0, 0, Double.NaN, null));
        refused(() -> new ActStep.Look(0, Double.POSITIVE_INFINITY, 0));
        refused(() -> new ActStep.Widget(" ", null));
        refused(() -> new ActStep.Press(" ", 1, null, null, null));
        refused(() -> new ActStep.Press("key.jump", 0, null, null, null));
    }

    @Test
    void aProxyCommandIsTheOnlyStepOfItsRequest() {
        ActStep command = new ActStep.ProxyCommand("server survival");
        assertDoesNotThrow(() -> request(0, null, null, List.of(command)));
        refused(() -> request(0, null, null, List.of(command, new ActStep.Wait(1))));
        refused(() -> request(0, null, null, List.of(JUMP, command)));
        refused(() -> request(0, null, null, List.of(command, command)));
        refused(() -> request(0, 1280, 720, List.of(command)));
        refused(() -> joining(command));
    }

    @Test
    void aProxyCommandIsKeptWithoutItsSlash() {
        assertEquals("server survival", new ActStep.ProxyCommand("/server survival").command());
        assertEquals("server survival", new ActStep.ProxyCommand("server survival").command());
        assertEquals("a".repeat(256), new ActStep.ProxyCommand("/" + "a".repeat(256)).command());
        refused(() -> new ActStep.ProxyCommand("a".repeat(257)));
        refused(() -> new ActStep.ProxyCommand("//server survival"));
        refused(() -> new ActStep.ProxyCommand(""));
        refused(() -> new ActStep.ProxyCommand("/"));
        refused(() -> new ActStep.ProxyCommand("/ "));
        refused(() -> new ActStep.ProxyCommand("server\nsurvival"));
        refused(() -> new ActStep.ProxyCommand("server survival\u007f"));
        assertThrows(NullPointerException.class, () -> new ActStep.ProxyCommand(null));
    }

    private static ActRequest request(int holdMillis, Integer width, Integer height, List<ActStep> steps) {
        return new ActRequest(HOLDER, holdMillis, 3, false, width, height, steps);
    }

    private static ActRequest joining(ActStep... steps) {
        return new ActRequest(HOLDER, 0, 3, true, null, null, List.of(steps));
    }

    private static void refused(Executable made) {
        assertThrows(IllegalArgumentException.class, made);
    }
}
