package moe.vitamin.minecraft.mcp.smoke;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Predicate;
import java.util.function.Supplier;
import javax.imageio.ImageIO;

final class WindowRun implements SmokeRun.Stage {

    static final int ACTING_TICKS = 100;

    enum Side {
        LEFT, RIGHT, TOP, BOTTOM
    }

    record Size(Integer width, Integer height, Integer guiScale, int usedScale, boolean sameLayout) {

        @Override
        public String toString() {
            return (width == null ? "window size" : width + "x" + height) + " at GUI scale " + guiScale;
        }
    }

    record Gui(int width, int height, int guiScale, int guiWidth, int guiHeight) {

        static Gui of(ClientControl.WindowPicture window) {
            int width = window.image().getWidth();
            int height = window.image().getHeight();
            int scale = window.drawnGuiScale();
            return new Gui(width, height, scale, (width + scale - 1) / scale, (height + scale - 1) / scale);
        }

        static Gui of(Map<String, Object> answer) {
            return new Gui(whole(answer, "width"), whole(answer, "height"), whole(answer, "guiScale"),
                    whole(answer, "guiWidth"), whole(answer, "guiHeight"));
        }

        private static int whole(Map<String, Object> answer, String field) {
            if (answer.get(field) instanceof Number number) {
                return number.intValue();
            }
            throw new SmokeException("the answer has no " + field + ": " + answer.keySet());
        }
    }

    static final List<Gui> AT_AUTO = List.of(new Gui(1920, 1080, 4, 480, 270), new Gui(1280, 720, 3, 427, 240));

    static final List<Size> SIZES = List.of(
            new Size(640, 360, 1, 1, true),
            new Size(2560, 1440, 4, 4, true),
            new Size(3840, 2160, 6, 6, true),
            new Size(854, 480, 0, 2, false),
            new Size(null, null, 24, 3, false));

    private static final String SET = "a";
    static final int[] ORANGE = {217, 119, 87};
    static final int[] RED = {220, 38, 38};
    private static final int TRIES = 10;
    private static final int WATCHERS = 3;
    private static final int FROM_THE_EDGE = 1;
    private static final int FROM_THE_CORNER = 100;
    private static final int BORDER_REACHES = 44;
    private static final int SAME_CHANNEL = 8;
    private static final int SHADED_CHANNEL = 20;
    private static final double SAME_SHARE = 0.98;
    private static final double[] CONTROLLED = {0.55, 1};
    private static final double[] WATCHED = {0.3, 0.5};
    private static final double GONE = 0.03;

    private final Spec spec;
    private final Judge judge;
    private final Camera camera;
    private final ClientControl client;
    private final Supplier<Mcp> servers;
    private final String instanceId;
    private final Path extra;
    private final Duration patience;
    private final Duration fades;
    private final Map<String, Object> report = new LinkedHashMap<>();
    private final List<String> failures = new ArrayList<>();

    WindowRun(Spec spec, Camera camera, ClientControl client, Supplier<Mcp> servers, String instanceId, Path extra,
            Duration patience, Duration fades) {
        this.spec = spec;
        this.judge = new Judge(spec);
        this.camera = camera;
        this.client = client;
        this.servers = servers;
        this.instanceId = instanceId;
        this.extra = extra;
        this.patience = patience;
        this.fades = fades;
        report.put("failures", failures);
    }

    Map<String, Object> report() {
        return report;
    }

    boolean passed() {
        return failures.isEmpty();
    }

    @Override
    public void afterCaptures() {
        try {
            camera.change(SET);
            BufferedImage first = normal("the normal screenshot");
            BufferedImage plain = first;
            guiSizes();
            for (Size size : SIZES) {
                int before = failures.size();
                int tries = 1;
                while (!sized(size, plain) && failures.size() == before) {
                    if (tries == TRIES) {
                        failures.add("no picture of the window was taken while the game drew " + size);
                    }
                    tries++;
                }
                report.put(name(size) + " tries", tries);
                String what = "the screenshot after " + size;
                BufferedImage after = normal(what);
                same(what, after, plain, 0);
                plain = after;
            }
            watched(plain);
            controlled(plain);
            unchanged(first, goesAway(plain));
        } catch (SmokeException failure) {
            failures.add(failure.getMessage());
        }
    }

