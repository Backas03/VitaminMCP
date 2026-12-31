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

    private RecordRun check(Consumer<FakeFilm> fault) throws IOException {
        FakeTransport transport = new FakeTransport();
        try (FakeClient client = new FakeClient(number -> Screens.normal(transport.shown));
                ClientControl control = client.control()) {
            FakeFilm film = new FakeFilm(() -> transport.shown, () -> client.openScreen != null);
            client.film = film;
            fault.accept(film);
            RecordRun run = new RecordRun(Screens.spec(), new DirectCamera(Screens.spec(), transport, control),
                    control, out.resolve("extra"), Duration.ofMillis(20));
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
        for (String name : List.of("recorded-first", "recorded-last-b", "recorded-menu")) {
            assertTrue(Files.isRegularFile(out.resolve("extra").resolve(name + ".jpg")), name);
        }
        assertEquals(1.0, (double) run.report().get("shareOfTheFramesToTake"), 0.2);
    }

    @Test
    void failsWhenThePicturesAreNotWhatTheWindowShowed() throws IOException {
        fails("the first frame does not show set a", film -> film.upsideDown = true);
        fails("no frame shows set b", film -> film.frozen = true);
        fails("the first frame differs from the normal picture", film -> film.bordered = true);
        fails("between the first and the last of set b show something else", film -> film.showsTheOtherSize = true);
        fails("the last frame shows no pointer where it is", film -> film.withoutPointer = true);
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

        FakeFilm(Supplier<String> set, BooleanSupplier menu) {
            this.set = set;
            this.menu = menu;
        }

        synchronized ClientControl.Response start() {
            if (refusal != null) {
                return new ClientControl.Response(409, Json.write(Map.of("error", refusal, "message", refusal)));
            }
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
            shoot(6);
            running = false;
            return answer(ended);
        }

        private void shoot(int count) {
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
            answer.put("skipped", 0);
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
