package moe.vitamin.minecraft.mcp.smoke;

import java.awt.AWTException;
import java.awt.Color;
import java.awt.EventQueue;
import java.awt.GraphicsEnvironment;
import java.awt.MouseInfo;
import java.awt.Point;
import java.awt.PointerInfo;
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
    private static final String FOCUS_SCRIPT = """
            $ProgressPreference = 'SilentlyContinue'
            Add-Type -Namespace Native -Name Screen -MemberDefinition @'
            public struct Point { public int X, Y; }
            public struct Rect { public int Left, Top, Right, Bottom; }
            [DllImport("user32.dll")] public static extern System.IntPtr GetForegroundWindow();
            [DllImport("user32.dll")] public static extern System.IntPtr WindowFromPoint(Point point);
            [DllImport("user32.dll")] public static extern bool GetCursorPos(out Point point);
            [DllImport("user32.dll")] public static extern bool GetClipCursor(out Rect clip);
            [DllImport("user32.dll")] public static extern int GetWindowLong(System.IntPtr window, int index);
            [DllImport("user32.dll")] public static extern uint GetWindowThreadProcessId(System.IntPtr window, out uint process);
            [DllImport("user32.dll", CharSet = CharSet.Unicode)] public static extern int GetWindowText(System.IntPtr window, System.Text.StringBuilder text, int size);
            '@
            function Describe($window) {
                $text = New-Object System.Text.StringBuilder 200
                $process = [uint32]0
                [void][Native.Screen]::GetWindowText($window, $text, 200)
                [void][Native.Screen]::GetWindowThreadProcessId($window, [ref]$process)
                "'$text' of process $process $((Get-Process -Id $process -ErrorAction SilentlyContinue).ProcessName) style $('{0:x}' -f [Native.Screen]::GetWindowLong($window, -20))"
            }
            $cursor = New-Object Native.Screen+Point
            $clip = New-Object Native.Screen+Rect
            $foreground = Describe ([Native.Screen]::GetForegroundWindow())
            [void][Native.Screen]::GetCursorPos([ref]$cursor)
            [void][Native.Screen]::GetClipCursor([ref]$clip)
            "foreground $foreground; cursor $($cursor.X),$($cursor.Y) over $(Describe ([Native.Screen]::WindowFromPoint($cursor))); clip $($clip.Left),$($clip.Top),$($clip.Right),$($clip.Bottom)"
            """;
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
    }

    @Override
    public void takeFocus() {
        if (SYSTEM.startsWith("mac")) {
            run(List.of("open", "-a", "Finder"), "could not bring another application to the front");
            return;
        }
        if (SYSTEM.startsWith("linux")) {
            String window = run(List.of("xdotool", "search", "--sync", "--onlyvisible", "--name", TITLE),
                    "could not find the covering window").lines().findFirst().orElseThrow();
            run(List.of("xdotool", "windowactivate", window), "could not switch to another window");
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
    public String focusHolder() {
        String ours = "cover showing " + cover.isShowing() + " state " + cover.getExtendedState()
                + " active " + cover.isActive() + " focused " + cover.isFocused();
        return SYSTEM.startsWith("windows")
                ? ours + "; " + powershell(FOCUS_SCRIPT, "could not ask which window has the focus")
                : ours;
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
    public Point pointer() {
        PointerInfo pointer = MouseInfo.getPointerInfo();
        if (pointer == null) {
            throw new SmokeException("this desktop does not say where the cursor is");
        }
        return pointer.getLocation();
    }

    @Override
    public void movePointer(Point to) {
        robot.mouseMove(to.x, to.y);
        robot.waitForIdle();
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
        powershell(script, "could not find the game window to minimize");
    }

    private static String powershell(String script, String failure) {
        String encoded = Base64.getEncoder().encodeToString(script.getBytes(StandardCharsets.UTF_16LE));
        return run(List.of("powershell", "-NoProfile", "-NonInteractive",
                "-EncodedCommand", encoded), failure);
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
