package moe.vitamin.minecraft.mcp.client.input;

import java.util.List;
import moe.vitamin.minecraft.mcp.contract.client.ActStepResult;

public record RunReport(
        int ticks, boolean synced, String screen, List<ActStepResult> results, String position, Throwable failure) {
}
