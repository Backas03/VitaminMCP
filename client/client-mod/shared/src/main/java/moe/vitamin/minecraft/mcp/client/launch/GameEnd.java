package moe.vitamin.minecraft.mcp.client.launch;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class GameEnd {

    private static final Logger LOGGER = LoggerFactory.getLogger("vitaminmcp-client");
    private static final Duration PATIENCE = Duration.ofSeconds(5);

    private final AtomicBoolean ending = new AtomicBoolean();
    private final Runnable kill;
    private final Duration patience;

    private volatile Runnable stop;

    public GameEnd(Runnable stop, Runnable kill, Duration patience) {
        this.stop = stop;
        this.kill = kill;
        this.patience = patience;
    }

    public static GameEnd ofThisProcess() {
        return new GameEnd(() -> System.exit(0), () -> Runtime.getRuntime().halt(0), PATIENCE);
    }

    void stopWith(Runnable gentler) {
        stop = gentler;
    }

    void now(String why) {
        if (!ending.compareAndSet(false, true)) {
            return;
        }
        LOGGER.error("VitaminMCP started this game and ends it now: {}", why);
        Thread.ofPlatform().daemon().name("VitaminMCP-client-end").start(this::killWhenStillThere);
        try {
            stop.run();
        } catch (RuntimeException stuck) {
            LOGGER.error("The game does not stop, so it is ended without its help", stuck);
        }
    }

    private void killWhenStillThere() {
        try {
            Thread.sleep(patience);
        } catch (InterruptedException atOnce) {
            Thread.currentThread().interrupt();
        }
        kill.run();
    }
}
