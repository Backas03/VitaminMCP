package moe.vitamin.minecraft.mcp.contract.client;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

public record ActRequest(
        String holder, int holdMillis, long visit, Integer width, Integer height, List<ActStep> steps) {

    public static final int MAX_HOLD_MILLIS = 60_000;
    public static final int MAX_STEPS = 200;
    public static final int MAX_TICKS = 1_200;
    public static final int MAX_MILLIS = 90_000;

    public ActRequest {
        requireHolder(holder);
        Objects.requireNonNull(steps, "steps");
        steps = List.copyOf(steps);
        if (holdMillis < 0 || holdMillis > MAX_HOLD_MILLIS) {
            throw new IllegalArgumentException(
                    "holdMillis must be from 0 to " + MAX_HOLD_MILLIS + " but was: " + holdMillis);
        }
        if (steps.isEmpty() || steps.size() > MAX_STEPS) {
            throw new IllegalArgumentException(
                    "steps must hold from 1 to " + MAX_STEPS + " steps but held: " + steps.size());
        }
        long ticks = steps.stream().mapToLong(ActStep::ticks).sum();
        if (ticks > MAX_TICKS) {
            throw new IllegalArgumentException(
                    "The steps ask for " + ticks + " ticks together. The most is " + MAX_TICKS + ".");
        }
        boolean moves = steps.stream().anyMatch(ActStep.Move.class::isInstance);
        if (moves != (width != null) || moves != (height != null)) {
            throw new IllegalArgumentException(
                    "width and height are the size of the picture that a move's x and y were read from. "
                            + "Give both with a move, and neither without one.");
        }
        if (moves && (width < 1 || height < 1)) {
            throw new IllegalArgumentException(
                    "width and height must be positive but were: " + width + "x" + height);
        }
    }

    static void requireHolder(String holder) {
        Objects.requireNonNull(holder, "holder");
        try {
            if (UUID.fromString(holder).toString().equals(holder)) {
                return;
            }
        } catch (IllegalArgumentException malformed) {
            throw new IllegalArgumentException("holder must be a UUID but was: " + holder, malformed);
        }
        throw new IllegalArgumentException("holder must be a UUID in its usual lower-case form but was: " + holder);
    }
}
