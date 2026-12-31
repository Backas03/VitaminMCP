package moe.vitamin.minecraft.mcp.smoke;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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
    private static final int MOST_A_SECOND = 30;
    private static final int MENU_TICKS = 20;
    private static final double LEAST_SHARE = 0.75;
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
    private final Path extra;
    private final Duration hold;
    private final Map<String, Object> report = new LinkedHashMap<>();
    private final List<String> failures = new ArrayList<>();

    RecordRun(Spec spec, Camera camera, ClientControl client, Path extra, Duration hold) {
        this.judge = new Judge(spec);
        this.camera = camera;
        this.client = client;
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
        } catch (SmokeException failure) {
            failures.add(failure.getMessage());
        }
    }

    private void recorded() {
        camera.change("a");
        BufferedImage plain = image(client.screenshot());
        report.put("framesPerSecondBefore", framesPerSecond());
        report.put("started", client.record());
        double pace = framesPerSecond();
        report.put("framesPerSecondWhileRecording", pace);
        camera.change("b");
        client.screenshot();
        client.screenshot(640, 360, 1);
        pause();
        client.input(List.of(press(INVENTORY), ticks(3),
                Map.of("type", "move", "x", POINTER[0], "y", POINTER[1]), ticks(MENU_TICKS)));
        Map<String, Object> ended = client.stopRecording();
        client.input(List.of(press(INVENTORY), ticks(2)));
        report.put("ended", ended);
        List<Frame> frames = Frame.all(client.recorded((String) ended.get("id")));
        if (frames.isEmpty()) {
            throw new SmokeException("the recording has no frames");
        }
        times(ended, frames, pace);
        pictures(frames, plain);
    }

    private void times(Map<String, Object> ended, List<Frame> frames, double pace) {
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
        double expected = Math.min(MOST_A_SECOND, pace) * millis / 1_000;
        double taken = frames.size() + whole(ended, "skipped");
        report.put("shareOfTheFramesToTake", taken / expected);
        expect(taken >= LEAST_SHARE * expected, String.format(
                "the game took %.0f frames in %d ms and drew %.1f a second", taken, millis, pace));
        expect(frames.size() <= (MOST_A_SECOND + 1) * millis / 1_000.0 + 2, frames.size() + " frames in " + millis
                + " ms are more than " + MOST_A_SECOND + " a second");
    }

    private void pictures(List<Frame> frames, BufferedImage plain) {
        List<Shows> shown = frames.parallelStream().map(frame -> shows(frame.image())).toList();
        int firstB = shown.indexOf(Shows.B);
        int lastB = shown.lastIndexOf(Shows.B);
        report.put("framesOfA", shown.stream().filter(Shows.A::equals).count());
        report.put("framesBetweenAAndB", firstB < 0 ? null : firstB - 1 - shown.lastIndexOf(Shows.A));
        report.put("framesOfB", shown.stream().filter(Shows.B::equals).count());
        report.put("framesWithTheMenu", shown.size() - 1 - lastB);
        save(frames.getFirst(), "recorded-first");
        save(frames.get(Math.max(lastB, 0)), "recorded-last-b");
        save(frames.getLast(), "recorded-menu");
        expect(shown.getFirst() == Shows.A, "the first frame does not show set a: "
                + judge.mismatches(frames.getFirst().image(), "a", SAME_CHANNEL));
        expect(firstB > 0, "no frame shows set b");
        if (firstB > 0) {
            expect(shown.lastIndexOf(Shows.A) < firstB, "set a comes again after set b");
            long others = shown.subList(firstB, lastB).stream().filter(Shows.NEITHER::equals).count();
            expect(others == 0, others + " frames between the first and the last of set b show something else");
        }
        double same = sameTiles(frames.getFirst().image(), plain);
        report.put("sameAsTheScreenshot", same);
        expect(same >= SAME_SHARE, String.format(
                "the first frame differs from the normal picture: only %.1f%% of it is the same", same * 100));
        pointer(frames.getLast().image());
    }

    private void pointer(BufferedImage menu) {
        expect(shows(menu) == Shows.NEITHER, "the last frame shows no open menu");
        int inside = menu.getRGB(POINTER[0] + IN_THE_POINTER[0], POINTER[1] + IN_THE_POINTER[1]);
        int outline = menu.getRGB(POINTER[0] + ITS_OUTLINE[0], POINTER[1] + ITS_OUTLINE[1]);
        report.put("pointer", String.format("%06x in %06x", inside & 0xFFFFFF, outline & 0xFFFFFF));
        expect(darkest(inside) >= WHITE && brightest(outline) <= BLACK, "the last frame shows no pointer where it is: "
                + report.get("pointer"));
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