    private void guiSizes() {
        try (Mcp mcp = servers.get()) {
            for (Gui size : AT_AUTO) {
                gui("client_inspect at " + size.width() + "x" + size.height() + " with Auto", size,
                        () -> Gui.of(inspected(mcp, Map.of("what", "screenshot", "width", size.width(),
                                "height", size.height(), "guiScale", 0,
                                "timeoutMillis", ClientControl.SCREENSHOT_TIMEOUT_MILLIS))));
            }
            gui("the 'window' of what=state", Gui.of(client.window()),
                    () -> Gui.of(Json.object(inspected(mcp, Map.of("what", "state")).get("window"))));
        }
    }

    private void gui(String what, Gui expected, Supplier<Gui> asked) {
        try {
            Gui said = asked.get();
            report.put(what, said.toString());
            if (!expected.equals(said)) {
                failures.add(what + " says " + said + ", expected " + expected);
            }
        } catch (SmokeException | IllegalArgumentException e) {
            failures.add(what + ": " + e.getMessage());
        }
    }

    private Map<String, Object> inspected(Mcp mcp, Map<String, Object> more) {
        Map<String, Object> arguments = new LinkedHashMap<>(more);
        arguments.put("client", instanceId);
        Mcp.Reply reply = mcp.call("client_inspect", arguments);
        if (reply.error()) {
            throw new SmokeException("client_inspect " + arguments + " failed: " + reply.text());
        }
        return Json.object(Json.parse(reply.text()));
    }

    private BufferedImage normal(String what) {
        Screenshot shot = client.screenshot();
        BufferedImage image = decode(shot);
        failures.addAll(judge.mismatches(image, SET).stream().map(problem -> what + ": " + problem).toList());
        int scale = Integer.parseInt(spec.text("clientOptions", "values", "guiScale"));
        if (!Integer.valueOf(scale).equals(shot.guiScale())) {
            failures.add(what + " says GUI scale " + shot.guiScale() + ", expected " + scale);
        }
        return image;
    }

    private boolean sized(Size size, BufferedImage plain) {
        int width = size.width() == null ? plain.getWidth() : size.width();
        int height = size.height() == null ? plain.getHeight() : size.height();
        long asked = System.nanoTime();
        boolean seen = false;
        Screenshot shot;
        try (ExecutorService threads = Executors.newCachedThreadPool()) {
            CompletableFuture<Screenshot> answer = CompletableFuture.supplyAsync(
                    () -> client.screenshot(size.width(), size.height(), size.guiScale()), threads);
            List<CompletableFuture<Watched>> watchers = new ArrayList<>();
            for (int i = 0; i < WATCHERS; i++) {
                watchers.add(CompletableFuture.supplyAsync(
                        () -> watch(answer, window -> window.draws(width, height, size.usedScale()), plain), threads));
            }
            shot = joined(answer);
            for (CompletableFuture<Watched> watcher : watchers) {
                Watched watched = joined(watcher);
                seen |= watched.seen();
                if (watched.wrong() != null) {
                    failures.add("the window while the game draws " + size + watched.difference());
                    save(watched.wrong(), "window-wrong-while-" + name(size));
                }
            }
        }
        report.put(name(size) + " millis", Duration.ofNanos(System.nanoTime() - asked).toMillis());
        BufferedImage image = decode(shot);
        save(image, name(size));
        if (shot.drawnTooSlowlyToSettle()) {
            report.put(name(size) + " unsettled",
                    shot.framesDrawn() + " frames in " + shot.waitedMillis() + " millis");
        } else {
            shot.unready().forEach(problem -> failures.add(size + ": " + problem));
        }
        if (image.getWidth() != width || image.getHeight() != height) {
            failures.add(size + ": the picture is " + image.getWidth() + "x" + image.getHeight());
        } else if (size.sameLayout()) {
            judge.mismatches(resampled(image, plain.getWidth(), plain.getHeight()), SET)
                    .forEach(problem -> failures.add(size + ": " + problem));
        }
        if (!Integer.valueOf(size.usedScale()).equals(shot.guiScale())) {
            failures.add(size + ": the game used " + shot.guiScale() + ", expected " + size.usedScale());
        }
        return seen;
    }

