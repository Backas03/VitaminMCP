package moe.vitamin.minecraft.mcp.client.input;

import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;
import moe.vitamin.minecraft.mcp.client.control.Refusal;
import moe.vitamin.minecraft.mcp.contract.client.ClientError;

final class Lease {

    static final int REMEMBERED = 64;

    private static final long STOPPED_NANOS = TimeUnit.SECONDS.toNanos(60);
    private static final long LATE_STOP_NANOS = TimeUnit.SECONDS.toNanos(5);

    private final LongSupplier nanos;
    private final Set<String> ended = new LinkedHashSet<>();

    private String holder;
    private boolean running;
    private long until;
    private String last;
    private long lastEnd;
    private boolean stopped;
    private long stoppedUntil;

    Lease(LongSupplier nanos) {
        this.nanos = nanos;
    }

    void take(String by, long latestEnd) {
        Refusal stop = stopped();
        if (stop != null) {
            throw stop;
        }
        if (ended.contains(by)) {
            throw new Refusal(ClientError.CANCELLED, "These controls were stopped, by the caller or by the person at "
                    + "the game. Ask the person at the game before you go on.");
        }
        if (holder() != null && (running || !holder.equals(by))) {
            throw new Refusal(ClientError.BUSY, (holder.equals(by)
                    ? "An earlier request of this holder is still running, for up to "
                    : "Another caller holds the controls for up to ") + seconds(until) + " more seconds.");
        }
        holder = by;
        running = true;
        until = latestEnd;
    }

    void ran(int holdMillis) {
        running = false;
        last = holder;
        lastEnd = nanos.getAsLong();
        until = lastEnd + TimeUnit.MILLISECONDS.toNanos(holdMillis);
        if (ended.contains(holder)) {
            holder = null;
        }
    }

    boolean end(String by) {
        ended.remove(by);
        ended.add(by);
        if (ended.size() > REMEMBERED) {
            Iterator<String> oldest = ended.iterator();
            oldest.next();
            oldest.remove();
        }
        if (!by.equals(holder)) {
            return false;
        }
        if (!running) {
            holder = null;
        }
        return running;
    }

    boolean stop() {
        String stopping = holder();
        if (stopping == null && last != null && nanos.getAsLong() - lastEnd < LATE_STOP_NANOS) {
            stopping = last;
        }
        if (stopping == null) {
            return false;
        }
        stopped = true;
        stoppedUntil = nanos.getAsLong() + STOPPED_NANOS;
        end(stopping);
        return true;
    }

    Refusal stopped() {
        stopped = stopped && nanos.getAsLong() - stoppedUntil < 0;
        return stopped ? new Refusal(ClientError.CANCELLED, "The person at the game pressed Esc to stop this, and "
                + "nothing is pressed or recorded for " + seconds(stoppedUntil) + " more seconds. Ask that person before "
                + "you go on, also after that time.") : null;
    }

    String holder() {
        if (holder != null && !running && nanos.getAsLong() - until >= 0) {
            holder = null;
        }
        return holder;
    }

    private long seconds(long end) {
        long millis = TimeUnit.NANOSECONDS.toMillis(end - nanos.getAsLong());
        return Math.max(1, (millis + 999) / 1000);
    }
}
