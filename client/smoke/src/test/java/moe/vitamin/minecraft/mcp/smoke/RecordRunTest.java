package moe.vitamin.minecraft.mcp.smoke;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class RecordRunTest {

    @TempDir
    Path out;

    private String expected = VideoFile.MP4;

    private RecordRun check(Consumer<FakeFilm> fault) throws IOException {
        FakeTransport transport = new FakeTransport();
        try (FakeClient client = new FakeClient(number -> Screens.normal(transport.shown));
                ClientControl control = client.control()) {
            FakeFilm film = new FakeFilm(() -> transport.shown, () -> client.openScreen != null);
            client.film = film;
            fault.accept(film);
            FakeMcp mcp = new FakeMcp(out, session -> null);
            mcp.inspects = arguments -> {
                assertEquals(client.instanceId, arguments.get("client"));
                return film.inspected((String) arguments.get("what"), out.resolve("made.video"));
            };
            RecordRun run = new RecordRun(Screens.spec(), new DirectCamera(Screens.spec(), transport, control),
                    control, () -> mcp, client.instanceId, expected, (file, format, width, height) -> film.played(),
                    out.resolve("extra"), Duration.ofMillis(20));
            run.afterCaptures();
            return run;
        }
    }

    private void fails(String because, Consumer<FakeFilm> fault) throws IOException {
        RecordRun run = check(fault);
        assertFalse(run.passed(), "nothing failed");
        assertTrue(Json.array(run.report().get("failures")).stream().map(String::valueOf)
                .anyMatch(failure -> failure.contains(because)), run.report().toString());
    }

    @Test
    void passesAndKeepsThreePictures() throws IOException {
        RecordRun run = check(film -> {
        });
        assertTrue(run.passed(), run.report().toString());
        for (String name : List.of("recorded-first.jpg", "recorded-last-b.jpg", "recorded-menu.jpg", "video.mp4")) {
            assertTrue(Files.isRegularFile(out.resolve("extra").resolve(name)), name);
        }
        assertEquals(1.0, (double) run.report().get("shareOfTheFramesToTake"), 0.2);
    }

    @Test
    void failsWhenThePicturesAreNotWhatTheWindowShowed() throws IOException {
        fails("the first picture of the recording does not show set a", film -> film.upsideDown = true);
        fails("no picture of the recording shows set b", film -> film.frozen = true);
        fails("the first frame differs from the normal picture", film -> film.bordered = true);
        fails("pictures between the first and the last of set b in the recording show something else", film -> film.showsTheOtherSize = true);
        fails("the last picture of the recording shows no pointer where it is", film -> film.withoutPointer = true);
    }

    @Test
    void failsWhenThePersonCannotSeeThatItRecords() throws IOException {
        fails("the border of a recording is not red on the LEFT", film -> film.hidden = true);
    }

    @Test
    void failsWhenMostPicturesWereLost() throws IOException {
        fails("frames were kept", film -> {
            film.step = 100;
            film.skipped = 60;
            film.drawnBetween = 50;
        });
    }

    @Test
    void failsWhenTheTimesAreWrong() throws IOException {
        fails("the first frame is at 7 ms", film -> film.first = 7);
        fails("ms after the one before", film -> film.step = 0);
        fails("are more than 30 a second", film -> film.step = 5);
        fails("the game took", film -> film.step = 200);
        fails("the last frame is at", film -> film.tail = -500);
    }

    @Test
    void failsWhenTheRecordingIsNotWhatTheGameSays() throws IOException {
        fails("the recording ended as failed", film -> film.ended = "failed");
        fails("frames and sent", film -> film.lost = 3);
        fails("the recording has no frames", film -> film.empty = true);
        fails("not_rendering", film -> film.refusal = "not_rendering");
    }

    @Test
    void passesWithAGifWhereThereIsNoFfmpeg() throws IOException {
        expected = VideoFile.GIF;
        RecordRun run = check(film -> film.format = "gif");
        assertTrue(run.passed(), run.report().toString());
        assertTrue(Files.isRegularFile(out.resolve("extra").resolve("video.gif")));
    }

    @Test
    void failsWhenTheVideoIsNotWhatWasRecorded() throws IOException {
        fails("record_start says the video will be a gif, expected mp4: no ffmpeg", film -> film.format = "gif");
        fails("the video lasts", film -> film.videoIsShorterBy = 100);
        fails("the last picture of the video shows no pointer where it is", film -> film.videoHasNoPointer = true);
        fails("the first picture of the video does not show set a", film -> film.videoStartsLate = true);
        fails("the last picture of the video shows no open menu", film -> film.videoStopsEarly = true);
        fails("record_stop failed: not_recording", film -> film.stopFails = true);
        fails("record_stop shows the model a picture", film -> film.showsTheModel = true);
        fails("the video has 640x360", film -> film.videoHeight = 360);
        fails("the video ended as time_limit", film -> film.videoEnded = "time_limit");
    }

    static final class FakeFilm {
        private final Supplier<String> set;
        private final BooleanSupplier menu;
        private final List<RecordRun.Frame> frames = new ArrayList<>();
        private boolean running;
        private boolean upsideDown;
        private boolean frozen;
        private boolean bordered;
        private boolean showsTheOtherSize;
        private boolean withoutPointer;
        private boolean empty;
        private int first;
        private int step = 33;
        private int tail = 10;
        private int lost;
        private int at;
        private String ended = "stopped";
        private String refusal;
        private String startedWith;
        private String format = "mp4";
        private String videoEnded = "stopped";
        private boolean videoHasNoPointer;
        private boolean hidden;
        private int skipped;
        private int drawnBetween;
        private boolean videoStartsLate;
        private boolean videoStopsEarly;
        private boolean stopFails;
        private boolean showsTheModel;
        private int videoIsShorterBy;
        private int videoHeight;
        private int drawn;

        FakeFilm(Supplier<String> set, BooleanSupplier menu) {
            this.set = set;
            this.menu = menu;
        }

        synchronized boolean showsItRecords() {
            return running && !hidden;
        }

        synchronized int drawnSinceAsked() {
            int since = drawn + drawnBetween;
            drawn = 0;
            return since;
        }

        synchronized ClientControl.Response start() {
            if (refusal != null) {
                return new ClientControl.Response(409, Json.write(Map.of("error", refusal, "message", refusal)));
            }
            frames.clear();
            drawn = 0;
            running = true;
            startedWith = set.get();
            at = first;
            shoot(1);
            return answer(null);
        }

        synchronized void seen(boolean resized) {
            if (running) {
                shoot(6);
                if (resized && showsTheOtherSize) {
                    add(Screens.normal(set.get()), true);
                }
            }
        }

        synchronized ClientControl.Response stop() {
            if (running) {
                shoot(6);
            }
            running = false;
            return answer(ended);
        }

        synchronized void leavesTheServer() {
            stopsAs("left_server");
            running = false;
        }

        synchronized void stopsAs(String reason) {
            ended = reason;
        }

        synchronized Mcp.Reply inspected(String what, Path file) {
            Map<String, Object> answer = new LinkedHashMap<>(Map.of("format", format, "note", "no ffmpeg"));
            if (what.equals("record_start")) {
                withoutPointer = videoHasNoPointer;
                start();
                return FakeMcp.text(answer);
            }
            assertEquals("record_stop", what);
            if (stopFails) {
                return new Mcp.Reply(true, "not_recording: nobody", List.of());
            }
            stop();
            try {
                Files.writeString(file, "a video");
            } catch (IOException e) {
                throw new AssertionError(e);
            }
            int height = videoHeight > 0 ? videoHeight : format.equals("gif") ? 480 : 720;
            answer.putAll(Map.of("file", file.toString(), "ended", videoEnded, "seconds", (at - step + tail) / 1_000.0,
                    "width", height * 16 / 9, "height", height));
            Mcp.Reply reply = FakeMcp.text(answer);
            return showsTheModel
                    ? new Mcp.Reply(false, reply.text(), List.of(new Mcp.Image("image/png", new byte[1]))) : reply;
        }

        synchronized VideoFile played() {
            List<BufferedImage> pictures = frames.stream().map(RecordRun.Frame::image).toList();
            return new VideoFile(pictures.size(), at - step + tail - videoIsShorterBy,
                    pictures.subList(videoStartsLate ? 8 : 0, pictures.size() - (videoStopsEarly ? 6 : 0)));
        }

        private void shoot(int count) {
            drawn += count;
            for (int i = 0; i < count; i++) {
                add(Screens.normal(frozen ? startedWith : set.get()), false);
            }
        }

        private void add(BufferedImage picture, boolean odd) {
            BufferedImage image = new BufferedImage(1280, 720, BufferedImage.TYPE_INT_RGB);
            Graphics2D paint = image.createGraphics();
            if (upsideDown) {
                paint.drawImage(picture, 0, 720, 1280, -720, null);
            } else {
                paint.drawImage(picture, odd ? 200 : 0, 0, null);
            }
            if (bordered) {
                paint.setColor(new Color(217, 119, 87));
                paint.fillRect(0, 0, 40, 720);
            }
            if (menu.getAsBoolean()) {
                paint.setColor(new Color(198, 198, 198));
                paint.fillRect(400, 200, 480, 400);
                if (!withoutPointer) {
                    paint.setColor(Color.BLACK);
                    paint.fillRect(RecordRun.POINTER[0] - 2, RecordRun.POINTER[1], 14, 20);
                    paint.setColor(Color.WHITE);
                    paint.fillRect(RecordRun.POINTER[0] + 2, RecordRun.POINTER[1] + 4, 6, 10);
                }
            }
            paint.dispose();
            frames.add(new RecordRun.Frame(at, Screens.jpeg(image)));
            at += step;
        }

        private ClientControl.Response answer(String reason) {
            Map<String, Object> answer = Fixtures.read(reason == null ? "recording-running" : "recording-ended");
            answer.put("ended", reason);
            answer.put("frames", frames.size());
            answer.put("skipped", skipped);
            answer.put("millis", at - step + tail);
            return new ClientControl.Response(200, Json.write(answer));
        }

        synchronized byte[] bytes() throws IOException {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            DataOutputStream out = new DataOutputStream(bytes);
            for (RecordRun.Frame frame : empty ? List.<RecordRun.Frame>of() : frames.subList(0, frames.size() - lost)) {
                out.writeInt(frame.millis());
                out.writeInt(frame.jpeg().length);
                out.write(frame.jpeg());
            }
            return bytes.toByteArray();
        }
    }
}
