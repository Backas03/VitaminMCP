package moe.vitamin.minecraft.mcp.smoke;

import java.awt.AWTException;
import java.awt.Color;
import java.awt.EventQueue;
import java.awt.GraphicsEnvironment;
import java.awt.Rectangle;
import java.awt.Robot;
import java.awt.event.InputEvent;
import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import javax.imageio.ImageIO;
import javax.swing.JFrame;

final class RealDesktop implements Desktop {

    private static final Color COVER = new Color(255, 128, 0);
    private static final int TOLERANCE = 80;
    private static final String TITLE = "VitaminMCP cover";
    private static final String SYSTEM = System.getProperty("os.name").toLowerCase(Locale.ROOT);
    private static final int MINIMIZE = 6;
    private static final int RESTORE = 9;

    private final Supplier<Stream<ProcessHandle>> ownProcesses;
    private final Rectangle screen;
    private final Robot robot;
    private JFrame cover;

    RealDesktop(Supplier<Stream<ProcessHandle>> ownProcesses) {
        this.ownProcesses = ownProcesses;
        this.screen = GraphicsEnvironment.getLocalGraphicsEnvironment()
                .getDefaultScreenDevice().getDefaultConfiguration().getBounds();
        try {
            this.robot = new Robot();
        } catch (AWTException e) {
            throw new SmokeException("cannot drive this desktop: " + e);
        }
    }

    @Override
    public void cover() {
        onEventThread(() -> {
            cover = new JFrame(TITLE);
            cover.setUndecorated(true);
            cover.setAlwaysOnTop(true);
            cover.setBounds(screen);
            cover.getContentPane().setBackground(COVER);
            cover.setVisible(true);
            cover.toFront();
            cover.requestFocus();
        });
        robot.waitForIdle();
        if (SYSTEM.startsWith("mac")) {
            run(List.of("open", "-a", "Finder"), "could not bring another application to the front");
            return;
        }
        if (SYSTEM.startsWith("linux")) {
            String window = run(List.of("xdotool", "search", "--sync", "--onlyvisible", "--name", TITLE),
                    "could not find the covering window").lines().findFirst().orElseThrow();
            System.out.println("focus before switching: " + focusHolder());
            xdotool("windowactivate", window);
            robot.delay(1000);
            System.out.println("focus after asking the window manager: " + focusHolder());
            xdotool("windowfocus", window);
            robot.delay(1000);
            System.out.println("focus after setting it directly: " + focusHolder());
            return;
        }
        robot.mouseMove((int) screen.getCenterX(), (int) screen.getCenterY());
        robot.mousePress(InputEvent.BUTTON1_DOWN_MASK);
        robot.mouseRelease(InputEvent.BUTTON1_DOWN_MASK);
        robot.waitForIdle();
    }

    @Override
    public boolean covered() {
        for (int column = 1; column < 8; column += 2) {
            for (int row = 1; row < 8; row += 2) {
                Color seen = robot.getPixelColor(
                        screen.x + screen.width * column / 8, screen.y + screen.height * row / 8);
                if (Math.abs(seen.getRed() - COVER.getRed()) > TOLERANCE
                        || Math.abs(seen.getGreen() - COVER.getGreen()) > TOLERANCE
                        || Math.abs(seen.getBlue() - COVER.getBlue()) > TOLERANCE) {
                    return false;
                }
            }
        }
        return true;
    }

    @Override
    public void photograph(Path file) {
        try {
            Files.createDirectories(file.getParent());
            ImageIO.write(robot.createScreenCapture(screen), "png", file.toFile());
        } catch (IOException e) {
            throw new SmokeException("cannot write " + file + ": " + e);
        }
    }

    @Override
    public void dumpGameThreads() {
        if (SYSTEM.startsWith("windows")) {
            return;
        }
        List<String> command = new ArrayList<>(List.of("kill", "-QUIT"));
        ownProcesses.get()
                .filter(process -> process.info().command().orElse("").endsWith("java"))
                .forEach(process -> command.add(Long.toString(process.pid())));
        if (command.size() > 2) {
            run(command, "could not ask the game for its threads");
            robot.delay(1000);
        }
    }

    @Override
    public boolean canMinimize() {
        return SYSTEM.startsWith("windows")
                && ownProcesses.get().findAny().isPresent();
    }

    @Override
    public void minimize() {
        showGame(MINIMIZE);
    }

    @Override
    public void restore() {
        showGame(RESTORE);
    }

    @Override
    public void close() {
        if (cover != null) {
            onEventThread(cover::dispose);
        }
    }

    private void showGame(int command) {
        String ids = ownProcesses.get().map(process -> Long.toString(process.pid())).collect(Collectors.joining(","));
        String script = """
                Add-Type -Namespace Native -Name Window -MemberDefinition '[DllImport("user32.dll")] public static extern bool ShowWindowAsync(System.IntPtr window, int command);'
                $game = Get-Process -Id %s -ErrorAction SilentlyContinue | Where-Object { $_.MainWindowTitle -like 'Minecraft*' } | Select-Object -First 1
                if (-not $game) { exit 3 }
                [void][Native.Window]::ShowWindowAsync($game.MainWindowHandle, %d)
                """.formatted(ids, command);
        String encoded = Base64.getEncoder().encodeToString(script.getBytes(StandardCharsets.UTF_16LE));
        run(List.of("powershell", "-NoProfile", "-NonInteractive", "-EncodedCommand", encoded),
                "could not find the game window to minimize");
    }

    private static void xdotool(String action, String window) {
        run(List.of("xdotool", action, window), "could not switch to another window");
    }

    private static String focusHolder() {
        return run(List.of("xdotool", "getwindowfocus", "-f", "getwindowname", "getwindowgeometry"),
                "could not tell which window has the focus").replace('\n', ' ');
    }

    private static String run(List<String> command, String failure) {
        try {
            Process process = new ProcessBuilder(command)
                    .redirectErrorStream(true)
                    .start();
            if (!process.waitFor(60, TimeUnit.SECONDS) || process.exitValue() != 0) {
                process.destroyForcibly();
                throw new SmokeException(failure);
            }
            return new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8).strip();
        } catch (IOException e) {
            throw new SmokeException("cannot run " + command.getFirst() + ": " + e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new SmokeException("interrupted running " + command.getFirst());
        }
    }

    private static void onEventThread(Runnable work) {
        try {
            EventQueue.invokeAndWait(work);
        } catch (InvocationTargetException e) {
            throw new SmokeException("cannot open a window on this desktop: " + e.getCause());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new SmokeException("interrupted opening a window");
        }
    }
}
