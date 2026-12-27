package moe.vitamin.minecraft.mcp.orchestrator.client;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.lang.reflect.Proxy;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;

class GameProcessTest {

    private static final Duration SHORT = Duration.ofMillis(100);

    @Test
    void aGameThatIgnoresTheEndIsEndedByForce() throws IOException {
        Process process = new ProcessBuilder(StandIn.java(StandIn.gameClassPath(), "sleep")).start();

        assertTrue(GameProcess.end(process.toHandle(), SHORT));

        assertFalse(process.isAlive());
    }

    @Test
    void aGameThatCannotBeEndedIsNotToldAsGone() {
        ProcessHandle stuck = (ProcessHandle) Proxy.newProxyInstance(
                GameProcessTest.class.getClassLoader(), new Class<?>[] {ProcessHandle.class},
                (handle, method, arguments) -> method.getName().equals("onExit") ? new CompletableFuture<>() : false);

        assertFalse(GameProcess.end(stuck, SHORT));
    }
}
