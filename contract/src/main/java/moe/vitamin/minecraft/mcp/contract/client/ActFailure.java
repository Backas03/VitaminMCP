package moe.vitamin.minecraft.mcp.contract.client;

import java.util.List;
import java.util.Objects;

public record ActFailure(String error, String message, int ticks, List<ActStepResult> results) {

    public ActFailure {
        Objects.requireNonNull(error, "error");
        Objects.requireNonNull(message, "message");
        results = results == null ? List.of() : List.copyOf(results);
    }
}
