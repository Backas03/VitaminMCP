package moe.vitamin.minecraft.mcp.client.input;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import moe.vitamin.minecraft.mcp.client.control.Refusal;
import moe.vitamin.minecraft.mcp.contract.client.ActExpect;
import moe.vitamin.minecraft.mcp.contract.client.ActStep;
import moe.vitamin.minecraft.mcp.contract.client.ActStepResult;
import moe.vitamin.minecraft.mcp.contract.client.ActTarget;
import moe.vitamin.minecraft.mcp.contract.client.ClientError;
import org.junit.jupiter.api.Test;

class InputRunnerTest {

    private static final String W = "key.keyboard.w";
    private static final String SHIFT = "key.keyboard.left.shift";
    private static final String CONTROL = "key.keyboard.left.control";
    private static final String CLICK = "key.mouse.left";
    private static final String BLOCK = "0 151 2";
    private static final String HOLDER = "f3c1c7de-2d0f-4c0e-8f3a-1b1f7d0f9a20";
    private static final String OTHER = "aaaaaaaa-2d0f-4c0e-8f3a-1b1f7d0f9a20";

    private final AtomicLong nanos = new AtomicLong(5_000);
    private final FakeHands hands = new FakeHands();
    private final List<CompletableFuture<Boolean>> pings = new ArrayList<>();
    private InputRunner runner = new InputRunner(hands, nanos::get);
    private Refusal guard;

    @Test
    void holdsAKeyForExactlyTheTicksAsked() {
        CompletableFuture<RunReport> result = start(down(W), new ActStep.Wait(3), up(W));
        runner.tick();
        assertEquals(List.of("+" + W + " 0"), hands.events);
        ticks(2);
        assertFalse(result.isDone());
        runner.tick();
        assertEquals(List.of("+" + W + " 0", "-" + W + " 0"), hands.pressed());
        assertEquals(3, done(result).ticks());
        assertFalse(runner.held());
        assertFalse(hands.taken);
    }

    @Test
    void aHoldKeepsOthersOutAndPressesNothing() {
        InputRunner.Hold hold = runner.hold(HOLDER, 10_000, nanos.get() + TimeUnit.SECONDS.toNanos(20));
        assertTrue(runner.held());
        assertTrue(runner.running());
        assertNull(hold.stopped());
        ticks(3);
        assertThrows(Refusal.class, () -> submit(HOLDER, 0, down(W)));
        assertThrows(Refusal.class, () -> submit(OTHER, 0, down(W)));
        assertThrows(Refusal.class, () -> runner.hold(OTHER, 0, nanos.get()));
        CompletableFuture<?> released = runner.release(OTHER);
        assertTrue(released.isDone());
        assertNull(hold.stopped());
        hold.end();
        assertTrue(runner.held());
        assertFalse(runner.running());
        assertThrows(Refusal.class, () -> submit(OTHER, 0, down(W)));
        nanos.addAndGet(TimeUnit.SECONDS.toNanos(10));
        assertFalse(runner.held());
        assertEquals(List.of(), hands.events);
        assertFalse(hands.taken);
    }

    @Test
    void escAndAReleaseReachAHold() {
        InputRunner.Hold released = runner.hold(HOLDER, 10_000, nanos.get() + TimeUnit.SECONDS.toNanos(20));
        CompletableFuture<?> over = runner.release(HOLDER);
        assertEquals("cancelled", released.stopped().code());
        assertFalse(over.isDone());
        released.end();
        assertTrue(over.isDone());
        assertFalse(runner.held());

        InputRunner.Hold stopped = runner.hold(OTHER, 0, nanos.get() + TimeUnit.SECONDS.toNanos(20));
        AtomicInteger told = new AtomicInteger();
        assertNull(runner.stopped());
        assertTrue(runner.escape(told::incrementAndGet));
        assertEquals(1, told.get());
        assertEquals("cancelled", runner.stopped().code());
        assertTrue(stopped.stopped().getMessage().contains("pressed Esc"), stopped.stopped().getMessage());
        stopped.end();
        assertThrows(Refusal.class, () -> runner.hold(HOLDER, 0, nanos.get()));
        nanos.addAndGet(TimeUnit.SECONDS.toNanos(60));
        assertNull(runner.stopped());
    }

    @Test
    void isRunningFromTheRequestToTheLastStepAndNotWhileItOnlyHolds() {
        assertFalse(runner.running());
        CompletableFuture<RunReport> result = start(down(W), new ActStep.Wait(3), up(W));
        assertTrue(runner.running());
        ticks(3);
        assertTrue(runner.running());
        runner.tick();
        done(result);
        assertFalse(runner.running());
    }

    @Test
    void holdsModifiersAroundThePressedKey() {
        CompletableFuture<RunReport> result =
                start(new ActStep.Press(CLICK, 2, List.of("shift", "control"), null, null));
        ticks(3);
        assertEquals(List.of("+" + SHIFT + " 1", "+" + CONTROL + " 3", "+" + CLICK + " 3",
                "-" + CLICK + " 3", "-" + CONTROL + " 1", "-" + SHIFT + " 0"), hands.pressed());
        assertEquals(2, done(result).ticks());
    }

