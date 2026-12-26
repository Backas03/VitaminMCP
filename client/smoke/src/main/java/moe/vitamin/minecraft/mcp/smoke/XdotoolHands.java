package moe.vitamin.minecraft.mcp.smoke;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

final class XdotoolHands implements Hands {

    private static final String TITLE = "^Minecraft";

    @Override
    public void focusGame() {
        run("windowactivate", "--sync", window());
    }

    @Override
    public void down(String key) {
        run("keydown", key);
    }

    @Override
    public void up(String key) {
        run("keyup", key);
    }

    @Override
    public void tap(String key) {
        run("key", key);
    }

    @Override
    public void click(int x, int y) {
        String window = window();
        run("mousemove", "--window", window, Integer.toString(x + 3), Integer.toString(y + 3));
        run("mousemove", "--window", window, Integer.toString(x), Integer.toString(y));
        run("click", "1");
    }

    @Override
    public void resizeGame(int width, int height) {
        run("windowsize", window(), Integer.toString(width), Integer.toString(height));
    }

    private String window() {
        return run("search", "--sync", "--onlyvisible", "--name", TITLE).lines().findFirst()
                .orElseThrow(() -> new SmokeException("xdotool found no game window"));
    }

    private static String run(String... arguments) {
        List<String> command = new ArrayList<>(List.of("xdotool"));
        command.addAll(List.of(arguments));
        try {
            Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
            if (!process.waitFor(60, TimeUnit.SECONDS) || process.exitValue() != 0) {
                process.destroyForcibly();
                throw new SmokeException("failed: " + String.join(" ", command));
            }
            return new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8).strip();
        } catch (IOException e) {
            throw new SmokeException("cannot run xdotool: " + e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new SmokeException("interrupted running xdotool");
        }
    }
}
