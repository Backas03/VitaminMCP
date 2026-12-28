package moe.vitamin.minecraft.mcp.contract.client;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

public record ActRequest(
        String holder,
        int holdMillis,
        long visit,
        boolean joining,
        Integer width,
        Integer height,
        List<ActStep> steps) {

    public static final int MAX_HOLD_MILLIS = 60_000;
    public static final int MAX_STEPS = 200;
    public static final int MAX_TICKS = 1_200;
    public static final int MAX_MILLIS = 90_000;

    public ActRequest {
        requireHolder(holder);
        Objects.requireNonNull(steps, "steps");
        steps = List.copyOf(steps);
        requireHoldMillis(holdMillis);
        if (steps.isEmpty() || steps.size() > MAX_STEPS) {
            throw new IllegalArgumentException(
                    "steps must hold from 1 to " + MAX_STEPS + " steps but held: " + steps.size());
        }
        if (steps.size() > 1 && steps.stream().anyMatch(ActStep.ProxyCommand.class::isInstance)) {
            throw new IllegalArgumentException(
                    ActStep.ProxyCommand.TYPE + " must be the only step of its request.");
        }
        long ticks = steps.stream().mapToLong(ActStep::ticks).sum();
        if (ticks > MAX_TICKS) {
            throw new IllegalArgumentException(
                    "The steps ask for " + ticks + " ticks together. The most is " + MAX_TICKS + ".");
        }
        if (joining && !steps.stream().allMatch(ActRequest::onAScreen)) {
            throw new IllegalArgumentException("While the player is still joining there is only a screen. "
                    + "Only text, move, scroll, widget, wait and a press that expects no block, no entity and no "
                    + "closed screen can be used on it.");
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

    private static boolean onAScreen(ActStep step) {
        return step instanceof ActStep.Press press
                ? press.expect() == null || press.expect().screen() != null
                        || Boolean.TRUE.equals(press.expect().screenOpen())
                : step instanceof ActStep.Text || step instanceof ActStep.Move || step instanceof ActStep.Scroll
                        || step instanceof ActStep.Widget || step instanceof ActStep.Wait;
    }

    static void requireHoldMillis(int holdMillis) {
        if (holdMillis < 0 || holdMillis > MAX_HOLD_MILLIS) {
            throw new IllegalArgumentException(
                    "holdMillis must be from 0 to " + MAX_HOLD_MILLIS + " but was: " + holdMillis);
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