    private record Watched(boolean seen, BufferedImage wrong, String difference) {
    }

    private Watched watch(
            CompletableFuture<?> answer, Predicate<ClientControl.WindowPicture> drawsIt, BufferedImage plain) {
        boolean seen = false;
        while (!answer.isDone()) {
            ClientControl.WindowPicture window = client.window();
            seen |= drawsIt.test(window);
            String difference = difference(window.image(), plain, BORDER_REACHES);
            if (difference != null) {
                return new Watched(seen, window.image(), difference);
            }
        }
        return new Watched(seen, null, null);
    }

    private void watched(BufferedImage plain) {
        BufferedImage window = client.window().image();
        save(window, "window-watched");
        if (same("the window after a screenshot", window, plain, BORDER_REACHES)) {
            glows("after a screenshot", window, plain, WATCHED);
        }
    }

    private void controlled(BufferedImage plain) {
        CompletableFuture<?> acting = CompletableFuture.runAsync(
                () -> client.input(List.of(Map.of("type", "wait", "ticks", ACTING_TICKS))));
        BufferedImage window = Await.until("the border to show that the game is being controlled", patience, () -> {
            BufferedImage shown = client.window().image();
            return strongest(shown, plain) >= CONTROLLED[0] || acting.isDone() ? shown : null;
        });
        save(window, "window-in-control");
        if (same("the window in control", window, plain, BORDER_REACHES)) {
            glows("in control", window, plain, CONTROLLED);
        }
        same("a screenshot in control", decode(client.screenshot()), plain, 0);
        joined(acting);
    }

    private BufferedImage goesAway(BufferedImage plain) {
        long left = System.nanoTime();
        BufferedImage window = Await.until("the border to go away", fades, () -> {
            BufferedImage shown = client.window().image();
            return strongest(shown, plain) < GONE ? shown : null;
        });
        report.put("borderGoneAfterMillis", Duration.ofNanos(System.nanoTime() - left).toMillis());
        save(window, "window-left-alone");
        BufferedImage last = normal("the screenshot after the border went away");
        same("the window left alone", window, last, 0);
        return last;
    }

    private void unchanged(BufferedImage first, BufferedImage last) {
        String difference = difference(last, first, 0, SHADED_CHANNEL);
        if (difference != null) {
            failures.add("the last screenshot against the first" + difference);
        }
    }

    private void glows(String when, BufferedImage window, BufferedImage plain, double[] range) {
        Map<String, Object> measured = new LinkedHashMap<>();
        report.put("glow " + when, measured);
        for (Side side : Side.values()) {
            double glow = glow(window, plain, side);
            measured.put(side.name(), glow);
            if (glow < range[0] || glow > range[1]) {
                failures.add(String.format("the border %s has a strength of %.2f on the %s, expected %.2f to %.2f",
                        when, glow, side, range[0], range[1]));
            }
        }
    }

    private static double strongest(BufferedImage window, BufferedImage plain) {
        double strongest = 0;
        for (Side side : Side.values()) {
            strongest = Math.max(strongest, Math.abs(glow(window, plain, side)));
        }
        return strongest;
    }

    record Glow(double strength, double misfit) {
    }

    static double glow(BufferedImage window, BufferedImage plain, Side side) {
        return glow(window, plain, side, ORANGE).strength();
    }

