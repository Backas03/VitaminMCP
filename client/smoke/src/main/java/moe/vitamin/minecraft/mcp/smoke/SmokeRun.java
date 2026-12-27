package moe.vitamin.minecraft.mcp.smoke;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.stream.Stream;
import javax.imageio.ImageIO;

final class SmokeRun {

    record Timeouts(Duration start, Duration join, Duration warmup) {
    }

    interface Stage {

        default void beforeCaptures() throws IOException {
        }

        default void afterCaptures() {
        }
    }

    private final Spec spec;
    private final Transport transport;
    private final ClientControl client;
    private final Camera camera;
    private final Path out;
    private final BooleanSupplier clientAlive;
    private final Timeouts timeouts;
    private final Judge judge;
    private final Map<String, Object> report = new LinkedHashMap<>();
    private final Map<String, Object> unready = new LinkedHashMap<>();

    SmokeRun(Spec spec, Transport transport, ClientControl client, Path out,
            BooleanSupplier clientAlive, Timeouts timeouts) {
        this(spec, transport, client, new DirectCamera(spec, transport, client), out, clientAlive, timeouts);
    }

    SmokeRun(Spec spec, Transport transport, ClientControl client, Camera camera, Path out,
            BooleanSupplier clientAlive, Timeouts timeouts) {
        this.camera = camera;
        this.spec = spec;
        this.transport = transport;
        this.client = client;
        this.out = out.toAbsolutePath().normalize();
        this.clientAlive = clientAlive;
        this.timeouts = timeouts;
        this.judge = new Judge(spec);
    }

    Map<String, Object> report() {
        return report;
    }

    static void requireNoCaptures(Path out) throws IOException {
        Files.createDirectories(out);
        try (Stream<Path> files = Files.list(out)) {
            if (files.anyMatch(file -> Judge.FILE_NAME.matcher(file.getFileName().toString()).matches())) {
                throw new SmokeException(out + " already holds captures; use an empty directory");
            }
        }
    }

    Judge.Verdict run(int shots) throws IOException {
        return run(shots, new Stage() {
        });
    }

    Judge.Verdict run(int shots, Stage stage) throws IOException {
        if (shots < 2 || shots > 100) {
            throw new IllegalArgumentException("shots must be between 2 and 100");
        }
        requireNoCaptures(out);
        join(spec.text("server", "username"));
        try {
            prepare(spec.text("server", "username"));
            warmUp();
            stage.beforeCaptures();
            capture(shots);
            stage.afterCaptures();
        } finally {
            transport.run(spec.texts("server", "reset"));
        }
        return verdict();
    }

    void join(String username) {
        Await.until("the client to answer on its control port", timeouts.start(), () -> {
            alive();
            return client.hello();
        });
        Map<String, Object> state = Await.until("the client to be in the world", timeouts.join(), () -> {
            transport.joins().requireNoStall(username);
            return ready();
        });
        report.put("renderer", state.get("renderer"));
        transport.awaitPlayer(username);
    }

    private Judge.Verdict verdict() {
        Judge.Verdict judged = judge.judge(out);
        if (unready.isEmpty()) {
            return judged;
        }
        List<String> messages = new ArrayList<>(judged.messages());
        unready.forEach((file, problems) -> messages.add(file + ": " + problems));
        int exit = Math.max(judged.exitCode(), Judge.MISMATCHED);
        Map<String, Object> verdict = new LinkedHashMap<>(judged.report());
        verdict.put("exitCode", exit);
        verdict.put("unready", unready);
        return new Judge.Verdict(exit, messages, verdict);
    }

    private void alive() {
        if (!clientAlive.getAsBoolean()) {
            throw new SmokeException("the client process exited before joining");
        }
    }

    private Map<String, Object> state() {
        alive();
        try {
            return client.state();
        } catch (Refused refused) {
            if (refused.code().equals("server_not_allowed")) {
                return null;
            }
            throw refused;
        } catch (SmokeException unreachable) {
            return null;
        }
    }

    private Map<String, Object> ready() {
        Map<String, Object> state = state();
        return state != null
                && Boolean.TRUE.equals(state.get("inWorld"))
                && !Boolean.TRUE.equals(state.get("reloading"))
                && state.get("screen") == null ? state : null;
    }

    void prepare(String username) {
        transport.run(spec.texts("server", "setup"));
        transport.awaitPlayerAt(username, 0.0, 198.38, 0.0);
    }

    void warmUp() throws IOException {
        warmUp("warmup-b", "warmupCaptures");
    }

    void warmUpAgain() throws IOException {
        warmUp("after-churn-b", "capturesAfterChurn");
    }

    private void warmUp(String name, String counted) throws IOException {
        camera.change("b");
        int[] attempts = {0};
        List<String> last = new ArrayList<>();
        try {
            Await.until("the first frame showing set b", timeouts.warmup(), () -> {
                attempts[0]++;
                last.clear();
                Path file = aside(name);
                camera.take(file);
                last.addAll(mismatches(file, "b"));
                return last.isEmpty() ? true : null;
            });
        } catch (SmokeException e) {
            throw new SmokeException(e.getMessage() + "; last mismatches: " + last);
        } finally {
            report.put(counted, attempts[0]);
        }
    }

    private void capture(int shots) throws IOException {
        List<Object> late = new ArrayList<>();
        List<Duration> took = new ArrayList<>();
        report.put("lateMatches", late);
        report.put("captureMillis", Timings.summary(took));
        for (int shot = 0; shot < shots; shot++) {
            String set = shot % 2 == 0 ? "a" : "b";
            camera.change(set);
            String name = String.format("%02d-%s", shot, set);
            Path file = out.resolve(name + ".png");
            Camera.Taken taken = camera.take(file);
            took.add(taken.took());
            report.put("captureMillis", Timings.summary(took));
            List<String> problems = taken.problems();
            if (!problems.isEmpty()) {
                unready.put(name + ".png", problems);
            }
            if (!mismatches(file, set).isEmpty()) {
                Map<String, Object> entry = new LinkedHashMap<>();
                entry.put("file", name + ".png");
                entry.put("laterCaptureMatched", mismatches(takeAside("late-" + name), set).isEmpty());
                late.add(entry);
            }
        }
    }

    Path takeAside(String name) {
        Path file = aside(name);
        camera.take(file);
        return file;
    }

    private Path aside(String name) {
        return out.resolve("extra").resolve(name + ".png");
    }

    private List<String> mismatches(Path file, String set) {
        try {
            BufferedImage image = ImageIO.read(file.toFile());
            if (image == null) {
                throw new SmokeException("unreadable capture " + file);
            }
            return judge.mismatches(image, set);
        } catch (IOException e) {
            throw new SmokeException("unreadable capture " + file + ": " + e);
        }
    }
}
