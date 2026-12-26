package moe.vitamin.minecraft.mcp.client.diagnostics;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import moe.vitamin.minecraft.mcp.client.GameVersion;
import moe.vitamin.minecraft.mcp.contract.client.ClientDiagnostics.Problem;
import net.minecraft.client.gui.font.FontManager;
import net.minecraft.client.resources.model.ModelManager;
import org.junit.jupiter.api.Test;

class LoggedProblemsTest {

    private static final String MODELS = ModelManager.class.getPackageName() + ".";
    private static final RuntimeException BROKEN = new RuntimeException("Expected ':' at line 3 column 5");

    private final List<String> read = new ArrayList<>();
    private final LoggedProblems logged = new LoggedProblems(text -> {
        read.add(text);
        return text;
    });

    @Test
    void theGameStillLogsEveryLineTheProblemsComeFrom() throws IOException {
        assertLogs(ModelManager.class.getName(), LoggedProblems.MISSING_TEXTURES);
        assertLogs(ModelManager.class.getName(), LoggedProblems.MODEL_FILE);
        assertLogs(FontManager.class.getName(), LoggedProblems.FONT_FILE);
        assertLogs("net.minecraft.client.renderer.texture.atlas.SpriteSourceList", LoggedProblems.ATLAS_FILE);
        if (!GameVersion.atLeast("1.21.3")) {
            assertLogs(MODELS + "ModelBakery", LoggedProblems.MODEL_NOT_LOADED);
            assertLogs(ModelManager.class.getName(), LoggedProblems.BLOCK_STATE_FILE);
            assertLogs(MODELS + "BlockStateModelLoader", LoggedProblems.BLOCK_STATE_VARIANT);
            assertLogs(MODELS + "BlockStateModelLoader", LoggedProblems.BLOCK_STATE_FAILED);
            return;
        }
        assertLogs(MODELS + "ModelDiscovery", GameVersion.atLeast("1.21.5")
                ? LoggedProblems.MODEL_NOT_FOUND : LoggedProblems.QUOTED_MODEL_NOT_FOUND);
        String blockStates = GameVersion.atLeast("1.21.4") ? MODELS + "BlockStateModelLoader"
                : ModelManager.class.getName();
        assertLogs(blockStates, LoggedProblems.BLOCK_STATE_IN_PACK);
        assertLogs(blockStates, LoggedProblems.BLOCK_STATE);
        if (GameVersion.atLeast("1.21.4")) {
            assertLogs(ModelManager.class.getName(), LoggedProblems.MISSING_REFERENCES);
            assertLogs(MODELS + "ClientItemInfoLoader", LoggedProblems.ITEM_NOT_PARSED);
            assertLogs(MODELS + "ClientItemInfoLoader", LoggedProblems.ITEM_FILE);
        }
    }

    @Test
    void namesEveryMissingTextureByItsId() {
        assertEquals(List.of(
                problem("missing_texture", "marker:item/coin", "used by marker:item/bag"),
                problem("missing_texture", "minecraft:item/gem", "used by marker:item/bag")),
                find(LoggedProblems.MISSING_TEXTURES, "marker:item/bag",
                        "    minecraft:textures/atlas/blocks.png:marker:item/coin\n    minecraft:item/gem"));
        assertEquals(List.of(problem("missing_texture", "marker:item/bag#layer0",
                        "marker:item/bag names no texture for #layer0")),
                find(LoggedProblems.MISSING_REFERENCES, "marker:item/bag", "    layer0"));
    }

    @Test
    void namesMissingModels() {
        assertEquals(List.of(problem("missing_model", "marker:item/gem", null)),
                find(LoggedProblems.MODEL_NOT_FOUND, "marker:item/gem"));
        assertEquals(List.of(problem("missing_model", "marker:item/gem", null)),
                find(LoggedProblems.QUOTED_MODEL_NOT_FOUND, "marker:item/gem"));
        assertEquals(List.of(problem("missing_model", "marker:item/gem",
                        "used by marker:item/bag: java.io.FileNotFoundException: marker:models/item/gem.json")),
                find(LoggedProblems.MODEL_NOT_LOADED, "marker:item/gem", "marker:item/bag",
                        new FileNotFoundException("marker:models/item/gem.json")));
    }

