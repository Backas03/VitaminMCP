package moe.vitamin.minecraft.mcp.client.input;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;
import moe.vitamin.minecraft.mcp.client.control.Refusal;

public final class InputRunner {

    private final InputSink sink;
    private final AtomicReference<Run> current = new AtomicReference<>();
    private final Set<String> held = new LinkedHashSet<>();

    public InputRunner(InputSink sink) {
        this.sink = sink;
    }

    public CompletableFuture<Integer> submit(InputScript script) {
        Run run = new Run(script);
        if (!current.compareAndSet(null, run)) {
            throw Refusal.conflict("busy", "another input request is still running");
        }
        return run.result;
    }

    public boolean running() {
        return current.get() != null;
    }

    public void tick() {
        Run run = current.get();
        if (run == null) {
            return;
        }
        RuntimeException failure = null;
        try {
            if (!run.result.isDone() && !advance(run)) {
                return;
            }
        } catch (RuntimeException thrown) {
            failure = thrown;
        }
        try {
            releaseAll();
        } catch (RuntimeException thrown) {
            failure = failure == null ? thrown : failure;
        }
        current.set(null);
        if (failure == null) {
            run.result.complete(run.tick);
        } else {
            run.result.completeExceptionally(failure instanceof Refusal
                    ? failure
                    : Refusal.conflict("input_failed", run.position() + ": " + failure));
        }
    }

    private boolean advance(Run run) {
        if (run.next == 0) {
            checkKeys(run.steps);
        } else if (++run.tick < run.resumeAt) {
            return false;
        }
        while (run.next < run.steps.size()) {
            switch (run.steps.get(run.next++)) {
                case InputStep.Down down -> press(down.key());
                case InputStep.Up up -> release(up.key());
                case InputStep.Move move -> sink.cursor(move.x(), move.y());
                case InputStep.Text text -> text.text().codePoints()
                        .forEach(codePoint -> sink.character(codePoint, Modifiers.of(held)));
                case InputStep.Wait wait -> {
                    run.resumeAt = run.tick + wait.ticks();
                    return false;
                }
            }
        }
        return true;
    }

    private void checkKeys(List<InputStep> steps) {
        for (InputStep step : steps) {
            if (step instanceof InputStep.Down down && !sink.knows(down.key())) {
                throw Refusal.badRequest("unknown key: " + down.key());
            }
        }
    }

    private void press(String key) {
        held.add(key);
        sink.key(key, true, Modifiers.of(held));
    }

    private void release(String key) {
        held.remove(key);
        sink.key(key, false, Modifiers.of(held));
    }

    private void releaseAll() {
        RuntimeException failure = null;
        for (String key : new ArrayList<>(held).reversed()) {
            try {
                release(key);
            } catch (RuntimeException thrown) {
                failure = thrown;
            }
        }
        if (failure != null) {
            throw failure;
        }
    }

    private static final class Run {
        private final List<InputStep> steps;
        private final CompletableFuture<Integer> result = new CompletableFuture<>();
        private int next;
        private int tick;
        private int resumeAt;

        private Run(InputScript script) {
            this.steps = script.steps();
        }

        private String position() {
            return next == 0 ? "before the first step" : steps.get(next - 1).toString();
        }
    }
}
