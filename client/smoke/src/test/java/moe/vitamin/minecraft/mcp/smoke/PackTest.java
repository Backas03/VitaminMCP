package moe.vitamin.minecraft.mcp.smoke;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;

class PackTest {

    private final Spec spec = Screens.spec();

    private byte[] pack() throws IOException {
        return Pack.build(spec, Path.of(System.getProperty("smoke.formats")));
    }

    @Test
    void buildsTheSameBytesEveryTime() throws IOException {
        assertArrayEquals(pack(), pack());
    }

    @Test
    void matchesTheSpec() throws IOException {
        assertEquals(List.of(), PackCheck.problems(spec, pack()));
    }

    @Test
    void declaresFormatsForOldAndNewGameVersions() throws IOException {
        Object meta = Json.parse(new String(entry(pack(), "pack.mcmeta"), StandardCharsets.UTF_8));
        assertEquals(34L, Json.at(meta, "pack", "pack_format"));
        assertEquals(List.of(34L, 84L), Json.at(meta, "pack", "supported_formats"));
        assertEquals(34L, Json.at(meta, "pack", "min_format"));
        assertEquals(84L, Json.at(meta, "pack", "max_format"));
    }

    @Test
    void writesAGlyphTextureTheGameCanDecode() throws IOException {
        var image = ImageIO.read(new ByteArrayInputStream(
                entry(pack(), "assets/vitaminmcp/textures/font/marker.png")));
        assertEquals(0xFFE6007E, image.getRGB(0, 0));
        assertEquals(0xFF009EE0, image.getRGB(31, 15));
    }

    @Test
    void reportsATextureThatDiffersFromTheSpec() throws IOException {
        byte[] other = entry(pack(), "assets/vitaminmcp/textures/block/marker_b.png");
        assertProblem(rewrite("assets/vitaminmcp/textures/block/marker_a.png", bytes -> other), "marker_a.png pixel");
    }

    @Test
    void reportsAShadedModel() throws IOException {
        assertProblem(rewrite("assets/minecraft/models/block/pink_concrete.json", bytes ->
                new String(bytes, StandardCharsets.UTF_8).replace("\"shade\":false", "\"shade\":true")
                        .getBytes(StandardCharsets.UTF_8)), "shade off");
    }

    @Test
    void reportsAChangedFontProvider() throws IOException {
        assertProblem(rewrite("assets/vitaminmcp/font/marker.json", bytes ->
                new String(bytes, StandardCharsets.UTF_8).replace("\"ascent\":7", "\"ascent\":8")
                        .getBytes(StandardCharsets.UTF_8)), "font provider");
    }

    private void assertProblem(byte[] zip, String mentioned) throws IOException {
        List<String> problems = PackCheck.problems(spec, zip);
        assertTrue(problems.stream().anyMatch(line -> line.contains(mentioned)), problems.toString());
    }

    private byte[] rewrite(String name, UnaryOperator<byte[]> change) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(pack()));
                ZipOutputStream out = new ZipOutputStream(bytes)) {
            for (ZipEntry entry = in.getNextEntry(); entry != null; entry = in.getNextEntry()) {
                byte[] content = in.readAllBytes();
                out.putNextEntry(new ZipEntry(entry.getName()));
                out.write(entry.getName().equals(name) ? change.apply(content) : content);
            }
        }
        return bytes.toByteArray();
    }

    private static byte[] entry(byte[] zip, String name) throws IOException {
        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(zip))) {
            for (ZipEntry entry = in.getNextEntry(); entry != null; entry = in.getNextEntry()) {
                if (entry.getName().equals(name)) {
                    return in.readAllBytes();
                }
            }
        }
        throw new AssertionError(Map.of("missing", name).toString());
    }
}