    @Test
    void tellsEveryEventWhichModifiersAreHeld() {
        hands.field = new FakeHands.Field("");
        start(down(SHIFT), new ActStep.Move(1, 2), down(CLICK), new ActStep.Text("a"), new ActStep.Scroll(-2),
                up(CLICK), up(SHIFT));
        runner.tick();
        hands.frames++;
        runner.tick();
        assertEquals(List.of("+" + SHIFT + " 1", "move 1.0 2.0", "moved", "+" + CLICK + " 1", "char 97 1",
                "scroll -2.0", "-" + CLICK + " 1", "-" + SHIFT + " 0", "give back"), hands.events);
    }

    @Test
    void pressesTheKeyThePlayerBoundToAnAction() {
        CompletableFuture<RunReport> result = start(press("key.use", 1, null, null));
        ticks(2);
        assertEquals(List.of("+key.mouse.right 0", "-key.mouse.right 0"), hands.pressed());
        done(result);
        assertEquals("input_ignored", refusal(run(press("key.unbound", 1, null, null))).code());
    }

    @Test
    void sendsAProxyCommandOnceAndTypesNothing() {
        hands.field = new FakeHands.Field("");
        hands.screen = "chat";
        hands.overlay = true;
        CompletableFuture<RunReport> result = submit(HOLDER, 0, new ActStep.ProxyCommand("/server survival"));
        ticks(5);
        assertEquals(List.of("send /server survival", "give back"), hands.events);
        assertEquals("", hands.field.value);
        assertEquals(new ActStepResult("proxy_command", null, null, null, null, null), done(result).results().getFirst());
        assertEquals(1, done(result).results().size());
    }

    @Test
    void doesNotSendAProxyCommandThatIsRefusedOnTheTickItWouldBeSent() {
        CompletableFuture<RunReport> result = start(new ActStep.ProxyCommand("server survival"));
        guard = new Refusal(ClientError.COMMAND_NOT_LISTED, "no longer listed");
        ticks(3);
        assertEquals("command_not_listed", refusal(result).code());
        assertEquals(List.of("give back"), hands.events);
    }

    @Test
    void doesNotSendAProxyCommandAfterEscOrALateRelease() {
        CompletableFuture<RunReport> stopped = start(new ActStep.ProxyCommand("server survival"));
        assertTrue(runner.escape(() -> { }));
        ticks(3);
        assertEquals("cancelled", refusal(stopped).code());
        nanos.addAndGet(TimeUnit.SECONDS.toNanos(60));
        CompletableFuture<RunReport> released = submit(OTHER, 0, new ActStep.ProxyCommand("server survival"));
        runner.tick();
        runner.release(OTHER);
        ticks(3);
        assertEquals("cancelled", refusal(released).code());
        assertEquals(List.of("give back", "give back"), hands.events);
    }

    @Test
    void letsGoOfKeysTheRequestLeftDown() {
        CompletableFuture<RunReport> result = start(down(SHIFT), down(W), new ActStep.Wait(1));
        ticks(2);
        done(result);
        assertEquals(List.of("-" + W + " 1", "-" + SHIFT + " 0", "give back"), hands.events.subList(2, 5));
    }

    @Test
    void letsGoOfEveryKeyWhenAStepFails() {
        hands.failOn = "move";
        CompletableFuture<RunReport> result = start(down(SHIFT), down(CLICK), new ActStep.Move(1, 1));
        runner.tick();
        RunReport report = result.join();
        assertInstanceOf(IllegalStateException.class, report.failure());
        assertEquals("at step 2 (move)", report.position());
        assertEquals(2, report.results().size());
        assertEquals(List.of("-" + CLICK + " 1", "-" + SHIFT + " 0", "give back"), hands.events.subList(2, 5));
        assertFalse(runner.held());
        assertFalse(hands.taken);
    }

    @Test
    void letsGoOfTheOtherKeysWhenOneReleaseFails() {
        hands.failOn = "-" + CLICK;
        CompletableFuture<RunReport> result = start(down(SHIFT), down(CLICK));
        runner.tick();
        assertInstanceOf(IllegalStateException.class, result.join().failure());
        assertEquals(List.of("-" + SHIFT + " 0", "give back"), hands.events.subList(2, 4));
        assertFalse(runner.held());
        assertFalse(hands.taken);
    }

    @Test
    void letsGoOfEveryKeyWhenTheCallerGivesUp() {
        CompletableFuture<RunReport> result = start(down(W), new ActStep.Wait(100), up(W));
        runner.tick();
        result.cancel(false);
        runner.frame();
        assertEquals("-" + W + " 0", hands.pressed().getLast());
        assertFalse(runner.held());
    }

    @Test
    void pressesNothingWhenOneNameIsUnknown() {
        CompletableFuture<RunReport> result = run(down(W), down("key.keyboard.nope"));
        assertEquals("bad_request", refusal(result).code());
        assertEquals(0, result.join().results().size());
        assertTrue(hands.pressed().isEmpty());
    }

    @Test
    void looksUpTheKeyOfAnActionWhenItsStepStarts() {
        CompletableFuture<RunReport> unbound = run(down(W), press("key.unbound", 1, null, null));
        assertEquals("input_ignored", refusal(unbound).code());
        assertEquals(1, unbound.join().results().size());
        assertEquals("at step 1 (press)", unbound.join().position());
        assertEquals(List.of("+" + W + " 0", "-" + W + " 0"), hands.pressed());

        hands.events.clear();
        CompletableFuture<RunReport> twice = run(down("key.attack"),
                new ActStep.Press(CLICK, 1, List.of("shift"), null, null));
        assertEquals("input_ignored", refusal(twice).code());
        assertEquals(1, twice.join().results().size());
        assertEquals(List.of("+" + CLICK + " 0", "-" + CLICK + " 0"), hands.pressed());

        hands.events.clear();
        CompletableFuture<RunReport> rebound = start(down("key.attack"), new ActStep.Wait(1), up("key.attack"));
        runner.tick();
        hands.actions.put("key.attack", W);
        runner.tick();
        assertEquals("input_ignored", refusal(rebound).code());
        assertEquals(2, rebound.join().results().size());
        assertEquals(List.of("+" + CLICK + " 0", "-" + CLICK + " 0"), hands.pressed());
    }

