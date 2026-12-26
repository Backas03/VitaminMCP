package moe.vitamin.minecraft.mcp.contract.client;

import java.util.Objects;

public record ActStepResult(String type, ActTarget at, String screen, Float yaw, Float pitch, Boolean verified) {

    public ActStepResult {
        Objects.requireNonNull(type, "type");
    }
}
