package moe.vitamin.minecraft.mcp.smoke;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.function.Consumer;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class WindowRunTest {

    @TempDir
    Path out;

    private Duration fades = Duration.ofSeconds(10);

    private WindowRun check(Consumer<FakeClient> fault) throws IOException {
        try (FakeClient client = new FakeClient(number -> Screens.normal("a"));
                ClientControl control = client.control()) {
            fault.accept(client);
            FakeTransport transport = new FakeTransport();
            WindowRun run = new WindowRun(Screens.spec(), new DirectCamera(Screens.spec(), transport, control),
                    control, out.resolve("extra"), Duration.ofSeconds(5), fades);
            run.afterCaptures();
            assertEquals("a", transport.shown);
            return run;
        }
    }

    private void fails(String because, Consumer<FakeClient> fault) throws IOException {
        WindowRun run = check(fault);
        assertFalse(run.passed(), "nothing failed");
        assertTrue(Json.array(run.report().get("failures")).stream().map(String::valueOf)
                .anyMatch(failure -> failure.contains(because)), run.report().toString());
    }

    @Test
    void passesAndKeepsThePicturesOfTheWindow() throws IOException {
        WindowRun run = check(client -> {
        });
        assertTrue(run.passed(), run.report().toString());
        assertEquals(1, run.report().get("window-size-gui24 tries"));
        for (String name : new String[] {"window-watched", "window-in-control", "window-left-alone",
                "2560x1440-gui4", "window-size-gui24"}) {
            assertTrue(Files.isRegularFile(out.resolve("extra").resolve(name + ".png")), name);
        }
        BufferedImage large = ImageIO.read(out.resolve("extra").resolve("3840x2160-gui6.png").toFile());
        assertEquals(3840, large.getWidth());
    }

    @Test
    void passesWhenTheGameHasBecomeBrighterMeanwhile() throws IOException {
        WindowRun run = check(client -> client.brightensOnceLeftAlone = true);
        assertTrue(run.passed(), run.report().toString());
    }

    @Test
    void passesWhenTheGameDrawsTooSlowlyToSettleInALargeSize() throws IOException {
        WindowRun run = check(client -> client.framesOfAPictureThatNeverSettles = 9);
        assertTrue(run.passed(), run.report().toString());
        assertEquals("9 frames in 8000 millis", run.report().get("3840x2160-gui6 unsettled"));
        assertFalse(run.report().containsKey("640x360-gui1 unsettled"));
    }

    @Test
    void failsWhenALargeSizeNeverSettlesThoughTheGameDrawsFastEnough() throws IOException {
        fails("3840x2160 at GUI scale 6: settled is false, waiting for [frames]",
                client -> client.framesOfAPictureThatNeverSettles = 11);
    }

    @Test
    void failsWhenASizeNoLargerThanTheWindowDoesNotSettle() throws IOException {
        fails("640x360 at GUI scale 1: settled is false", client -> {
            client.framesOfAPictureThatNeverSettles = 9;
            client.settlesUpToWidth = 0;
        });
    }

    @Test
    void failsWhenSmallChangesAddUp() throws IOException {
        fails("the last screenshot against the first", client -> client.darkerAfterEverySize = 0.03);
    }

    @Test
    void failsWithoutABorderOrWithOneThatDoesNotTellControlApart() throws IOException {
        fails("in control has a strength of", client -> client.glowInControl = 0);
        fails("in control has a strength of", client -> client.glowInControl = client.glowAfterALook);
        fails("after a screenshot has a strength of", client -> client.glowAfterALook = 0);
        fails("on the LEFT", client -> client.everyBorderSideButTheLeft = true);
    }

    @Test
    void failsWhenTheBorderIsInTheScreenshots() throws IOException {
        fails("a screenshot in control", client -> client.borderIsInScreenshotsInControl = true);
    }

    @Test
    void failsWhenTheBorderNeverGoesAway() throws IOException {
        fades = Duration.ofMillis(300);
        fails("waiting for the border to go away", client -> client.borderStaysFor = Integer.MAX_VALUE);
    }

    @Test
    void failsWhenThePictureHasAnotherSizeThanAskedFor() throws IOException {
        fails("the picture is 1280x720", client -> client.ignoresTheSize = true);
        fails("the game used 2, expected 4", client -> client.ignoresTheGuiScale = true);
    }

    @Test
    void failsWhenTheWindowShowsTheOtherSizeOrTheGameStaysThere() throws IOException {
        fails("the window while the game draws 640x360", client -> client.windowShowsTheOtherSize = true);
        fails("the screenshot after 640x360", client -> client.staysAtTheOtherSize = true);
        fails("while the game drew 640x360", client -> client.hidesTheOtherSize = true);
    }
}