    @Test
    void anOverlayThatAppearsWhileAKeyIsHeldFailsTheStep() {
        hands.blocks.put(BLOCK, "stone");
        hands.screen = "chat";
        for (ActStep held : List.of(press(W, 10, null, null),
                press(W, 10, ActStep.CLOSED, ActExpect.ofScreenOpen(true)), new ActStep.Wait(10))) {
            hands.events.clear();
            CompletableFuture<RunReport> result = start(down(SHIFT), held);
            ticks(3);
            assertFalse(result.isDone());
            hands.overlay = true;
            runner.tick();
            assertEquals("input_ignored", refusal(result).code(), held.type());
            assertEquals(1, result.join().results().size());
            assertEquals("-" + SHIFT + " 0", hands.pressed().getLast());
            hands.overlay = false;
        }
        hands.screen = null;
        CompletableFuture<RunReport> breaking = start(breaking(600));
        ticks(3);
        hands.overlay = true;
        runner.tick();
        assertEquals("input_ignored", refusal(breaking).code());

        CompletableFuture<RunReport> waiting = start(new ActStep.Wait(2));
        ticks(3);
        done(waiting);
    }

    @Test
    void aStepThatOpensSomethingOutsideTheGameFails() {
        hands.opensOn = "+" + CLICK;
        CompletableFuture<RunReport> pressed = run(down(SHIFT), press(CLICK, 5, null, null));
        assertEquals("input_ignored", refusal(pressed).code());
        assertEquals(1, pressed.join().results().size());
        assertEquals("-" + SHIFT + " 0", hands.pressed().getLast());

        hands.opened = null;
        hands.opensOn = "-" + W;
        CompletableFuture<RunReport> last = run(down(W));
        assertEquals("input_ignored", refusal(last).code());
        assertFalse(hands.taken);
    }

    @Test
    void takesOneRequestAtATime() {
        start(new ActStep.Wait(1));
        assertEquals("busy", assertThrows(Refusal.class, () -> submit(OTHER, 0, new ActStep.Wait(1))).code());
        assertEquals("busy", assertThrows(Refusal.class, () -> submit(HOLDER, 0, new ActStep.Wait(1))).code());
        ticks(2);
        assertFalse(submit(OTHER, 0, new ActStep.Wait(1)).isDone());
    }

    @Test
    void keepsTheControlsForAsLongAsAskedAfterTheLastStep() {
        submit(HOLDER, 2_000, new ActStep.Wait(1));
        ticks(3);
        assertFalse(hands.taken);
        assertTrue(runner.held());
        Refusal busy = assertThrows(Refusal.class, () -> submit(OTHER, 0, new ActStep.Wait(1)));
        assertEquals("Another caller holds the controls for up to 2 more seconds.", busy.getMessage());
        nanos.addAndGet(TimeUnit.SECONDS.toNanos(2));
        assertFalse(runner.held());
        assertFalse(submit(OTHER, 0, new ActStep.Wait(1)).isDone());
    }

    @Test
    void waitsForTheServerAndForTheWorldBeforeTheFirstStep() {
        CompletableFuture<Boolean> sync = new CompletableFuture<>();
        hands.ready = false;
        CompletableFuture<RunReport> result = runner.submit(new InputOrder(HOLDER, 0, nanos.get(),
                List.of(press(W, 1, null, null)), null, null, () -> null, () -> null, () -> sync));
        ticks(3);
        assertFalse(hands.taken);
        sync.complete(true);
        ticks(3);
        assertFalse(hands.taken);
        hands.ready = true;
        ticks(3);
        assertEquals(1, done(result).ticks());
        assertTrue(result.join().synced());
    }

    @Test
    void startsAnywayWhenTheServerDoesNotAnswer() {
        CompletableFuture<RunReport> result = runner.submit(new InputOrder(HOLDER, 0, nanos.get(),
                List.of(press(W, 1, null, null)), null, null, () -> null,
                () -> null, () -> CompletableFuture.completedFuture(false)));
        ticks(3);
        assertFalse(done(result).synced());
    }

    @Test
    void looksAgainEveryTickAndEveryFrameWhetherItMayGoOn() {
        for (ClientError error : List.of(ClientError.SERVER_NOT_ALLOWED, ClientError.CONTROL_DISABLED,
                ClientError.CANCELLED, ClientError.NOT_RENDERING)) {
            for (Runnable next : List.<Runnable>of(runner::tick, runner::frame)) {
                hands.events.clear();
                guard = null;
                CompletableFuture<RunReport> result = start(down(W), new ActStep.Wait(100), down(CLICK));
                ticks(5);
                guard = new Refusal(error, "not any more");
                next.run();
                assertEquals(error.wire(), refusal(result).code());
                assertEquals(1, result.join().results().size());
                assertEquals(List.of("+" + W + " 0", "-" + W + " 0"), hands.pressed());
            }
        }
    }