    @Test
    void namesTheFileThatCannotBeRead() {
        assertFile("marker:models/item/coin.json", LoggedProblems.MODEL_FILE, "marker:models/item/coin.json", BROKEN);
        assertFile("minecraft:blockstates/stone.json", LoggedProblems.BLOCK_STATE_FILE,
                "minecraft:blockstates/stone.json", "file/shop", BROKEN);
        assertFile("minecraft:blockstates/stone.json", LoggedProblems.BLOCK_STATE_FAILED,
                "minecraft:blockstates/stone.json", BROKEN);
        assertFile("minecraft:blockstates/stone.json", LoggedProblems.BLOCK_STATE_VARIANT,
                "minecraft:blockstates/stone.json", "file/shop", "axis=y", BROKEN.getMessage());
        assertFile("minecraft:blockstates/stone.json", LoggedProblems.BLOCK_STATE_IN_PACK,
                "minecraft:stone", "file/shop", BROKEN);
        assertFile("minecraft:blockstates/stone.json", LoggedProblems.BLOCK_STATE, "minecraft:stone", BROKEN);
        assertFile("marker:items/shop/gem.json", LoggedProblems.ITEM_NOT_PARSED,
                "marker:shop/gem", "file/shop", BROKEN.getMessage());
        assertFile("marker:items/gem.json", LoggedProblems.ITEM_FILE, "marker:items/gem.json", "file/shop", BROKEN);
        assertFile("marker:font/icons.json", LoggedProblems.FONT_FILE, "marker:icons", "fonts.json", "file/shop",
                BROKEN);
        assertFile("minecraft:atlases/blocks.json", LoggedProblems.ATLAS_FILE,
                "minecraft:atlases/blocks.json", "file/shop", BROKEN);
    }

    @Test
    void takesTheReasonFromTheEventWhenTheArgumentsDoNotHoldIt() {
        List<Problem> found = new ArrayList<>();
        logged.find(LoggedProblems.MODEL_FILE, new Object[] {"marker:models/a.json"},
                new IllegalStateException(), (kind, subject, detail) -> found.add(problem(kind, subject, detail)));
        assertEquals(List.of(problem("invalid_json", "marker:models/a.json", "java.lang.IllegalStateException")),
                found);
    }

    @Test
    void leavesOtherLinesAlone() {
        assertEquals(List.of(), find("Resource reload finished after {} ms", new Object() {
            @Override
            public String toString() {
                throw new AssertionError("nobody asked for this argument");
            }
        }));
        assertEquals(List.of(), find(null));
        assertEquals(List.of(), find(LoggedProblems.MODEL_FILE));
        assertEquals(0, logged.find(LoggedProblems.MODEL_FILE, null, null, (kind, subject, detail) -> {
            throw new AssertionError(subject);
        }));
    }

    @Test
    void readsTheNameOfAModelOnceAndOnlyTheFirstLinesUnderIt() {
        String lines = "    layer\n".repeat(LoggedProblems.MOST_LINES + 7);
        for (String format : List.of(LoggedProblems.MISSING_TEXTURES, LoggedProblems.MISSING_REFERENCES)) {
            read.clear();
            List<String> found = new ArrayList<>();
            assertEquals(7, logged.find(format, new Object[] {"marker:item/bag", lines}, null,
                    (kind, subject, detail) -> found.add(subject)));
            assertEquals(LoggedProblems.MOST_LINES, found.size());
            assertEquals(LoggedProblems.MOST_LINES + 1, read.size());
            assertEquals("marker:item/bag", read.getFirst());
        }
    }

    @Test
    void onlyCountsWhatIsLeftOfAReloadThatSaysTooMuch() {
        String name = "marker:" + "a".repeat(Diagnosis.LONGEST_RAW);
        int most = LoggedProblems.MOST_LETTERS / Diagnosis.LONGEST_RAW;
        for (int i = 0; i < most; i++) {
            assertEquals(1, find(LoggedProblems.MODEL_NOT_FOUND, name).size());
        }
        read.clear();
        LoggedProblems.Sink nobody = (kind, subject, detail) -> {
            throw new AssertionError(subject);
        };
        assertEquals(1, logged.find(LoggedProblems.MODEL_NOT_FOUND, new Object[] {name}, null, nobody));
        assertEquals(3, logged.find(LoggedProblems.MISSING_TEXTURES, new Object[] {name, "a\nb\nc"}, null, nobody));
        assertEquals(0, logged.find("Resource reload finished after {} ms", new Object[] {name}, null, nobody));
        assertEquals(List.of(), read);

        logged.reloadStarted();
        assertEquals(1, find(LoggedProblems.MODEL_NOT_FOUND, name).size());
    }

    private void assertFile(String file, String format, Object... arguments) {
        assertEquals(List.of(problem("invalid_json", file, BROKEN.getMessage())), find(format, arguments));
    }

    private List<Problem> find(String format, Object... arguments) {
        List<Problem> found = new ArrayList<>();
        logged.find(format, arguments, null,
                (kind, subject, detail) -> found.add(problem(kind, subject, detail)));
        return found;
    }

    private static Problem problem(String kind, String subject, String detail) {
        return new Problem(kind, subject, detail, 1);
    }

    private static void assertLogs(String type, String format) throws IOException {
        try (InputStream file = ModelManager.class.getClassLoader()
                .getResourceAsStream(type.replace('.', '/') + ".class")) {
            String constants = new String(file.readAllBytes(), StandardCharsets.ISO_8859_1);
            assertTrue(constants.contains((char) format.length() + format), type + " no longer logs: " + format);
        }
    }
}