    static Glow glow(BufferedImage window, BufferedImage plain, Side side, int[] colour) {
        boolean upright = side == Side.LEFT || side == Side.RIGHT;
        int length = upright ? plain.getHeight() : plain.getWidth();
        double towards = 0;
        double whole = 0;
        double changed = 0;
        for (int along = FROM_THE_CORNER; along < length - FROM_THE_CORNER; along++) {
            int x = switch (side) {
                case LEFT -> FROM_THE_EDGE;
                case RIGHT -> plain.getWidth() - 1 - FROM_THE_EDGE;
                case TOP, BOTTOM -> along;
            };
            int y = switch (side) {
                case TOP -> FROM_THE_EDGE;
                case BOTTOM -> plain.getHeight() - 1 - FROM_THE_EDGE;
                case LEFT, RIGHT -> along;
            };
            int before = plain.getRGB(x, y);
            int now = window.getRGB(x, y);
            for (int channel = 0; channel < colour.length; channel++) {
                int shift = 16 - channel * 8;
                int distance = colour[channel] - (before >> shift & 255);
                int change = (now >> shift & 255) - (before >> shift & 255);
                towards += distance * change;
                changed += change * change;
                whole += distance * distance;
            }
        }
        return whole == 0 ? new Glow(0, changed) : new Glow(towards / whole, changed - towards * towards / whole);
    }

    private boolean same(String what, BufferedImage image, BufferedImage plain, int margin) {
        String difference = difference(image, plain, margin);
        if (difference != null) {
            failures.add(what + difference);
        }
        return difference == null;
    }

    private static String difference(BufferedImage image, BufferedImage plain, int margin) {
        return difference(image, plain, margin, SAME_CHANNEL);
    }

    private static String difference(BufferedImage image, BufferedImage plain, int margin, int limit) {
        if (image.getWidth() != plain.getWidth() || image.getHeight() != plain.getHeight()) {
            return " is " + image.getWidth() + "x" + image.getHeight();
        }
        long same = 0;
        for (int y = margin; y < plain.getHeight() - margin; y++) {
            for (int x = margin; x < plain.getWidth() - margin; x++) {
                if (close(image.getRGB(x, y), plain.getRGB(x, y), limit)) {
                    same++;
                }
            }
        }
        double share = (double) same / ((plain.getWidth() - 2 * margin) * (plain.getHeight() - 2 * margin));
        return share >= SAME_SHARE ? null
                : String.format(" differs from the normal picture: only %.1f%% of it is the same", share * 100);
    }

    private static boolean close(int one, int other, int limit) {
        for (int shift = 0; shift <= 16; shift += 8) {
            if (Math.abs((one >> shift & 255) - (other >> shift & 255)) > limit) {
                return false;
            }
        }
        return true;
    }

    static BufferedImage resampled(BufferedImage image, int width, int height) {
        BufferedImage result = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                result.setRGB(x, y, image.getRGB(
                        (2 * x + 1) * image.getWidth() / (2 * width), (2 * y + 1) * image.getHeight() / (2 * height)));
            }
        }
        return result;
    }

    private static String name(Size size) {
        return (size.width() == null ? "window-size" : size.width() + "x" + size.height())
                + "-gui" + size.guiScale();
    }

    private static <T> T joined(CompletableFuture<T> answer) {
        try {
            return answer.join();
        } catch (CompletionException failure) {
            if (failure.getCause() instanceof SmokeException known) {
                throw known;
            }
            throw failure;
        }
    }

    private static BufferedImage decode(Screenshot shot) {
        try {
            BufferedImage image = ImageIO.read(new ByteArrayInputStream(shot.png()));
            if (image == null) {
                throw new SmokeException("the screenshot is not an image");
            }
            return image;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private void save(BufferedImage image, String name) {
        Path file = extra.resolve(name + ".png");
        try {
            Files.createDirectories(extra);
            ImageIO.write(image, "png", file.toFile());
        } catch (IOException e) {
            throw new SmokeException("cannot write " + file + ": " + e);
        }
    }
}
