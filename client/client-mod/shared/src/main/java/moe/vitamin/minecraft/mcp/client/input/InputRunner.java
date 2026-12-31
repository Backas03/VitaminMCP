package moe.vitamin.minecraft.mcp.client.input;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;
import moe.vitamin.minecraft.mcp.client.control.Refusal;
import moe.vitamin.minecraft.mcp.contract.client.ActRequest;
import moe.vitamin.minecraft.mcp.contract.client.ActStep;
import moe.vitamin.minecraft.mcp.contract.client.ActStepResult;
import moe.vitamin.minecraft.mcp.contract.client.ClientError;

public final class InputRunner {

    private static final int LIMIT_SECONDS = ActRequest.MAX_MILLIS / 1000;

    private final Hands hands;
    private final LongSupplier nanos;
    private final Lease lease;
    private final SlotPause pause = new SlotPause();

    private Run current;
    private Hold holding;

    public InputRunner(Hands hands, LongSupplier nanos) {
        this.hands = hands;
        this.nanos = nanos;
        this.lease = new Lease(nanos);
    }

    public synchronized CompletableFuture<RunReport> submit(InputOrder order) {
        lease.take(order.holder(), order.arrivedAt() + TimeUnit.SECONDS.toNanos(LIMIT_SECONDS));
        current = new Run(order);
        return current.result;
    }

    public synchronized Hold hold(String holder, int holdMillis, long latestEnd) {
        lease.take(holder, latestEnd);
        holding = new Hold(holdMillis);
        return holding;
    }

    public synchronized CompletableFuture<?> release(String holder) {
        if (!lease.end(holder)) {
            return CompletableFuture.completedFuture(null);
        }
        Refusal letGo = new Refusal(ClientError.CANCELLED, "The caller let go of the controls.");
        if (holding != null) {
            holding.stop = holding.stop == null ? letGo : holding.stop;
            return holding.over;
        }
        if (current.stop == null) {
            current.stop = letGo;
        }
        return current.result;
    }

    public boolean escape(Runnable stopped) {
        boolean held;
        boolean stops;
        synchronized (this) {
            held = held();
            stops = lease.stop();
            if (stops && current != null) {
                current.stop = lease.stopped();
            }
            if (stops && holding != null) {
                holding.stop = lease.stopped();
            }
        }
        if (stops) {
            stopped.run();
        }
        return held;
    }

    public synchronized Refusal stopped() {
        return lease.stopped();
    }

    public synchronized boolean held() {
        return lease.holder() != null;
    }

    public synchronized boolean running() {
        return current != null || holding != null;
    }

    private synchronized Run current() {
        return current;
    }

    public void frame() {
        advance(false);
    }

    public void tick() {
        pause.tick();
        advance(true);
    }

    private void advance(boolean tick) {
        Run run = current();
        if (run == null) {
            return;
        }
        Throwable failure;
        try {
            failure = run.stopped();
            if (failure == null && !run.result.isDone() && !(tick && run.finished())) {
                return;
            }
        } catch (CompletionException wrapped) {
            failure = wrapped.getCause();
        } catch (RuntimeException | LinkageError thrown) {
            failure = thrown;
        }
        failure = run.letGo(failure);
        RunReport report = run.report(failure);
        synchronized (this) {
            lease.ran(run.order.holdMillis());
            current = null;
        }
        run.result.complete(report);
    }

    public final class Hold {
        private final int holdMillis;
        private final CompletableFuture<Void> over = new CompletableFuture<>();
        private volatile Refusal stop;

        private Hold(int holdMillis) {
            this.holdMillis = holdMillis;
        }

        public Refusal stopped() {
            return stop;
        }

        public void end() {
            synchronized (InputRunner.this) {
                lease.ran(holdMillis);
                holding = null;
            }
            over.complete(null);
        }
    }

    private final class Run {
        private final InputOrder order;
        private final CompletableFuture<RunReport> result = new CompletableFuture<>();
        private final List<ActStepResult> results = new ArrayList<>();
        private volatile Refusal stop;
        private CompletableFuture<Boolean> sync;
        private boolean synced;
        private InputSteps steps;
        private InputSteps.Action action;

        private Run(InputOrder order) {
            this.order = order;
        }

        private Refusal stopped() {
            if (stop != null) {
                return stop;
            }
            if (nanos.getAsLong() - order.arrivedAt() >= TimeUnit.SECONDS.toNanos(LIMIT_SECONDS)) {
                return new Refusal(ClientError.TIMEOUT,
                        "The steps did not finish within " + LIMIT_SECONDS + " seconds. The game was " + position()
                                + ".");
            }
            return order.guard().get();
        }

        private boolean finished() {
            if (steps == null) {
                if (caughtUp()) {
                    InputSteps started = new InputSteps(hands, order, pause);
                    steps = started;
                    hands.take(order.holder());
                }
                return false;
            }
            steps.tick();
            while (results.size() < order.steps().size()) {
                ActStep step = order.steps().get(results.size());
                Refusal late = step instanceof ActStep.Wait ? null : order.timeIsOver().get();
                if (late != null && (action == null || !steps.pressing())) {
                    throw late;
                }
                if (action == null) {
                    action = steps.start(step);
                }
                boolean over = late != null || action.advance();
                if (late != null) {
                    steps.releaseAll();
                }
                hands.requireNothingOpened();
                if (!over) {
                    return false;
                }
                results.add(action.result());
                action = null;
            }
            return true;
        }

        private boolean caughtUp() {
            if (order.sync() == null) {
                return true;
            }
            if (sync == null) {
                sync = order.sync().get();
            }
            if (!sync.isDone()) {
                return false;
            }
            synced = sync.join();
            return hands.ready();
        }

        private Throwable letGo(Throwable failure) {
            if (steps == null) {
                return failure;
            }
            Throwable first = failure;
            for (Runnable last : List.<Runnable>of(
                    steps::releaseAll, hands::requireNothingOpened, hands::giveBack)) {
                try {
                    last.run();
                } catch (RuntimeException | LinkageError thrown) {
                    first = first == null ? thrown : first;
                }
            }
            return first;
        }

        private RunReport report(Throwable failure) {
            return new RunReport(
                    steps == null ? 0 : steps.ticks(), synced, screen(), List.copyOf(results), position(), failure);
        }

        private String screen() {
            try {
                return hands.screenTitle();
            } catch (RuntimeException | LinkageError brokenScreen) {
                return null;
            }
        }

        private String position() {
            if (steps == null) {
                return "waiting for the server before the first step";
            }
            if (results.size() == order.steps().size()) {
                return "past the last step";
            }
            ActStep step = order.steps().get(results.size());
            return "at step " + results.size() + " (" + step.type() + ")";
        }
    }
}
