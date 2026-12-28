package moe.vitamin.minecraft.mcp.client.input;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;
import moe.vitamin.minecraft.mcp.client.control.Refusal;
import moe.vitamin.minecraft.mcp.contract.client.ActStep;

public record InputOrder(
        String holder,
        int holdMillis,
        long arrivedAt,
        List<ActStep> steps,
        Integer width,
        Integer height,
        Supplier<Refusal> guard,
        Supplier<Refusal> timeIsOver,
        Supplier<CompletableFuture<Boolean>> sync) {
}