    @Test
    void finishesTheClickThatEndsTheTimeForItsStepsAndStartsNoOther() {
        Refusal[] over = new Refusal[1];
        CompletableFuture<RunReport> result = until(over, new ActStep.Widget("Proceed", null), down(W));
        ticks(3);
        hands.frames++;
        ticks(1);
        assertEquals(1, hands.pressed().size());
        over[0] = new Refusal(ClientError.CANCELLED, "in the world now");
        ticks(1);
        assertEquals("cancelled", refusal(result).code());
        assertEquals(1, result.join().results().size());
        assertEquals(List.of("+" + CLICK + " 0", "-" + CLICK + " 0"), hands.pressed());
        assertFalse(hands.taken);
    }

    @Test
    void letsGoOfALongPressWhenItsTimeIsOverAndCountsIt() {
        Refusal[] over = new Refusal[1];
        CompletableFuture<RunReport> result = until(over, press(W, 1000, null, null), new ActStep.Wait(3));
        ticks(5);
        assertEquals(List.of("+" + W + " 0"), hands.pressed());
        over[0] = new Refusal(ClientError.CANCELLED, "in the world now");
        ticks(1);
        assertEquals(List.of("+" + W + " 0", "-" + W + " 0"), hands.pressed());
        ticks(5);
        assertEquals(2, done(result).results().size());
    }

    @Test
    void doesNotPressWhatWasOnlyAimedAtWhenItsTimeIsOver() {
        Refusal[] over = new Refusal[1];
        CompletableFuture<RunReport> result = until(over, new ActStep.Widget("Proceed", null));
        ticks(2);
        over[0] = new Refusal(ClientError.CANCELLED, "in the world now");
        hands.frames++;
        ticks(1);
        assertEquals("cancelled", refusal(result).code());
        assertEquals(List.of(), result.join().results());
        assertEquals(List.of(), hands.pressed());
    }

    @Test
    void pressesNothingWhenItMayNotStart() {
        guard = new Refusal(ClientError.NOT_RENDERING, "minimized");
        CompletableFuture<RunReport> result = submit(HOLDER, 0, down(W));
        ticks(2);
        assertEquals("not_rendering", refusal(result).code());
        assertEquals(0, result.join().ticks());
        assertEquals(List.of(), hands.events);
    }

    @Test
    void endsNinetySecondsAfterTheRequestArrived() {
        CompletableFuture<RunReport> running = start(down(W), new ActStep.Wait(1200));
        runner.tick();
        nanos.addAndGet(TimeUnit.SECONDS.toNanos(90) - 1);
        runner.tick();
        assertFalse(running.isDone());
        nanos.incrementAndGet();
        runner.frame();
        assertEquals("timeout", refusal(running).code());
        assertEquals("-" + W + " 0", hands.pressed().getLast());

        CompletableFuture<RunReport> waiting = runner.submit(new InputOrder(HOLDER, 0, nanos.get(),
                List.of(down(W)), null, null, () -> null, () -> null, CompletableFuture::new));
        ticks(3);
        nanos.addAndGet(TimeUnit.SECONDS.toNanos(90));
        runner.tick();
        assertEquals("timeout", refusal(waiting).code());
    }

    @Test
    void releaseStopsTheRunLetsGoAndEndsTheHolder() {
        CompletableFuture<RunReport> result = submit(HOLDER, 60_000, down(W), new ActStep.Wait(100));
        ticks(4);
        CompletableFuture<?> released = runner.release(HOLDER);
        assertFalse(released.isDone());
        runner.frame();
        assertTrue(released.isDone());
        assertEquals("cancelled", refusal(result).code());
        assertEquals("-" + W + " 0", hands.pressed().getLast());
        assertFalse(runner.held());
        assertEquals("cancelled", assertThrows(Refusal.class, () -> submit(HOLDER, 0, down(W))).code());
        assertFalse(submit(OTHER, 0, down(W)).isDone());
        assertTrue(runner.release(HOLDER).isDone());
        assertTrue(runner.held());
    }

    @Test
    void escapeStopsARunAndAlsoAHeldControl() {
        assertFalse(runner.escape(() -> { }));
        CompletableFuture<RunReport> result = submit(HOLDER, 60_000, down(W), new ActStep.Wait(100));
        ticks(4);
        assertTrue(runner.escape(() -> { }));
        runner.tick();
        assertEquals("cancelled", refusal(result).code());
        assertTrue(refusal(result).getMessage().contains("Esc"));
        assertFalse(runner.held());

        nanos.addAndGet(TimeUnit.SECONDS.toNanos(60));
        submit(OTHER, 60_000, new ActStep.Wait(1));
        ticks(3);
        assertTrue(runner.held());
        assertTrue(runner.escape(() -> { }));
        assertFalse(runner.held());
        nanos.addAndGet(TimeUnit.SECONDS.toNanos(60));
        assertFalse(runner.escape(() -> { }));
        assertEquals("cancelled", assertThrows(Refusal.class, () -> submit(OTHER, 0, down(W))).code());
    }

    @Test
    void saysThatThePersonStoppedOnlyAfterItHasStopped() {
        assertFalse(runner.escape(() -> fail("nothing ran")));
        CompletableFuture<RunReport> result = submit(HOLDER, 0, down(W), new ActStep.Wait(100));
        ticks(4);
        IllegalStateException unwritten = new IllegalStateException("no home");
        assertSame(unwritten, assertThrows(IllegalStateException.class, () -> runner.escape(() -> {
            assertEquals("cancelled", assertThrows(Refusal.class, () -> submit(OTHER, 0, down(W))).code());
            throw unwritten;
        })));
        runner.frame();
        assertEquals("cancelled", refusal(result).code());
        assertEquals("-" + W + " 0", hands.pressed().getLast());

        nanos.addAndGet(TimeUnit.SECONDS.toNanos(60));
        CompletableFuture<RunReport> late = submit(OTHER, 0, down(W));
        ticks(2);
        done(late);
        AtomicInteger told = new AtomicInteger();
        assertFalse(runner.escape(told::incrementAndGet));
        assertEquals(1, told.get());
    }

