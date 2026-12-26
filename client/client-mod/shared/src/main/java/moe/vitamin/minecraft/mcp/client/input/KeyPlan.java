package moe.vitamin.minecraft.mcp.client.input;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.UnaryOperator;
import moe.vitamin.minecraft.mcp.client.control.Refusal;
import moe.vitamin.minecraft.mcp.contract.client.ActStep;

public final class KeyPlan {

    private KeyPlan() {
    }

    public static void check(List<ActStep> steps, UnaryOperator<String> keys, UnaryOperator<String> modifiers) {
        Set<String> held = new HashSet<>();
        for (ActStep step : steps) {
            switch (step) {
                case ActStep.Down down -> press(held, keys.apply(down.key()));
                case ActStep.Up up -> release(held, keys.apply(up.key()));
                case ActStep.Press press -> together(held, press.key(), press.modifiers(), keys, modifiers);
                case ActStep.Slot slot -> together(held, slot.key(), slot.modifiers(), keys, modifiers);
                case ActStep.Widget ignored -> together(held, ActStep.LEFT_CLICK, List.of(), keys, modifiers);
                default -> { }
            }
        }
    }

    private static void together(Set<String> held, String key, List<String> with,
            UnaryOperator<String> keys, UnaryOperator<String> modifiers) {
        Set<String> all = new HashSet<>(held);
        with.forEach(modifier -> press(all, modifiers.apply(modifier)));
        press(all, keys.apply(key));
    }

    private static void press(Set<String> held, String key) {
        if (key != null && !held.add(key)) {
            throw Refusal.badRequest(key + " is already held down.");
        }
    }

    private static void release(Set<String> held, String key) {
        if (key != null && !held.remove(key)) {
            throw Refusal.badRequest(key + " is not held down.");
        }
    }
}
