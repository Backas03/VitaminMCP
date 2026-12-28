package moe.vitamin.minecraft.mcp.smoke;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class StdinTransport implements Transport {

    record Console(String ready, String stop) {

        static final Console SERVER = new Console("Done (", "stop");
        static final Console BUNGEECORD = new Console("Listening on ", "end");
    }

    private static final Pattern GAME_TIME = Pattern.compile("The (?:game )?time is (\\d+)");
    private static final Pattern COLOUR =
            Pattern.compile("\033\\[[\\d;]*m|\\[(?:38;[25];[\\d;]+|0)m");
    private static final Duration REPLY = Duration.ofSeconds(60);
    private static final String CLOSED = "\0closed";

    private final Process process;
    private final Console console;
    private final Writer input;
    private final BlockingQueue<String> lines = new LinkedBlockingQueue<>();
    private int sequence;

    private StdinTransport(Process process, Console console, Path log) throws IOException {
        this.process = process;
        this.console = console;
        this.input = new OutputStreamWriter(process.getOutputStream(), StandardCharsets.UTF_8);
        Writer transcript = Files.newBufferedWriter(log);
        Thread reader = new Thread(() -> {
            try (transcript; BufferedReader output = new BufferedReader(
                    new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
                for (String raw = output.readLine(); raw != null; raw = output.readLine()) {
                    String line = COLOUR.matcher(raw).replaceAll("");
                    transcript.write(line);
                    transcript.write('\n');
                    transcript.flush();
                    lines.add(line);
                }
            } catch (IOException e) {
                lines.add("server output ended: " + e);
            } finally {
                lines.add(CLOSED);
            }
        }, "server-output");
        reader.setDaemon(true);
        reader.start();
    }

    static StdinTransport start(List<String> command, Path directory, Path log, Duration boot) throws IOException {
        return start(command, directory, log, boot, Map.of());
    }

    static StdinTransport start(List<String> command, Path directory, Path log, Duration boot,
            Map<String, String> environment) throws IOException {
        return start(command, directory, log, boot, environment, Console.SERVER);
    }

    static StdinTransport start(List<String> command, Path directory, Path log, Duration boot,
            Map<String, String> environment, Console console) throws IOException {
        ProcessBuilder builder = new ProcessBuilder(command)
                .directory(directory.toFile())
                .redirectErrorStream(true);
        builder.environment().putAll(environment);
        Process process = builder.start();
        StdinTransport transport = new StdinTransport(process, console, log);
        try {
            transport.readUntil(console.ready(), boot);
        } catch (SmokeException e) {
            transport.close();
            throw e;
        }
        return transport;
    }

    @Override
    public void run(List<String> commands) {
        for (String command : commands) {
            Transport.rejectFailure(command, exchange(command));
        }
    }

    void say(String command) {
        try {
            send(command);
        } catch (IOException e) {
            throw new SmokeException("cannot write to the server: " + e);
        }
    }

    @Override
    public void together(List<String> commands) {
        String command = String.join("; ", commands);
        Transport.rejectFailure(command, exchange(commands));
    }

    @Override
    public void awaitPlayer(String name) {
        awaitPass("execute if entity @a[name=" + name + "]");
    }

    @Override
    public void awaitPlayerAt(String name, double x, double y, double z) {
        awaitPass("execute if entity @a[name=" + name + ",x=" + x + ",y=" + y + ",z=" + z + ",distance=..0.5]");
    }

    @Override
    public void awaitBlock(int x, int y, int z, String block) {
        awaitPass("execute if block " + x + " " + y + " " + z + " " + block);
    }

    @Override
    public void awaitTicks(int ticks) {
        long start = gameTime();
        Await.until(ticks + " server ticks", REPLY, () -> gameTime() - start >= ticks ? true : null);
    }

    @Override
    public void close() {
        try {
            if (process.isAlive()) {
                send(console.stop());
            }
            if (!process.waitFor(90, TimeUnit.SECONDS)) {
                process.destroyForcibly();
            }
        } catch (IOException | SmokeException e) {
            process.destroyForcibly();
        } catch (InterruptedException e) {
            process.destroyForcibly();
            Thread.currentThread().interrupt();
        }
    }

    @Override
    public boolean reaches(String condition, Duration within) {
        long deadline = System.nanoTime() + within.toNanos();
        do {
            List<String> output = exchange("execute if " + condition);
            Transport.rejectFailure(condition, output);
            if (passed(output)) {
                return true;
            }
        } while (System.nanoTime() - deadline < 0);
        return false;
    }

    @Override
    public String whereIs(String player) {
        return String.join(" ", exchange("data get entity " + player + " Pos"));
    }

    private void awaitPass(String command) {
        Await.until(command, REPLY, () -> passed(exchange(command)) ? true : null);
    }

    private static boolean passed(List<String> output) {
        return output.stream().anyMatch(line -> line.contains("Test passed"));
    }

    private long gameTime() {
        for (String line : exchange("time query gametime")) {
            Matcher matcher = GAME_TIME.matcher(line);
            if (matcher.find()) {
                return Long.parseLong(matcher.group(1));
            }
        }
        throw new SmokeException("the server did not report its game time");
    }

    private List<String> exchange(String command) {
        return exchange(List.of(command));
    }

    private List<String> exchange(List<String> commands) {
        String marker = "vitaminmcp:n" + ++sequence;
        lines.clear();
        try {
            for (String command : commands) {
                send(command);
            }
            send("data get storage " + marker);
        } catch (IOException e) {
            throw new SmokeException("cannot write to the server: " + e);
        }
        return readUntil(marker, REPLY);
    }

    private void send(String command) throws IOException {
        input.write(command);
        input.write('\n');
        input.flush();
    }

    private List<String> readUntil(String marker, Duration timeout) {
        List<String> seen = new ArrayList<>();
        long deadline = System.nanoTime() + timeout.toNanos();
        try {
            while (true) {
                String line = lines.poll(deadline - System.nanoTime(), TimeUnit.NANOSECONDS);
                if (line == null) {
                    throw new SmokeException("the server never printed '" + marker + "'");
                }
                if (CLOSED.equals(line)) {
                    lines.add(CLOSED);
                    throw new SmokeException("the server exited before printing '" + marker + "'");
                }
                if (line.contains(marker)) {
                    return seen;
                }
                seen.add(line);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new SmokeException("interrupted reading the server output");
        }
    }
}
