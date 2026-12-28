package moe.vitamin.minecraft.mcp.client.input;

import java.util.List;
import moe.vitamin.minecraft.mcp.client.control.ActBody;
import moe.vitamin.minecraft.mcp.client.control.Refusal;
import moe.vitamin.minecraft.mcp.contract.client.ActRequest;
import moe.vitamin.minecraft.mcp.contract.client.ActStep;

public record InputScript(List<ActStep> steps, int ticks) {

    public static InputScript parse(String body) {
        List<ActStep> steps = List.copyOf(ActBody.harness(body));
        if (steps.stream().anyMatch(ActStep.ProxyCommand.class::isInstance)) {
            throw Refusal.badRequest("A script may not send " + ActStep.ProxyCommand.TYPE + ".");
        }
        long ticks = steps.stream().mapToLong(ActStep::ticks).sum();
        if (ticks > ActRequest.MAX_TICKS) {
            throw Refusal.badRequest("A request may last at most " + ActRequest.MAX_TICKS + " ticks.");
        }
        return new InputScript(steps, (int) ticks);
    }
}
