package moe.vitamin.minecraft.mcp.client.control;

import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;
import moe.vitamin.minecraft.mcp.client.capture.Capture;
import moe.vitamin.minecraft.mcp.client.input.InputOutcome;
import moe.vitamin.minecraft.mcp.client.input.InputScript;

public interface GameControl {

    GameState state();

    CompletableFuture<Capture> capture(Path file);

    CompletableFuture<InputOutcome> input(InputScript script);

    void quit();
}
