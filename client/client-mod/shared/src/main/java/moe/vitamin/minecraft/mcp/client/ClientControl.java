package moe.vitamin.minecraft.mcp.client;

import com.mojang.blaze3d.platform.NativeImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import moe.vitamin.minecraft.mcp.client.capture.Capture;
import moe.vitamin.minecraft.mcp.client.capture.CaptureQueue;
import moe.vitamin.minecraft.mcp.client.control.ControlServer;
import moe.vitamin.minecraft.mcp.client.control.ControlSettings;
import moe.vitamin.minecraft.mcp.client.control.GameControl;
import moe.vitamin.minecraft.mcp.client.control.GameState;
import moe.vitamin.minecraft.mcp.client.game.Crosshair;
import moe.vitamin.minecraft.mcp.client.game.FrameGrabber;
import moe.vitamin.minecraft.mcp.client.game.GameInput;
import moe.vitamin.minecraft.mcp.client.game.GameWindow;
import moe.vitamin.minecraft.mcp.client.input.InputOutcome;
import moe.vitamin.minecraft.mcp.client.input.InputRunner;
import moe.vitamin.minecraft.mcp.client.input.InputScript;
import net.minecraft.client.Minecraft;

public final class ClientControl implements GameControl {

    private static final Duration LIMIT = Duration.ofSeconds(30);

    private static volatile ClientControl active;

    private final GameInput keyboardAndMouse = new GameInput();
    private final InputRunner input = new InputRunner(keyboardAndMouse);
    private final CaptureQueue captures = new CaptureQueue(this::grab);
    private final ExecutorService writer = Executors.newSingleThreadExecutor(task -> {
        Thread thread = new Thread(task, "VitaminMCP-client-writer");
        thread.setDaemon(true);
        return thread;
    });

    private long frame;
    private String renderer;
    private volatile GameState state = GameState.STARTING;

    private ClientControl() {
    }

    static void start(ControlSettings settings) throws IOException {
        ClientControl control = new ClientControl();
        new ControlServer(settings, control, LIMIT).start();
        active = control;
    }

    public static ClientControl active() {
        return active;
    }

    public void frameStarted() {
        frame = captures.frameStarted();
    }

    public void frameFinished() {
        Minecraft minecraft = Minecraft.getInstance();
        if (renderer == null) {
            renderer = GameWindow.renderer();
        }
        boolean inWorld = minecraft.level != null && minecraft.player != null;
        boolean terrainReady = inWorld
                && !GameWindow.loadingTerrain(minecraft.screen)
                && minecraft.levelRenderer.hasRenderedAllSections();
        state = new GameState(
                inWorld,
                GameWindow.describe(minecraft.screen),
                GameWindow.focused(),
                GameWindow.minimized(),
                minecraft.getOverlay() != null,
                terrainReady,
                Crosshair.block(),
                frame,
                renderer);
        captures.frameFinished(state);
    }

    public void tick() {
        boolean running = input.running();
        input.tick();
        if (running && !input.running()) {
            Minecraft.getInstance().mouseHandler.setIgnoreFirstMove();
        }
    }

    public boolean holdsKey(int keyCode) {
        return keyboardAndMouse.holds(keyCode);
    }

    public boolean dropsMouseMove() {
        return !keyboardAndMouse.dispatching() && (input.running() || !GameWindow.focused());
    }

    @Override
    public GameState state() {
        return state;
    }

    @Override
    public CompletableFuture<Capture> capture(Path file) {
        return captures.request(file);
    }

    @Override
    public CompletableFuture<InputOutcome> input(InputScript script) {
        CompletableFuture<Integer> run = input.submit(script);
        CompletableFuture<InputOutcome> outcome = run.thenApply(ticks -> {
            Minecraft minecraft = Minecraft.getInstance();
            return new InputOutcome(
                    ticks, GameWindow.describe(minecraft.screen), minecraft.mouseHandler.isMouseGrabbed());
        });
        outcome.whenComplete((ignored, failure) -> {
            if (outcome.isCancelled()) {
                run.cancel(false);
            }
        });
        return outcome;
    }

    @Override
    public void quit() {
        Minecraft minecraft = Minecraft.getInstance();
        minecraft.execute(minecraft::stop);
    }

    private void grab(Path file, long capturedFrame, CompletableFuture<Capture> result) {
        FrameGrabber.grab(image -> writer.execute(() -> write(image, file, capturedFrame, result)));
    }

    private static void write(
            NativeImage image, Path file, long capturedFrame, CompletableFuture<Capture> result) {
        try (image) {
            Files.createDirectories(file.getParent());
            Path partial = file.resolveSibling(file.getFileName() + ".part");
            image.writeToFile(partial);
            Files.move(partial, file, StandardCopyOption.REPLACE_EXISTING);
            result.complete(new Capture(file, capturedFrame, image.getWidth(), image.getHeight()));
        } catch (IOException | RuntimeException failure) {
            result.completeExceptionally(failure);
        }
    }
}
