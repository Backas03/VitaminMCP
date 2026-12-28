package moe.vitamin.minecraft.mcp.client.game;

import java.net.InetSocketAddress;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;
import java.util.function.Supplier;
import moe.vitamin.minecraft.mcp.client.access.AllowedServers;
import moe.vitamin.minecraft.mcp.client.access.Place;
import moe.vitamin.minecraft.mcp.client.control.Refusal;
import moe.vitamin.minecraft.mcp.client.input.InputRunner;
import moe.vitamin.minecraft.mcp.contract.client.ClientError;
import moe.vitamin.minecraft.mcp.contract.client.ClientPhase;
import moe.vitamin.minecraft.mcp.contract.client.RejoinRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class Rejoin {

    public interface Way {

        InetSocketAddress lookUp();

        void connect(InetSocketAddress server);

        void abort();
    }

    public interface Game {

        Supplier<Refusal> permission(InetSocketAddress server);

        Refusal controlOff();

        String screen();

        String reason();
    }

    public enum Cause { LOST, KICKED, LEFT, UNREACHED, UNKNOWN }

    public record Trip(Way way, boolean played, Cause cause) {
    }

    public record End(boolean joined, Place place, String screen, String reason) {
    }

    static final int MOST_ATTEMPTS = 5;

    private static final Logger LOGGER = LoggerFactory.getLogger("vitaminmcp-client");
    private static final int PAUSE_SECONDS = 5;

    private final Game game;
    private final LongSupplier nanos;
    private final Executor lookups;

    private Lost lost;
    private boolean left;
    private int attempts;
    private Long pausedUntil;
    private Attempt attempt;

    public Rejoin(Game game, LongSupplier nanos, Executor lookups) {
        this.game = game;
        this.nanos = nanos;
        this.lookups = lookups;
    }

    public synchronized CompletableFuture<End> begin(
            RejoinRequest request, long arrivedAt, Place now, InputRunner input) {
        if (attempt != null) {
            throw new Refusal(ClientError.BUSY, "The game is still joining because of an earlier request. Look at it "
                    + "again, and try again in " + (attempt.end.isDone() ? PAUSE_SECONDS : seconds(attempt.until))
                    + " seconds if it is on no server then.");
        }
        Refusal barred = barred(request, arrivedAt, now);
        if (barred != null) {
            throw barred;
        }
        attempt = new Attempt(request, arrivedAt, lost.way(), input);
        return attempt.end;
    }

    public synchronized void connecting(Way way) {
        if (attempt != null && attempt.connecting && attempt.way == null) {
            attempt.way = way;
            return;
        }
        left = true;
        if (attempt != null) {
            over(cancelled("The game went on to join a server that this request did not ask for. Ask the person at the "
                    + "game before you go on."));
        }
    }

    public synchronized void seen(Place now, Place.ScreenKind screen, boolean inWorld, Trip trip) {
        if (now.phase() == ClientPhase.PLAY && inWorld) {
            lost = null;
            attempts = 0;
            if (attempt != null) {
                over(new End(true, now, game.screen(), null));
            }
        } else if (screen == Place.ScreenKind.DISCONNECTED && trip.cause() != Cause.UNKNOWN) {
            if (trip.played() && (lost == null || lost.visit() != now.visitNumber())) {
                lost = trip.way() == null || now.visit() == null ? null : new Lost(trip.way(), now.visit().remote(),
                        now.visitNumber(), nanos.getAsLong(), trip.cause() == Cause.KICKED);
                left = false;
                attempts = 0;
            }
            if (trip.cause() == Cause.LEFT) {
                left();
            } else if (attempt != null && attempt.way != null) {
                pause();
                over(new End(false, now, game.screen(), game.reason()));
            }
        } else if (screen == Place.ScreenKind.MENU) {
            left();
        }
    }

    private void left() {
        left = true;
        if (attempt != null) {
            over(leftByThePerson());
        }
    }

    public synchronized void escaped() {
        left = true;
    }

    public synchronized void tick(Place now) {
        if (attempt == null || attempt.end.isDone() || attempt.connecting && attempt.way == null) {
            return;
        }
        Refusal stop = attempt.hold.stopped();
        if (stop == null) {
            stop = game.controlOff();
        }
        if (stop != null) {
            abort(stop);
        } else if (nanos.getAsLong() - attempt.until >= 0) {
            attempt.answer(new End(false, now, game.screen(), null));
            if (!attempt.connecting) {
                attempts++;
                pause();
                attempt = null;
            }
        } else if (!attempt.connecting && attempt.lookup.isDone()) {
            try {
                start(now);
            } catch (RuntimeException | LinkageError failure) {
                LOGGER.error("VitaminMCP could not join the server again", failure);
                abort(new Refusal(ClientError.INTERNAL,
                        "The mod failed to join the server again. The game log has the details."));
            }
        }
    }

    public synchronized void personStopped() {
        if (attempt != null && attempt.end.isDone()) {
            abort(null);
        }
    }

    private void start(Place now) {
        Refusal barred = barred(attempt.request, attempt.arrivedAt, now);
        if (barred != null) {
            over(barred);
            return;
        }
        Found found = attempt.lookup.join();
        if (found.server() == null) {
            attempts++;
            pause();
            over(new End(false, now, game.screen(), "The game found no address for the name of the server."));
            return;
        }
        Refusal unlisted = found.refusal().get();
        if (unlisted != null) {
            over(unlisted);
            return;
        }
        if (!found.server().equals(lost.server())) {
            over(new Refusal(ClientError.NOT_PAIRED, "The name of that server leads to another address now, so it may "
                    + "be another server. Ask the person at the game to join it."));
            return;
        }
        attempts++;
        pause();
        attempt.connecting = true;
        lost.way().connect(found.server());
        if (attempt != null && attempt.way == null) {
            throw new IllegalStateException("The game did not start to connect");
        }
    }

    private Refusal barred(RejoinRequest request, long arrivedAt, Place now) {
        if (now.phase() == ClientPhase.PLAY) {
            return Refusal.badRequest("The game is still on a server, so there is none to join again.");
        }
        if (lost == null || lost.visit() != request.visit()
                || !AllowedServers.entryFor(lost.server()).equals(request.address())) {
            return new Refusal(ClientError.NOT_PAIRED, "The game was disconnected from another server than the one this "
                    + "request names, or has been on another one since. Ask the person at the game to join it.");
        }
        if (left || now.phase() != ClientPhase.DISCONNECTED) {
            return leftByThePerson();
        }
        if (lost.kicked() && TimeUnit.MILLISECONDS.toNanos(request.serverUptimeMillis()) >= arrivedAt - lost.at()) {
            return new Refusal(ClientError.NOT_RESTARTED, "The server ended the connection with a message and has not "
                    + "started again since. Ask the person at the game to join it.");
        }
        if (attempts >= MOST_ATTEMPTS) {
            return cancelled("The game tried to join " + MOST_ATTEMPTS + " times and reached no world. Ask the person "
                    + "at the game to join.");
        }
        if (pausedUntil != null && nanos.getAsLong() - pausedUntil < 0) {
            return new Refusal(ClientError.BUSY, "The game tried to join less than " + PAUSE_SECONDS + " seconds ago, "
                    + "and a server may refuse whoever comes back sooner. Try again in " + seconds(pausedUntil)
                    + " seconds.");
        }
        return null;
    }

    private static Refusal leftByThePerson() {
        return cancelled("The game ended the connection itself, its disconnect screen was left, or joining was stopped, "
                + "so only the person at the game joins that server again. Ask them.");
    }

    private static Refusal cancelled(String message) {
        return new Refusal(ClientError.CANCELLED, message);
    }

    private void pause() {
        pausedUntil = nanos.getAsLong() + TimeUnit.SECONDS.toNanos(PAUSE_SECONDS);
    }

    private long seconds(long end) {
        return Math.max(1, (TimeUnit.NANOSECONDS.toMillis(end - nanos.getAsLong()) + 999) / 1000);
    }

    private void over(End end) {
        attempt.answer(end);
        attempt = null;
    }

    private void over(Refusal refusal) {
        attempt.refuse(refusal);
        attempt = null;
    }

    private void abort(Refusal refusal) {
        Way way = attempt.way;
        over(refusal);
        if (way == null) {
            return;
        }
        try {
            way.abort();
        } catch (RuntimeException | LinkageError failure) {
            LOGGER.error("VitaminMCP could not stop joining. Press Cancel in the game to stop it", failure);
        }
    }

    private Found find(Way way) {
        InetSocketAddress server = way.lookUp();
        return new Found(server, server == null ? null : game.permission(server));
    }

    private record Lost(Way way, InetSocketAddress server, long visit, long at, boolean kicked) {
    }

    private record Found(InetSocketAddress server, Supplier<Refusal> refusal) {
    }

    private final class Attempt {
        private final RejoinRequest request;
        private final long arrivedAt;
        private final long until;
        private final InputRunner.Hold hold;
        private final CompletableFuture<Found> lookup;
        private final CompletableFuture<End> end = new CompletableFuture<>();
        private boolean connecting;
        private Way way;

        private Attempt(RejoinRequest request, long arrivedAt, Way back, InputRunner input) {
            this.request = request;
            this.arrivedAt = arrivedAt;
            this.until = arrivedAt + TimeUnit.MILLISECONDS.toNanos(request.timeoutMillis());
            this.hold = input.hold(request.holder(), request.holdMillis(), until);
            this.lookup = CompletableFuture.supplyAsync(() -> find(back), lookups);
        }

        private void answer(End found) {
            if (!end.isDone()) {
                hold.end();
                end.complete(found);
            }
        }

        private void refuse(Refusal refusal) {
            if (!end.isDone()) {
                hold.end();
                end.completeExceptionally(refusal);
            }
        }
    }
}
