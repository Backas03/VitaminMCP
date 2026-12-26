package moe.vitamin.minecraft.mcp.client.input;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import moe.vitamin.minecraft.mcp.client.control.Refusal;
import moe.vitamin.minecraft.mcp.contract.client.ActStep;

public final class KeyPlan {

    private KeyPlan() {
    }

    public static void check(List<ActStep> steps) {
        Set<String> held = new HashSet<>();
        for (ActStep step : steps) {
            switch (step) {
                case ActStep.Down down -> press(held, down.key());
                case ActStep.Up up -> release(held, up.key());
                case ActStep.Press press -> together(held, press.key(), press.modifiers());
                case ActStep.Slot slot -> together(held, slot.key(), slot.modifiers());
                case ActStep.Widget ignored -> together(held, ActStep.LEFT_CLICK, List.of());
                default -> { }
            }
        }
    }

    private static void together(Set<String> held, String key, List<String> modifiers) {
        Set<String> all = new HashSet<>(held);
        modifiers.forEach(modifier -> press(all, Modifiers.keyFor(modifier)));
        press(all, key);
    }

    private static void press(Set<String> held, String key) {
        if (!held.add(key)) {
            throw Refusal.badRequest(key + " is already held down.");
        }
    }

    private static void release(Set<String> held, String key) {
        if (!held.remove(key)) {
            throw Refusal.badRequest(key + " is not held down.");
        }
    }
}