    @Test
    void nobodyActsForAMinuteAfterEscape() {
        CompletableFuture<RunReport> result = submit(HOLDER, 0, down(W), new ActStep.Wait(100));
        ticks(4);
        runner.escape(() -> { });
        runner.frame();
        Refusal stopped = refusal(result);
        assertTrue(stopped.getMessage().contains("60 more seconds"), stopped.getMessage());
        nanos.addAndGet(TimeUnit.SECONDS.toNanos(59));
        Refusal other = assertThrows(Refusal.class, () -> submit(OTHER, 0, down(W)));
        assertEquals("cancelled", other.code());
        assertTrue(other.getMessage().contains("1 more seconds"), other.getMessage());
        assertTrue(other.getMessage().contains("Ask that person"), other.getMessage());
        nanos.addAndGet(TimeUnit.SECONDS.toNanos(1));
        assertFalse(submit(OTHER, 0, down(W)).isDone());
    }

    @Test
    void anEscapeRightAfterARunStopsTheNextOneAndReachesTheGame() {
        CompletableFuture<RunReport> result = submit(HOLDER, 0, down(W));
        ticks(2);
        done(result);
        nanos.addAndGet(TimeUnit.SECONDS.toNanos(5) - 1);
        assertFalse(runner.escape(() -> { }));
        assertEquals("cancelled", assertThrows(Refusal.class, () -> submit(OTHER, 0, down(W))).code());
        nanos.addAndGet(TimeUnit.SECONDS.toNanos(60));
        assertEquals("cancelled", assertThrows(Refusal.class, () -> submit(HOLDER, 0, down(W))).code());
        CompletableFuture<RunReport> next = submit(OTHER, 0, down(W));
        ticks(2);
        done(next);
        nanos.addAndGet(TimeUnit.SECONDS.toNanos(5));
        assertFalse(runner.escape(() -> { }));
        assertFalse(submit(OTHER, 0, down(W)).isDone());
    }

    @Test
    void doesNotPressWhenTheTargetIsAnotherOrTheGameWouldIgnoreIt() {
        ActExpect expect = ActExpect.ofBlock(BLOCK, "up");
        hands.refuseTarget = new Refusal(ClientError.TARGET_MISMATCH, "elsewhere");
        assertEquals("target_mismatch", refusal(run(press("key.use", 1, null, expect))).code());
        assertEquals(expect, hands.expected);
        hands.refuseTarget = null;
        hands.refusePress = new Refusal(ClientError.INPUT_IGNORED, "swinging");
        assertEquals("input_ignored", refusal(run(press("key.attack", 1, null, null))).code());
        assertEquals("input_ignored", refusal(run(down("key.attack"))).code());
        hands.refusePress = null;
        hands.overlay = true;
        for (ActStep step : List.of(press(W, 1, null, null), down(W), new ActStep.Move(1, 1), new ActStep.Scroll(1),
                new ActStep.Text("a"), new ActStep.Slot(1, CLICK, List.of()), new ActStep.Widget("OK", null))) {
            assertEquals("input_ignored", refusal(run(step)).code(), step.type());
        }
        assertEquals(List.of(), hands.pressed());
    }

    @Test
    void breaksABlockUntilTheServerConfirmsIt() {
        hands.at = new ActTarget(BLOCK, "up", null, null, null, null);
        hands.blocks.put(BLOCK, "stone");
        CompletableFuture<RunReport> result = start(breaking(600));
        ticks(20);
        assertEquals(List.of("+" + CLICK + " 0"), hands.pressed());
        hands.blocks.put(BLOCK, "air");
        hands.confirmed = false;
        runner.tick();
        assertEquals(List.of("+" + CLICK + " 0", "-" + CLICK + " 0"), hands.pressed());
        ticks(50);
        assertFalse(result.isDone());
        hands.confirmed = true;
        runner.tick();
        ActStepResult broken = done(result).results().getFirst();
        assertEquals(new ActStepResult("press", hands.at, null, null, null, true), broken);
    }

    @Test
    void aBlockThatStaysTimesOut() {
        hands.blocks.put(BLOCK, "stone");
        CompletableFuture<RunReport> result = start(breaking(10));
        ticks(10);
        assertFalse(result.isDone());
        runner.tick();
        assertEquals("timeout", refusal(result).code());
        assertEquals("-" + CLICK + " 0", hands.pressed().getLast());
    }

    @Test
    void aBlockThatComesBackMayStillBreak() {
        CompletableFuture<RunReport> late = breakAndPutBack();
        ticks(60);
        assertFalse(late.isDone());
        hands.blocks.put(BLOCK, "air");
        runner.tick();
        assertEquals(true, done(late).results().getFirst().verified());

        CompletableFuture<RunReport> refused = breakAndPutBack();
        ticks(InputSteps.CONFIRM_TICKS - 2);
        assertFalse(refused.isDone());
        runner.tick();
        assertEquals("target_mismatch", refusal(refused).code());
    }

