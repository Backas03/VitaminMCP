package moe.vitamin.minecraft.mcp.smoke;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class JudgeTest {

    private static final Spec.Rect GLYPH = new Spec.Rect(576, 280, 128, 128);

    private final Judge judge = new Judge(Screens.spec());

    @TempDir
    Path directory;

    @BeforeAll
    static void writeSamples() throws IOException {
        Path samples = Files.createDirectories(Path.of("build", "samples"));
        Screens.save(Screens.normal("a"), samples.resolve("00-a.png"));
        Screens.save(Screens.normal("b"), samples.resolve("01-b.png"));
    }

    private void assertMatches(BufferedImage image, String set) {
        assertEquals(List.of(), judge.mismatches(image, set));
    }

    private void assertRejected(BufferedImage image, String set, String mentioned) {
        List<String> mismatches = judge.mismatches(image, set);
        assertTrue(mismatches.stream().anyMatch(line -> line.contains(mentioned)), mismatches.toString());
    }

    @Test
    void acceptsTheExpectedScreenOfSetA() {
        assertMatches(Screens.normal("a"), "a");
    }

    @Test
    void acceptsTheExpectedScreenOfSetB() {
        assertMatches(Screens.normal("b"), "b");
    }

    @Test
    void acceptsSmallCompressionAndRendererNoise() {
        assertMatches(Screens.noisy(Screens.normal("a"), 1), "a");
    }

    @Test
    void rejectsABlackScreen() {
        assertRejected(Screens.solid(Color.BLACK, 1280, 720), "a", "gui region");
    }

    @Test
    void rejectsAWhiteScreen() {
        assertRejected(Screens.solid(Color.WHITE, 1280, 720), "a", "gui region");
    }

    @Test
    void rejectsATransparentScreen() {
        assertRejected(Screens.solid(new Color(0, 0, 0, 0), 1280, 720), "a", "gui region");
    }

    @Test
    void rejectsRightColoursThatAreTransparent() {
        BufferedImage image = Screens.copy(Screens.normal("a"));
        for (int y = 0; y < 720; y++) {
            for (int x = 0; x < 1280; x++) {
                image.setRGB(x, y, image.getRGB(x, y) & 0x00FFFFFF);
            }
        }
        assertRejected(image, "a", "alpha 0");
    }

    @Test
    void rejectsThePreviousColourSet() {
        assertRejected(Screens.normal("a"), "b", "world sample");
    }

    @Test
    void rejectsACurrentGuiOverAPreviousWorld() {
        BufferedImage image = Screens.screen("b", "a", 70);
        assertEquals(48, judge.mismatches(image, "b").size());
        assertRejected(image, "b", "world sample");
    }

    @Test
    void rejectsACurrentWorldUnderAPreviousGui() {
        List<String> mismatches = judge.mismatches(Screens.screen("a", "b", 70), "b");
        assertEquals(1, mismatches.size());
        assertTrue(mismatches.get(0).startsWith("gui region"));
    }

    @Test
    void rejectsAScrambledGrid() {
        BufferedImage image = Screens.normal("a");
        BufferedImage shifted = Screens.copy(image);
        for (int y = 0; y < 720; y++) {
            for (int x = 0; x < 1280; x++) {
                shifted.setRGB(x, y, image.getRGB((x + 64) % 1280, y));
            }
        }
        Screens.fill(shifted, GLYPH, new Color(230, 0, 126));
        assertRejected(shifted, "a", "world sample");
    }

    @Test
    void rejectsBlackTerrain() {
        BufferedImage image = Screens.solid(Color.BLACK, 1280, 720);
        Screens.fill(image, GLYPH, new Color(230, 0, 126));
        assertEquals(48, judge.mismatches(image, "a").size());
    }

    @Test
    void rejectsATitleScreen() {
        assertRejected(Screens.titleScreen(), "a", "gui region");
        assertRejected(Screens.titleScreen(), "a", "world sample");
    }

    @Test
    void rejectsADifferentImageSize() {
        assertRejected(Screens.solid(Color.BLACK, 854, 480), "a", "size 854x480, expected 1280x720");
    }

    @Test
    void rejectsWorldHuesOffByElevenDegrees() {
        assertRejected(Screens.hueRotated(Screens.normal("a"), 11, GLYPH), "a", "world sample");
    }

    @Test
    void acceptsWorldHuesOffByEightDegrees() {
        assertMatches(Screens.hueRotated(Screens.normal("a"), 8, GLYPH), "a");
    }

    @Test
    void rejectsTheWiderViewOfAFlyingPlayer() {
        assertRejected(Screens.screen("a", "a", 77), "a", "world sample");
    }

    @Test
    void namesTheImagePositionAndExpectedColour() {
        Screens.save(Screens.normal("a"), directory.resolve("03-b.png"));
        Judge.Verdict verdict = judge.judge(directory);
        String output = String.join("\n", verdict.messages());
        assertEquals(1, verdict.exitCode());
        assertTrue(output.contains("03-b.png"), output);
        assertTrue(output.contains("the screen shows set a"), output);
        assertTrue(output.contains("world sample 158,135: expected blue hue 228.6, got rgb(224,48,48)"), output);
    }

    @Test
    void exitsZeroAndWritesAJsonReportWhenEveryImageMatches() throws IOException {
        Screens.save(Screens.normal("a"), directory.resolve("00-a.png"));
        Screens.save(Screens.normal("b"), directory.resolve("01-b.png"));
        assertEquals(0, run(directory.toString()));
        Object report = Json.parse(Files.readString(directory.resolve("judge.json")));
        assertEquals(0L, Json.at(report, "exitCode"));
        assertEquals(2, Json.array(Json.at(report, "images")).size());
    }

    @Test
    void exitsOneWhenOneImageDoesNotMatch() throws IOException {
        Screens.save(Screens.normal("a"), directory.resolve("00-a.png"));
        Screens.save(Screens.normal("a"), directory.resolve("01-b.png"));
        assertEquals(1, run(directory.toString()));
    }

    @Test
    void exitsTwoForADirectoryWithoutImages() throws IOException {
        Screens.save(Screens.normal("a"), directory.resolve("warmup.png"));
        assertEquals(2, run(directory.toString()));
    }

    @Test
    void exitsTwoForAnUnreadableImage() throws IOException {
        Screens.save(Screens.normal("a"), directory.resolve("00-a.png"));
        Files.writeString(directory.resolve("01-b.png"), "not a png");
        assertEquals(2, run(directory.toString()));
    }

    @Test
    void exitsTwoForAMissingDirectory() throws IOException {
        assertEquals(2, run(directory.resolve("absent").toString()));
    }

    private int run(String target) throws IOException {
        return JudgeMain.run(new String[] {System.getProperty("smoke.spec"), target},
                new PrintStream(new ByteArrayOutputStream(), true, StandardCharsets.UTF_8));
    }
}
