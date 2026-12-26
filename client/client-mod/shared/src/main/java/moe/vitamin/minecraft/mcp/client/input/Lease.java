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

    private final LongSupplier nanos;
    private final Set<String> ended = new LinkedHashSet<>();

    private String holder;
    private boolean running;
    private long until;

    Lease(LongSupplier nanos) {
        this.nanos = nanos;
    }

    void take(String by, long latestEnd) {
        if (ended.contains(by)) {
            throw new Refusal(ClientError.CANCELLED, "This holder was stopped, by its caller or by the person at the "
                    + "game, so it presses nothing more. Take a new holder only if you are meant to go on.");
        }
        if (holder() != null && (running || !holder.equals(by))) {
            throw new Refusal(ClientError.BUSY, (holder.equals(by)
                    ? "An earlier request of this holder is still running, for up to "
                    : "Another caller holds the controls for up to ") + secondsLeft() + " more seconds.");
        }
        holder = by;
        running = true;
        until = latestEnd;
    }

    void ran(int holdMillis) {
        running = false;
        until = nanos.getAsLong() + TimeUnit.MILLISECONDS.toNanos(holdMillis);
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

    String holder() {
        if (holder != null && !running && nanos.getAsLong() - until >= 0) {
            holder = null;
        }
        return holder;
    }

    private long secondsLeft() {
        long millis = TimeUnit.NANOSECONDS.toMillis(until - nanos.getAsLong());
        return Math.max(1, (millis + 999) / 1000);
    }
}