    @Test
    void aBlockPutBackBeforeTheNextLookWasRefused() {
        hands.blocks.put(BLOCK, "stone");
        for (int again = 0; again < 2; again++) {
            hands.events.clear();
            CompletableFuture<RunReport> result = start(breaking(10));
            ticks(3);
            hands.breaks(BLOCK, "air");
            hands.blocks.put(BLOCK, "stone");
            assertEquals(List.of("+" + CLICK + " 0"), hands.pressed());
            runner.tick();
            assertEquals(List.of("+" + CLICK + " 0", "-" + CLICK + " 0"), hands.pressed());
            ticks(InputSteps.CONFIRM_TICKS - 1);
            assertFalse(result.isDone());
            runner.tick();
            assertEquals("target_mismatch", refusal(result).code());
            assertTrue(refusal(result).getMessage().contains("put block " + BLOCK + " back"));
        }
    }

    @Test
    void aBlockBrokenInTheLastTickStillCounts() {
        hands.blocks.put(BLOCK, "stone");
        CompletableFuture<RunReport> result = start(breaking(3));
        ticks(3);
        hands.breaks(BLOCK, "air");
        runner.tick();
        assertEquals(true, done(result).results().getFirst().verified());
    }

    @Test
    void breakingAnotherBlockDoesNotCount() {
        hands.blocks.put(BLOCK, "stone");
        CompletableFuture<RunReport> result = start(breaking(10));
        ticks(3);
        hands.breaks("0 152 2", "air");
        ticks(3);
        assertEquals(List.of("+" + CLICK + " 0"), hands.pressed());
        ticks(5);
        assertEquals("timeout", refusal(result).code());
    }

    @Test
    void aBreakTheServerNeverAnswersTimesOut() {
        hands.confirmed = false;
        CompletableFuture<RunReport> result = breakAndPutBack();
        hands.blocks.put(BLOCK, "air");
        ticks(InputSteps.CONFIRM_TICKS - 1);
        assertEquals("timeout", refusal(result).code());
    }

    private CompletableFuture<RunReport> breakAndPutBack() {
        hands.blocks.put(BLOCK, "stone");
        CompletableFuture<RunReport> result = start(breaking(600));
        ticks(3);
        hands.blocks.put(BLOCK, "air");
        boolean confirmed = hands.confirmed;
        hands.confirmed = false;
        runner.tick();
        hands.confirmed = confirmed;
        hands.blocks.put(BLOCK, "stone");
        runner.tick();
        return result;
    }

    @Test
    void aScreenThatOpensEndsTheBreaking() {
        hands.blocks.put(BLOCK, "stone");
        CompletableFuture<RunReport> result = start(breaking(600));
        ticks(3);
        hands.screen = "shop";
        hands.title = "Shop";
        runner.tick();
        assertEquals("target_mismatch", refusal(result).code());
        assertTrue(refusal(result).getMessage().contains("Shop"));
    }

    @Test
    void closingEndsWhenThatVeryScreenIsGone() {
        hands.screen = "chat";
        hands.title = "Chat";
        ActStep close = press("key.keyboard.enter", 5, ActStep.CLOSED, ActExpect.ofScreenOpen(true));
        CompletableFuture<RunReport> result = start(close);
        ticks(3);
        assertFalse(result.isDone());
        hands.screen = "shop";
        hands.title = "Shop";
        runner.tick();
        ActStepResult closed = done(result).results().getFirst();
        assertEquals(true, closed.verified());
        assertEquals("Shop", closed.screen());

        CompletableFuture<RunReport> stuck = start(close);
        ticks(6);
        assertEquals("input_ignored", refusal(stuck).code());
        assertEquals("-key.keyboard.enter 0", hands.pressed().getLast());
    }

    @Test
    void checksThatTheFieldTookTheWholeText() {
        hands.field = new FakeHands.Field("say old");
        hands.field.mark = 4;
        CompletableFuture<RunReport> replaced = run(new ActStep.Text("new \uD83D\uDE00"));
        assertEquals("say new \uD83D\uDE00", hands.field.value);
        assertEquals(true, done(replaced).results().getFirst().verified());

        hands.field = new FakeHands.Field("");
        hands.field.longest = 3;
        assertEquals("input_ignored", refusal(run(new ActStep.Text("four"))).code());

        hands.field = null;
        hands.events.clear();
        assertEquals("input_ignored", refusal(run(new ActStep.Text("lost"))).code());
        assertEquals(List.of("give back"), hands.events);
    }

    @Test
    void saysWhenATextCannotBeChecked() {
        hands.unreadable = true;
        CompletableFuture<RunReport> result = run(new ActStep.Text("abc"));
        assertEquals(false, done(result).results().getFirst().verified());
        assertEquals(3, hands.events.stream().filter(event -> event.startsWith("char")).count());
    }

    @Test
    void clicksASlotOnlyAfterTheGameDrewTheCursorThere() {
        CompletableFuture<RunReport> result = start(new ActStep.Slot(13, CLICK, List.of("shift")));
        ticks(3);
        assertEquals(List.of("point at slot 13"), hands.events);
        hands.frames++;
        ticks(2);
        assertEquals(List.of("point at slot 13", "+" + SHIFT + " 1", "+" + CLICK + " 1", "clicked slot 13",
                "-" + CLICK + " 1", "-" + SHIFT + " 0", "give back"), hands.events);
        assertEquals(new ActTarget(null, null, null, null, 13, null), done(result).results().getFirst().at());

        hands.events.clear();
        hands.refuseSlot = new Refusal(ClientError.TARGET_MISMATCH, "covered");
        CompletableFuture<RunReport> covered = start(new ActStep.Slot(13, CLICK, List.of()));
        runner.tick();
        hands.frames++;
        runner.tick();
        assertEquals("target_mismatch", refusal(covered).code());
        assertEquals(List.of(), hands.pressed());
    }

