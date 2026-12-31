package moe.vitamin.minecraft.mcp.smoke;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import javax.imageio.ImageIO;

final class RecordRun implements SmokeRun.Stage {

    record Frame(int millis, byte[] jpeg) {

        BufferedImage image() {
            try {
                BufferedImage image = ImageIO.read(new ByteArrayInputStream(jpeg));
                if (image == null) {
                    throw new SmokeException("the frame at " + millis + " ms is not a picture");
                }
                return image;
            } catch (IOException e) {
                throw new SmokeException("the frame at " + millis + " ms cannot be read: " + e);
            }
        }

        static List<Frame> all(byte[] recorded) {
            List<Frame> frames = new ArrayList<>();
            ByteBuffer bytes = ByteBuffer.wrap(recorded);
            while (bytes.hasRemaining()) {
                int millis = bytes.getInt();
                byte[] jpeg = new byte[bytes.getInt()];
                bytes.get(jpeg);
                frames.add(new Frame(millis, jpeg));
            }
            return frames;
        }
    }

    enum Shows { A, B, NEITHER }

    static final int[] POINTER = {496, 378};
    static final String INVENTORY = "key.keyboard.e";
    private static final String NO_ONE_USES = "key.keyboard.f9";
    private static final int MOST_A_SECOND = 30;
    private static final int MENU_TICKS = 20;
    private static final double LEAST_SHARE = 0.75;
    private static final double LEAST_KEPT = 0.4;
    private static final double[] BORDER = {0.3, 0.55};
    private static final int WIDTH = 1280;
    private static final int HEIGHT = 720;
    private static final int GIF_HEIGHT = 480;
    private static final int SAME_LENGTH = 60;
    private static final int TILE = 16;
    private static final int SAME_CHANNEL = 12;
    private static final double SAME_SHARE = 0.98;
    private static final int[] IN_THE_POINTER = {3, 8};
    private static final int[] ITS_OUTLINE = {0, 8};
    private static final int WHITE = 190;
    private static final int BLACK = 100;

    private final Judge judge;
    private final Camera camera;
    private final ClientControl client;
    private final Supplier<Mcp> servers;
    private final String instanceId;
    private final String format;
    private final VideoFile.Player player;
    private final Path extra;
    private final Duration hold;
    private final Map<String, Object> report = new LinkedHashMap<>();
    private final List<String> failures = new ArrayList<>();

