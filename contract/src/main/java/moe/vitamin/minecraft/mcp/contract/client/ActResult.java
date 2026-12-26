package moe.vitamin.minecraft.mcp.contract.client;

import java.util.List;
import java.util.Objects;

public record ActResult(
        int ticks,
        String phase,
        long visit,
        boolean synced,
        String syncSkipped,
        String screen,
        List<ActStepResult> results,
        List<String> shortcuts) {

    public static final String SHORTCUT_LOOK = "look";

    public ActResult {
        Objects.requireNonNull(phase, "phase");
        results = results == null ? List.of() : List.copyOf(results);
        shortcuts = shortcuts == null ? List.of() : List.copyOf(shortcuts);
    }
}