    @Test
    void failsWhenTheClickOnASlotGotLost() {
        hands.refuseSlotClick = new Refusal(ClientError.TARGET_MISMATCH, "taken by something else");
        assertEquals("target_mismatch", refusal(clickedSlot()).code());
        assertEquals(List.of("+" + CLICK + " 0", "-" + CLICK + " 0"), hands.pressed());

        hands.events.clear();
        hands.refuseSlotClick = null;
        hands.refuseRelease = new Refusal(ClientError.TARGET_MISMATCH, "another screen");
        CompletableFuture<RunReport> late = clickedSlot();
        assertFalse(late.isDone());
        assertEquals(List.of("+" + CLICK + " 0"), hands.pressed());
        runner.tick();
        assertEquals("target_mismatch", refusal(late).code());
        assertEquals(0, late.join().results().size());
        assertEquals(List.of("+" + CLICK + " 0", "-" + CLICK + " 0"), hands.pressed());
    }

    @Test
    void failsWhenAnItemCannotBePutDownWhereItWasAimed() {
        for (ActStep[] steps : new ActStep[][] {{new ActStep.Wait(1), press(CLICK, 2, null, null)},
                {down(CLICK), new ActStep.Wait(2), up(CLICK)}}) {
            hands.events.clear();
            hands.refuseRelease = null;
            CompletableFuture<RunReport> result = start(steps);
            ticks(2);
            hands.refuseRelease = new Refusal(ClientError.TARGET_MISMATCH, "another screen");
            ticks(2);
            assertEquals("target_mismatch", refusal(result).code());
            assertEquals(steps.length - 1, result.join().results().size());
            assertEquals(List.of("+" + CLICK + " 0", "-" + CLICK + " 0"), hands.pressed());
        }
    }

    private CompletableFuture<RunReport> clickedSlot() {
        CompletableFuture<RunReport> result = start(new ActStep.Slot(13, CLICK, List.of()));
        runner.tick();
        hands.frames++;
        runner.tick();
        return result;
    }

    @Test
    void aSlotAfterASlotWaitsForTheServerAndTwoTicks() {
        CompletableFuture<RunReport> result = startAnswered(slot(11), slot(15));
        assertEquals(List.of("point at slot 11"), hands.events);
        hands.frames++;
        runner.tick();
        assertEquals(1, pings.size());
        runner.tick();
        assertEquals(List.of("+" + CLICK + " 0", "-" + CLICK + " 0"), hands.pressed());
        assertEquals(2, pings.size());
        assertSecondSlotWaits(result);
    }

    @Test
    void aSlotAlsoWaitsForTheClickOfAnEarlierRequest() {
        CompletableFuture<RunReport> first = startAnswered(slot(11));
        hands.frames++;
        ticks(2);
        done(first);
        assertEquals(2, pings.size());
        CompletableFuture<RunReport> second = runner.submit(answered(slot(15)));
        runner.tick();
        pings.getLast().complete(true);
        assertSecondSlotWaits(second);

        startAnswered(slot(16));
        assertFalse(hands.events.contains("point at slot 16"));
        runner.release(HOLDER);
        runner.frame();
        pings.get(3).complete(true);
        ticks(SlotPause.TICKS);
        runner.submit(answered(OTHER, slot(17)));
        runner.tick();
        pings.getLast().complete(true);
        ticks(2);
        assertEquals("point at slot 17", hands.events.getLast());
    }

    private void assertSecondSlotWaits(CompletableFuture<RunReport> result) {
        ticks(30);
        assertFalse(hands.events.contains("point at slot 15"));
        pings.get(1).complete(true);
        ticks(SlotPause.TICKS - 1);
        assertFalse(hands.events.contains("point at slot 15"));
        runner.tick();
        assertEquals("point at slot 15", hands.events.getLast());
        assertEquals(2, hands.pressed().size());
        hands.frames++;
        ticks(2);
        assertEquals(4, hands.pressed().size());
        done(result);
    }

    @Test
    void aSlotGoesOnWhenTheServerDoesNotAnswerForTheClickBefore() {
        for (Consumer<CompletableFuture<Boolean>> end : List.<Consumer<CompletableFuture<Boolean>>>of(
                ping -> ping.complete(false),
                ping -> ping.completeExceptionally(new Refusal(ClientError.SERVER_NOT_ALLOWED, "left")))) {
            runner = new InputRunner(hands, nanos::get);
            pings.clear();
            hands.events.clear();
            CompletableFuture<RunReport> result = startAnswered(slot(11), slot(15));
            hands.frames++;
            ticks(20);
            assertFalse(hands.events.contains("point at slot 15"));
            end.accept(pings.get(1));
            runner.tick();
            assertEquals("point at slot 15", hands.events.getLast());
            hands.frames++;
            ticks(2);
            assertEquals(4, hands.pressed().size());
            done(result);
        }
    }

    @Test
    void aClickThatWasCutShortIsWaitedForToo() {
        startAnswered(slot(11));
        hands.frames++;
        runner.tick();
        assertEquals(1, pings.size());
        runner.release(HOLDER);
        runner.frame();
        assertEquals(List.of("+" + CLICK + " 0", "-" + CLICK + " 0"), hands.pressed());
        assertEquals(2, pings.size());
    }

