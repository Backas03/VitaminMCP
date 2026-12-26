package moe.vitamin.minecraft.mcp.smoke;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;

class BrokenPacksTest {

    private static BrokenPacks packs() throws IOException {
        return BrokenPacks.read(Path.of(System.getProperty("smoke.broken")));
    }

    private static Map<String, String> files(byte[] zip) throws IOException {
        Map<String, String> files = new TreeMap<>();
        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(zip))) {
            for (ZipEntry entry = in.getNextEntry(); entry != null; entry = in.getNextEntry()) {
                files.put(entry.getName(), new String(in.readAllBytes(), StandardCharsets.ISO_8859_1));
            }
        }
        return files;
    }

    @Test
    void everyPackDeclaresTheFormatsOfTheMarkerPack() throws IOException {
        Map<String, Object> marker = Json.object(Json.object(Pack.metadata(Screens.spec(), Json.object(Json.parse(
                Files.readString(Path.of(System.getProperty("smoke.formats"))))))).get("pack"));
        for (byte[] zip : List.of(packs().missingTexture(), packs().invalidJson(),
                packs().missingItemAndFont(), packs().filteredDefaultFont(), packs().working())) {
            Map<String, Object> declared = Json.object(
                    Json.at(Json.parse(files(zip).get(Pack.METADATA)), "pack"));
            for (String field : List.of("pack_format", "min_format", "max_format", "supported_formats")) {
                assertEquals(Json.write(marker.get(field)), Json.write(declared.get(field)), field);
            }
        }
    }

    @Test
    void theFirstPackNamesATextureItDoesNotHave() throws IOException {
        Map<String, String> files = files(packs().missingTexture());
        assertEquals(BrokenPacks.TEXTURE, Json.at(Json.parse(
                files.get("assets/minecraft/models/item/nautilus_shell.json")), "textures", "layer0"));
        assertFalse(files.containsKey(BrokenPacks.TEXTURE_FILE));
    }

    @Test
    void theSecondPackHasAModelNoParserCanRead() throws IOException {
        Map<String, String> files = files(packs().invalidJson());
        assertEquals("vitaminmcp:item/gem", Json.at(Json.parse(
                files.get("assets/minecraft/models/item/heart_of_the_sea.json")), "parent"));
        String broken = files.get(BrokenPacks.BROKEN_JSON_FILE);
        assertThrows(IllegalArgumentException.class, () -> Json.parse(broken));
    }

    @Test
    void onlyTheWorkingPackHasTheItemTheFontAndTheGlyph() throws IOException {
        for (String file : List.of(BrokenPacks.ITEM_FILE, BrokenPacks.ITEM_AS_MODEL_FILE, BrokenPacks.FONT_FILE,
                BrokenPacks.GLYPH_FILE, BrokenPacks.GLYPH_TEXTURE_FILE)) {
            assertFalse(files(packs().missingItemAndFont()).containsKey(file), file);
            assertNotNull(files(packs().working()).get(file), file);
        }
    }

    @Test
    void thePackWithoutTheItemStillHasTheModelTheItemShows() throws IOException {
        String model = "assets/" + BrokenPacks.ITEM_MODEL.replace(":", "/models/") + ".json";
        assertNotNull(files(packs().missingItemAndFont()).get(model));
        Map<String, String> working = files(packs().working());
        assertNotNull(working.get(model));
        assertEquals(BrokenPacks.ITEM_MODEL, Json.at(Json.parse(working.get(BrokenPacks.ITEM_FILE)), "model", "model"));
        assertEquals(BrokenPacks.ITEM_MODEL,
                Json.at(Json.parse(working.get(BrokenPacks.ITEM_AS_MODEL_FILE)), "parent"));
    }

    @Test
    void theWorkingPackMendsTheFaultsOfTheOthers() throws IOException {
        Map<String, String> files = files(packs().working());
        for (Map.Entry<String, String> file : files.entrySet()) {
            if (file.getKey().endsWith(".json")) {
                assertNotNull(Json.parse(file.getValue()), file.getKey());
            }
        }
        assertEquals(16, ImageIO.read(new ByteArrayInputStream(
                files.get(BrokenPacks.TEXTURE_FILE).getBytes(StandardCharsets.ISO_8859_1))).getWidth());
    }

    @Test
    void theHostServesEachPackAtItsOwnAddressAndRemembersTheQuery() throws IOException {
        BrokenPacks packs = packs();
        try (PackHost host = new PackHost(
                Map.of("/one.zip", packs.missingTexture(), "/two.zip", packs.invalidJson()))) {
            try (var in = URI.create(host.url("/two.zip") + "?ticket=1").toURL().openStream()) {
                assertArrayEquals(packs.invalidJson(), in.readAllBytes());
            }
            assertEquals(List.of("/two.zip?ticket=1"), host.requests());
        }
    }
}