    RecordRun(Spec spec, Camera camera, ClientControl client, Supplier<Mcp> servers, String instanceId,
            String format, VideoFile.Player player, Path extra, Duration hold) {
        this.judge = new Judge(spec);
        this.camera = camera;
        this.client = client;
        this.servers = servers;
        this.instanceId = instanceId;
        this.format = format;
        this.player = player;
        this.extra = extra;
        this.hold = hold;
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
            recorded();
            video();
        } catch (SmokeException | IllegalArgumentException failure) {
            failures.add(failure.getMessage());
        }
    }

    private void recorded() {
        camera.change("a");
        BufferedImage plain = image(client.screenshot());
        report.put("framesPerSecondBefore", framesPerSecond());
        report.put("started", client.record());
        long before = client.frame();
        report.put("framesPerSecondWhileRecording", framesPerSecond());
        border(client.window().image(), plain);
        play();
        long drawn = client.frame() - before;
        Map<String, Object> ended = client.stopRecording();
        closeTheMenu();
        report.put("ended", ended);
        List<Frame> frames = Frame.all(client.recorded((String) ended.get("id")));
        if (frames.isEmpty()) {
            throw new SmokeException("the recording has no frames");
        }
        times(ended, frames, drawn);
        pictures(frames, plain);
    }

    private void border(BufferedImage window, BufferedImage plain) {
        Map<String, Object> strength = new LinkedHashMap<>();
        report.put("borderWhileRecording", strength);
        for (WindowRun.Side side : WindowRun.Side.values()) {
            WindowRun.Glow red = WindowRun.glow(window, plain, side, WindowRun.RED);
            WindowRun.Glow orange = WindowRun.glow(window, plain, side, WindowRun.ORANGE);
            strength.put(side.name(), red.strength());
            expect(red.strength() >= BORDER[0] && red.strength() <= BORDER[1] && red.misfit() < orange.misfit(),
                    String.format("the border of a recording is not red on the %s: %s, and as orange %s", side, red,
                            orange));
        }
    }

    private void play() {
        camera.change("b");
        client.screenshot();
        client.screenshot(640, 360, 1);
        pause();
        client.input(List.of(press(INVENTORY), ticks(3),
                Map.of("type", "move", "x", POINTER[0], "y", POINTER[1]), ticks(MENU_TICKS)));
    }

    private void closeTheMenu() {
        client.input(List.of(press(INVENTORY), ticks(2)));
    }

    private void video() {
        camera.change("a");
        client.screenshot();
        try (Mcp mcp = servers.get()) {
            Map<String, Object> started = inspected(mcp, "record_start");
            report.put("record_start", started);
            expect(format.equals(started.get("format")), "record_start says the video will be a "
                    + started.get("format") + ", expected " + format + ": " + started.get("note"));
            pause();
            play();
            long asked = System.nanoTime();
            Map<String, Object> ended = inspected(mcp, "record_stop");
            report.put("record_stop millis", Duration.ofNanos(System.nanoTime() - asked).toMillis());
            report.put("record_stop", ended);
            closeTheMenu();
            watched(ended);
        }
    }

    private Map<String, Object> inspected(Mcp mcp, String what) {
        Mcp.Reply reply = mcp.call("client_inspect", Map.of("what", what, "client", instanceId));
        if (reply.error()) {
            throw new SmokeException(what + " failed: " + reply.text());
        }
        expect(reply.images().isEmpty(), what + " shows the model a picture");
        return Json.object(Json.parse(reply.text()));
    }

    private void watched(Map<String, Object> ended) {
        expect(format.equals(ended.get("format")), "the video is a " + ended.get("format") + ", expected " + format
                + ": " + ended.get("note"));
        expect("stopped".equals(ended.get("ended")), "the video ended as " + ended.get("ended"));
        Path file = Path.of((String) ended.get("file"));
        try {
            Files.createDirectories(extra);
            Files.copy(file, extra.resolve("video." + ended.get("format")), StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            throw new SmokeException("the video cannot be read: " + e);
        }
        int width = whole(ended, "width");
        int height = whole(ended, "height");
        expect(format.equals(VideoFile.GIF) ? height == GIF_HEIGHT : height == HEIGHT, "the video has " + width + "x"
                + height);
        VideoFile video = player.play(file, (String) ended.get("format"), width, height);
        report.put("videoMillis", video.millis());
        report.put("videoPictures", video.pictures());
        long millis = Math.round(((Number) ended.get("seconds")).doubleValue() * 1_000);
        expect(Math.abs(video.millis() - millis) <= SAME_LENGTH, "the video lasts " + video.millis() + " ms of "
                + millis);
        List<BufferedImage> samples = video.samples().parallelStream()
                .map(image -> WindowRun.resampled(image, WIDTH, HEIGHT)).toList();
        order("the video", samples.parallelStream().map(this::shows).toList());
        if (format.equals(VideoFile.MP4)) {
            pointer("the video", samples.getLast());
        }
    }

    private void times(Map<String, Object> ended, List<Frame> frames, long drawn) {
        expect("stopped".equals(ended.get("ended")), "the recording ended as " + ended.get("ended"));
        expect(frames.size() == whole(ended, "frames"), "the game says " + ended.get("frames") + " frames and sent "
                + frames.size());
        expect(frames.getFirst().millis() == 0, "the first frame is at " + frames.getFirst().millis() + " ms");
        int longest = 0;
        for (int i = 1; i < frames.size(); i++) {
            int gap = frames.get(i).millis() - frames.get(i - 1).millis();
            expect(gap > 0, "frame " + i + " comes " + gap + " ms after the one before");
            longest = Math.max(longest, gap);
        }
        report.put("longestGapMillis", longest);
        int millis = whole(ended, "millis");
        expect(frames.getLast().millis() <= millis, "the last frame is at " + frames.getLast().millis()
                + " ms of " + millis);
        double expected = Math.min(drawn, MOST_A_SECOND * millis / 1_000.0);
        int taken = frames.size() + whole(ended, "skipped");
        report.put("framesDrawnMeanwhile", drawn);
        report.put("shareOfTheFramesToTake", taken / expected);
        report.put("shareOfTheFramesKept", frames.size() / expected);
        expect(frames.size() >= LEAST_KEPT * expected, "only " + frames.size() + " of " + Math.round(expected)
                + " frames were kept");
        expect(taken >= LEAST_SHARE * expected, "the game took " + taken + " frames in " + millis + " ms and drew "
                + drawn);
        expect(frames.size() <= (MOST_A_SECOND + 1) * millis / 1_000.0 + 2, frames.size() + " frames in " + millis
                + " ms are more than " + MOST_A_SECOND + " a second");
    }

    private void pictures(List<Frame> frames, BufferedImage plain) {
        List<Shows> shown = frames.parallelStream().map(frame -> shows(frame.image())).toList();
        save(frames.getFirst(), "recorded-first");
        save(frames.get(Math.max(shown.lastIndexOf(Shows.B), 0)), "recorded-last-b");
        save(frames.getLast(), "recorded-menu");
        order("the recording", shown);
        double same = sameTiles(frames.getFirst().image(), plain);
        report.put("sameAsTheScreenshot", same);
        expect(same >= SAME_SHARE, String.format(
                "the first frame differs from the normal picture: only %.1f%% of it is the same", same * 100));
        pointer("the recording", frames.getLast().image());
    }

    private void order(String what, List<Shows> shown) {
        int firstB = shown.indexOf(Shows.B);
        int lastB = shown.lastIndexOf(Shows.B);
        Map<String, Object> counted = new LinkedHashMap<>();
        report.put("pictures of " + what, counted);
        counted.put("a", shown.stream().filter(Shows.A::equals).count());
        counted.put("b", shown.stream().filter(Shows.B::equals).count());
        counted.put("withTheMenu", shown.size() - 1 - lastB);
        expect(shown.getFirst() == Shows.A, "the first picture of " + what + " does not show set a");
        expect(shown.getLast() == Shows.NEITHER, "the last picture of " + what + " shows no open menu");
        if (firstB < 0) {
            failures.add("no picture of " + what + " shows set b");
            return;
        }
        expect(shown.lastIndexOf(Shows.A) < firstB, "set a comes again after set b in " + what);
        long others = shown.subList(firstB, lastB).stream().filter(Shows.NEITHER::equals).count();
        expect(others == 0, others + " pictures between the first and the last of set b in " + what
                + " show something else");
    }

    private void pointer(String what, BufferedImage menu) {
        int inside = menu.getRGB(POINTER[0] + IN_THE_POINTER[0], POINTER[1] + IN_THE_POINTER[1]);
        int outline = menu.getRGB(POINTER[0] + ITS_OUTLINE[0], POINTER[1] + ITS_OUTLINE[1]);
        String found = String.format("%06x in %06x", inside & 0xFFFFFF, outline & 0xFFFFFF);
        report.put("pointer of " + what, found);
        expect(darkest(inside) >= WHITE && brightest(outline) <= BLACK, "the last picture of " + what
                + " shows no pointer where it is: " + found);
    }

    static double sameTiles(BufferedImage image, BufferedImage plain) {
        if (image.getWidth() != plain.getWidth() || image.getHeight() != plain.getHeight()) {
            return 0;
        }
        int same = 0;
        int tiles = 0;
        for (int y = 0; y + TILE <= plain.getHeight(); y += TILE) {
            for (int x = 0; x + TILE <= plain.getWidth(); x += TILE) {
                double[] one = mean(image, x, y);
                double[] other = mean(plain, x, y);
                tiles++;
                if (Math.abs(one[0] - other[0]) <= SAME_CHANNEL && Math.abs(one[1] - other[1]) <= SAME_CHANNEL
                        && Math.abs(one[2] - other[2]) <= SAME_CHANNEL) {
                    same++;
                }
            }
        }
        return (double) same / tiles;
    }

    private static double[] mean(BufferedImage image, int left, int top) {
        double[] mean = new double[3];
        for (int y = top; y < top + TILE; y++) {
            for (int x = left; x < left + TILE; x++) {
                int rgb = image.getRGB(x, y);
                for (int channel = 0; channel < mean.length; channel++) {
                    mean[channel] += (rgb >> 16 - channel * 8 & 255) / (double) (TILE * TILE);
                }
            }
        }
        return mean;
    }

    private Shows shows(BufferedImage image) {
        return judge.mismatches(image, "a", SAME_CHANNEL).isEmpty() ? Shows.A
                : judge.mismatches(image, "b", SAME_CHANNEL).isEmpty() ? Shows.B : Shows.NEITHER;
    }

    private void expect(boolean holds, String otherwise) {
        if (!holds) {
            failures.add(otherwise);
        }
    }

    private double framesPerSecond() {
        client.input(List.of(press(NO_ONE_USES), ticks(1)));
        long from = System.nanoTime();
        long before = client.frame();
        pause();
        return (client.frame() - before) / ((System.nanoTime() - from) / 1e9);
    }

    private void pause() {
        try {
            Thread.sleep(hold);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new SmokeException("interrupted while recording");
        }
    }

    private static int darkest(int rgb) {
        return Math.min(rgb >> 16 & 255, Math.min(rgb >> 8 & 255, rgb & 255));
    }

    private static int brightest(int rgb) {
        return Math.max(rgb >> 16 & 255, Math.max(rgb >> 8 & 255, rgb & 255));
    }

    private static int whole(Map<String, Object> answer, String field) {
        if (answer.get(field) instanceof Number number) {
            return number.intValue();
        }
        throw new SmokeException("the recording has no " + field + ": " + answer);
    }

    private static Map<String, Object> press(String key) {
        return Map.of("type", "press", "key", key, "ticks", 1);
    }

    private static Map<String, Object> ticks(int ticks) {
        return Map.of("type", "wait", "ticks", ticks);
    }

    private void save(Frame frame, String name) {
        try {
            Files.createDirectories(extra);
            Files.write(extra.resolve(name + ".jpg"), frame.jpeg());
        } catch (IOException e) {
            throw new SmokeException("cannot write " + name + ": " + e);
        }
    }

    private static BufferedImage image(Screenshot shot) {
        try {
            return ImageIO.read(new ByteArrayInputStream(shot.png()));
        } catch (IOException e) {
            throw new SmokeException("the screenshot cannot be read: " + e);
        }
    }
}
