package moe.vitamin.minecraft.mcp.smoke;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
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

        default void beforeCaptures() {
        }

        default void afterCaptures() {
        }
    }

    private static final int SERVER_TICKS = 2;
    private static final int CLIENT_FRAMES = 10;

    private final Spec spec;
    private final Transport transport;
    private final ClientControl client;
    private final Path out;
    private final BooleanSupplier clientAlive;
    private final Timeouts timeouts;
    private final Judge judge;
    private final Map<String, Object> report = new LinkedHashMap<>();

    SmokeRun(Spec spec, Transport transport, ClientControl client, Path out,
            BooleanSupplier clientAlive, Timeouts timeouts) {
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
        String username = spec.text("server", "username");
        Await.until("the client to answer on its control port", timeouts.start(), this::state);
        Map<String, Object> state = Await.until("the client to be in the world", timeouts.join(), this::ready);
        report.put("renderer", state.get("renderer"));
        transport.awaitPlayer(username);
        try {
            prepare(username);
            warmUp();
            stage.beforeCaptures();
            capture(shots);
            stage.afterCaptures();
        } finally {
            transport.run(spec.texts("server", "reset"));
        }
        return judge.judge(out);
    }

    private Map<String, Object> state() {
        if (!clientAlive.getAsBoolean()) {
            throw new SmokeException("the client process exited before joining");
        }
        try {
            return client.state();
        } catch (SmokeException e) {
            if (e.getMessage().contains("HTTP ")) {
                throw e;
            }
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

    private void prepare(String username) {
        transport.run(spec.texts("server", "setup"));
        transport.awaitPlayerAt(username, 0.0, 198.38, 0.0);
    }

    private void show(String set) {
        transport.run(spec.texts("server", "show", set));
        transport.awaitBlock(-7, 196, 4, spec.text("worldMarker", "blocks", set));
        transport.awaitTicks(SERVER_TICKS);
        long from = frame();
        Await.until(CLIENT_FRAMES + " client frames", Duration.ofSeconds(60),
                () -> frame() - from >= CLIENT_FRAMES ? true : null);
    }

    private long frame() {
        return ((Number) client.state().get("frame")).longValue();
    }

    private void warmUp() throws IOException {
        show("b");
        int[] attempts = {0};
        List<String> last = new ArrayList<>();
        try {
            Await.until("the first frame showing set b", timeouts.warmup(), () -> {
                attempts[0]++;
                last.clear();
                last.addAll(mismatches(setAside(take("warmup-b"), "warmup-b"), "b"));
                return last.isEmpty() ? true : null;
            });
        } catch (SmokeException e) {
            throw new SmokeException(e.getMessage() + "; last mismatches: " + last);
        } finally {
            report.put("warmupCaptures", attempts[0]);
        }
    }

    private void capture(int shots) throws IOException {
        List<Object> late = new ArrayList<>();
        report.put("lateMatches", late);
        for (int shot = 0; shot < shots; shot++) {
            String set = shot % 2 == 0 ? "a" : "b";
            show(set);
            String name = String.format("%02d-%s", shot, set);
            if (!mismatches(take(name), set).isEmpty()) {
                Map<String, Object> entry = new LinkedHashMap<>();
                entry.put("file", name + ".png");
                entry.put("laterCaptureMatched",
                        mismatches(setAside(take("late-" + name), "late-" + name), set).isEmpty());
                late.add(entry);
            }
        }
    }

    Path takeAside(String name) {
        return setAside(take(name), name);
    }

    private Path take(String name) {
        Path file = client.capture(name).toAbsolutePath().normalize();
        if (!file.equals(out.resolve(name + ".png"))) {
            throw new SmokeException("the client wrote " + file + " instead of " + out.resolve(name + ".png"));
        }
        return file;
    }

    private Path setAside(Path file, String name) {
        try {
            Path extra = Files.createDirectories(out.resolve("extra"));
            return Files.move(file, extra.resolve(name + ".png"), StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            throw new SmokeException("cannot move " + file + ": " + e);
        }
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