    private CompletableFuture<RunReport> startAnswered(ActStep... steps) {
        CompletableFuture<RunReport> result = runner.submit(answered(steps));
        runner.tick();
        pings.getLast().complete(true);
        ticks(2);
        return result;
    }

    private InputOrder answered(ActStep... steps) {
        return answered(HOLDER, steps);
    }

    private InputOrder answered(String holder, ActStep... steps) {
        return new InputOrder(holder, 0, nanos.get(), List.of(steps), null, null, () -> guard, () -> null, () -> {
            pings.add(new CompletableFuture<>());
            return pings.getLast();
        });
    }

    private static ActStep slot(int number) {
        return new ActStep.Slot(number, CLICK, List.of());
    }

    @Test
    void doesNotDoubleClickASlotByAccident() {
        hands.clickedJustNow = "13 " + CLICK;
        CompletableFuture<RunReport> result = start(new ActStep.Slot(13, CLICK, List.of()));
        runner.tick();
        hands.frames++;
        ticks(4);
        assertEquals(List.of(), hands.pressed());
        hands.clickedJustNow = null;
        ticks(2);
        assertEquals(List.of("+" + CLICK + " 0", "-" + CLICK + " 0"), hands.pressed());
        done(result);
    }

    @Test
    void doesNotDoubleClickAWidgetByAccident() {
        hands.clickedJustNow = CLICK;
        CompletableFuture<RunReport> result = start(new ActStep.Widget("Name", null));
        runner.tick();
        hands.frames++;
        ticks(4);
        assertEquals(List.of(), hands.pressed());
        hands.clickedJustNow = null;
        ticks(2);
        assertEquals(List.of("+" + CLICK + " 0", "-" + CLICK + " 0"), hands.pressed());
        done(result);
    }

    @Test
    void clicksAWidgetWithTheLeftButton() {
        CompletableFuture<RunReport> result = start(new ActStep.Widget("OK", 1));
        runner.tick();
        hands.frames++;
        ticks(2);
        assertEquals(List.of("point at OK 1", "over OK", "+" + CLICK + " 0", "-" + CLICK + " 0", "give back"),
                hands.events);
        assertEquals("OK", done(result).results().getFirst().at().widget());
    }

    @Test
    void aLookEndsOnlyAfterTheServerWasTold() {
        hands.lookSent = false;
        hands.at = new ActTarget(BLOCK, "up", null, null, null, null);
        CompletableFuture<RunReport> result = start(new ActStep.LookBlock(BLOCK, null), press("key.use", 1, null, null));
        ticks(4);
        assertEquals(List.of("look at " + BLOCK + " null"), hands.events);
        hands.lookSent = true;
        ticks(2);
        assertEquals(List.of("+key.mouse.right 0", "-key.mouse.right 0"), hands.pressed());
        assertEquals(new ActStepResult("look_block", hands.at, null, 90F, 45F, null),
                done(result).results().getFirst());
    }

    @Test
    void remembersTheEntityItLookedAt() {
        CompletableFuture<RunReport> result = start(new ActStep.LookEntity(1, 2, 3, 2, null),
                new ActStep.Look(1, 2, 3), press("key.use", 1, null, ActExpect.lookedEntity()));
        ticks(4);
        done(result);
        assertEquals("the entity", hands.looked);
        assertNull(result.join().results().getFirst().at());
    }

    private CompletableFuture<RunReport> start(ActStep... steps) {
        CompletableFuture<RunReport> result = submit(HOLDER, 0, steps);
        runner.tick();
        assertTrue(hands.taken);
        assertFalse(result.isDone());
        return result;
    }

    private CompletableFuture<RunReport> run(ActStep... steps) {
        CompletableFuture<RunReport> result = submit(HOLDER, 0, steps);
        ticks(2);
        return result;
    }

    private CompletableFuture<RunReport> until(Refusal[] over, ActStep... steps) {
        return runner.submit(new InputOrder(HOLDER, 0, nanos.get(), List.of(steps), null, null,
                () -> null, () -> over[0], null));
    }

    private CompletableFuture<RunReport> submit(String holder, int holdMillis, ActStep... steps) {
        return runner.submit(order(holder, holdMillis, steps));
    }

    private InputOrder order(String holder, int holdMillis, ActStep... steps) {
        return new InputOrder(holder, holdMillis, nanos.get(), List.of(steps), null, null, () -> guard, () -> null, null);
    }

    private void ticks(int count) {
        for (int tick = 0; tick < count; tick++) {
            runner.tick();
        }
    }

    private static RunReport done(CompletableFuture<RunReport> result) {
        assertTrue(result.isDone());
        assertNull(result.join().failure());
        return result.join();
    }

    private static Refusal refusal(CompletableFuture<RunReport> result) {
        assertTrue(result.isDone());
        return assertInstanceOf(Refusal.class, result.join().failure());
    }

    private static ActStep down(String key) {
        return new ActStep.Down(key);
    }

    private static ActStep up(String key) {
        return new ActStep.Up(key);
    }

    private static ActStep press(String key, int ticks, String until, ActExpect expect) {
        return new ActStep.Press(key, ticks, List.of(), until, expect);
    }

    private static ActStep breaking(int ticks) {
        return press("key.attack", ticks, ActStep.BROKEN, ActExpect.ofBlock(BLOCK, null));
    }
}
