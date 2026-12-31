package moe.vitamin.minecraft.mcp.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.awt.Color;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import moe.vitamin.minecraft.mcp.contract.client.RecordedFrame;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class FfmpegTest {

    private static final CompletableFuture<Void> NEVER = new CompletableFuture<>();

    @TempDir
    Path temp;

    private final Map<String, String> environment = new HashMap<>();
    private final Ffmpeg ffmpeg = StandInFfmpeg.with(environment::get);

    @Test
    void takesTheFirstOnThePathThatHasLibx264() throws IOException {
        StandInFfmpeg.in(temp.resolve("first"), StandInFfmpeg.WITHOUT_LIBX264);
        Path second = StandInFfmpeg.in(temp.resolve("second"), StandInFfmpeg.WORKS);
        StandInFfmpeg.in(temp.resolve("third"), StandInFfmpeg.WORKS);
        path(temp.resolve("none").toString(), temp.resolve("first").toString(),
                '"' + temp.resolve("second").toString() + '"', temp.resolve("third").toString());

        assertEquals(new Ffmpeg.Found(second, null), ffmpeg.find());
    }

    @Test
    void looksInNoFolderThatAProjectBringsAlong() throws IOException {
        Path here = Path.of("").toAbsolutePath();
        Path nested = Files.createTempDirectory(
                Files.createDirectories(here.resolve("build").resolve("tmp")), "path");
        Path beside = here.resolve("ffmpeg");
        try {
            StandInFfmpeg.in(nested, StandInFfmpeg.WORKS);
            StandInFfmpeg.in(here, StandInFfmpeg.WORKS);
            Path tools = temp.resolve("project").resolve("node_modules").resolve(".bin");
            StandInFfmpeg.in(tools, StandInFfmpeg.WORKS);
            path("", ".", here.toString(), here.relativize(nested).toString(), "\0",
                    tools.toString());
            assertNotFound();

            path(nested.toString());
            assertEquals(nested.resolve("ffmpeg"), ffmpeg.find().program());
        } finally {
            Files.deleteIfExists(beside);
            Files.deleteIfExists(nested.resolve("ffmpeg"));
            Files.deleteIfExists(nested);
        }
    }

    @Test
    void theOneNamedInTheSettingIsTakenAndNoOtherWhenItDoesNotWork() throws IOException {
        Path onThePath = StandInFfmpeg.in(temp.resolve("path"), StandInFfmpeg.WORKS);
        Path named = StandInFfmpeg.in(temp.resolve("named"), StandInFfmpeg.WITHOUT_LIBX264);
        path(onThePath.getParent().toString());

        environment.put(Ffmpeg.SETTING, named.toString());
        assertNote("VITAMINMCP_FFMPEG=" + named + " has no libx264, so the video is a GIF with fewer pixels and only 10 pictures a second. "
                + "With that corrected and this MCP server restarted it is an MP4.");
        environment.put(Ffmpeg.SETTING, "ffmpeg");
        assertNote("VITAMINMCP_FFMPEG=ffmpeg is not an absolute path, so ");
        environment.put(Ffmpeg.SETTING, temp.resolve("gone").toString());
        assertNote("VITAMINMCP_FFMPEG=" + temp.resolve("gone") + " is not there, so ");

        Files.writeString(named, StandInFfmpeg.WORKS);
        environment.put(Ffmpeg.SETTING, named.toString());
        assertEquals(new Ffmpeg.Found(named, null), ffmpeg.find());
    }

    @Test
    void onlyASuccessIsRememberedAndOnlyWhileTheProgramIsThere() throws IOException {
        assertNotFound();
        Path program = StandInFfmpeg.in(temp.resolve("path"), StandInFfmpeg.WORKS);
        path(program.getParent().toString());
        assertEquals(program, ffmpeg.find().program());

        path();
        assertEquals(program, ffmpeg.find().program());
        Files.delete(program);
        assertNotFound();
    }

    @Test
    void oneThatDoesNotAnswerIsNotTakenAndIsKilled() throws Exception {
        Path program = StandInFfmpeg.in(temp.resolve("path"), StandInFfmpeg.NEVER_ANSWERS);
        path(program.getParent().toString());

        assertNull(StandInFfmpeg.with(environment::get, Duration.ofSeconds(3), Duration.ZERO)
                .find().program());
        assertNoneLeft(program);
    }

    @Test
    void isCalledByTheNameItHasOnThatSystem() throws IOException {
        Path windows = Files.writeString(temp.resolve("ffmpeg.exe"), StandInFfmpeg.WORKS);
        path(temp.toString());

        assertNotFound();
        assertEquals(windows, new Ffmpeg(environment::get, "Windows 11", StandInFfmpeg::command,
                Duration.ofMinutes(1), Duration.ofMinutes(1)).find().program());
    }

    @Test
    void getsEveryPictureOfTheVideo() throws IOException {
        Path video = temp.resolve("video");
        encode(StandInFfmpeg.WORKS, video, Duration.ofMinutes(1));

        assertEquals("30 pictures", Files.readString(video));
    }

    @Test
    void saysWhatItSaidFirstWhenItFails() throws IOException {
        assertEquals(StandInFfmpeg.SAID, assertThrows(IOException.class, () -> encode(
                StandInFfmpeg.FAILS, temp.resolve("video"), Duration.ofMinutes(1))).getMessage());
        assertEquals("it ended with exit code 3", assertThrows(IOException.class, () -> encode(
                StandInFfmpeg.FAILS_SILENTLY, temp.resolve("video"), Duration.ofMinutes(1)))
                .getMessage());
    }

    @Test
    void isKilledWithWhatItStartedWhenItTakesTooLong() throws Exception {
        assertEquals("it was not done after 4 seconds", assertThrows(IOException.class,
                () -> encode(StandInFfmpeg.HANGS, temp.resolve("video"), Duration.ofSeconds(4)))
                .getMessage());
        assertNoneLeft(temp.resolve(StandInFfmpeg.HANGS).resolve("ffmpeg"));
    }

    @Test
    void theRealOneMakesAVideoWithTheSameLengthAndColours() throws Exception {
        Path real = new Ffmpeg().find().program();
        assumeTrue(real != null, "there is no ffmpeg with libx264 here");
        Color[] colours = {new Color(200, 40, 40), new Color(40, 180, 60), new Color(50, 60, 210),
            new Color(230, 230, 230), new Color(128, 100, 20)};
        List<RecordedFrame> film = Film.of(320, 180, 200, colours);
        Path video = temp.resolve("video.tmp");

        new Ffmpeg().encode(real, new Timeline(new Film(film), 30, 1_500), video, NEVER);

        byte[] rgb = decoded(real, video);
        int picture = 320 * 180 * 3;
        assertEquals(45 * picture, rgb.length);
        for (int tick = 0; tick < 45; tick++) {
            Color expected = colours[Math.min(4, tick / 6)];
            int at = tick * picture + (90 * 320 + 160) * 3;
            int[] shown = {rgb[at] & 0xFF, rgb[at + 1] & 0xFF, rgb[at + 2] & 0xFF};
            int[] wanted = {expected.getRed(), expected.getGreen(), expected.getBlue()};
            for (int channel = 0; channel < 3; channel++) {
                assertTrue(Math.abs(shown[channel] - wanted[channel]) <= 6, "tick " + tick + ": "
                        + List.of(shown[0], shown[1], shown[2]) + " instead of " + expected);
            }
        }
    }

    private byte[] decoded(Path real, Path video) throws Exception {
        Path raw = temp.resolve("video.rgb");
        Process process = new ProcessBuilder(real.toString(), "-v", "error", "-i",
                video.toString(), "-vf", "scale=in_color_matrix=bt709:in_range=tv",
                "-f", "rawvideo", "-pix_fmt", "rgb24", "-y", raw.toString())
                .redirectErrorStream(true).start();
        process.getOutputStream().close();
        String said = new String(process.getInputStream().readAllBytes());
        assertEquals(0, process.waitFor(), said);
        assertEquals("", said);
        return Files.readAllBytes(raw);
    }

    private void encode(String behaviour, Path into, Duration limit) throws IOException {
        Path program = StandInFfmpeg.in(temp.resolve(behaviour), behaviour);
        List<RecordedFrame> film = Film.of(640, 360, 100, Color.RED, Color.GREEN, Color.BLUE);
        StandInFfmpeg.with(environment::get, limit, limit).encode(
                program, new Timeline(new Film(film), 30, 1_000), into, NEVER);
    }

    static void assertNoneLeft(Path program) throws Exception {
        for (ProcessHandle left : StandInFfmpeg.hanging(program)) {
            left.onExit().get(10, TimeUnit.SECONDS);
        }
        assertEquals(List.of(), StandInFfmpeg.hanging(program));
    }

    private void path(String... folders) {
        environment.put("PATH", String.join(File.pathSeparator, folders));
    }

    private void assertNotFound() {
        assertNote("No ffmpeg with libx264 was found, so the video is a GIF with fewer pixels and only 10 pictures a second. "
                + "With ffmpeg installed and this MCP server restarted it is an MP4.");
    }

    private void assertNote(String starts) {
        Ffmpeg.Found found = ffmpeg.find();
        assertNull(found.program());
        assertTrue(found.note().startsWith(starts), found.note());
    }
}
