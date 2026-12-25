package moe.vitamin.minecraft.mcp.client.control;

import java.util.concurrent.CompletableFuture;
import moe.vitamin.minecraft.mcp.client.input.InputOutcome;
import moe.vitamin.minecraft.mcp.client.input.InputScript;
import moe.vitamin.minecraft.mcp.contract.client.ClientHello;
import moe.vitamin.minecraft.mcp.contract.client.Screenshot;
import moe.vitamin.minecraft.mcp.contract.client.ScreenshotRequest;

public interface GameControl {

    void authenticated();

    ClientHello hello();

    Screenshot screenshot(ScreenshotRequest request);

    GameState state();

    CompletableFuture<InputOutcome> input(InputScript script);

    void quit();
}
