package moe.vitamin.minecraft.mcp.smoke;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import moe.vitamin.minecraft.mcp.smoke.FakeWorld.Fault;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.api.io.TempDir;

class PackChecksTest {

    @TempDir
    Path out;

    private FakeWorld world;
    private PackHost host;
    private PackChecks packs;

    @BeforeEach
    void start() throws IOException {
        world = new FakeWorld(out);
        host = new PackHost(PackChecks.served(BrokenPacks.read(Path.of(System.getProperty("smoke.broken")))));
        packs = new PackChecks(world.scene(), host, "s3cret");
    }

    @AfterEach
    void stop() {
        world.stop();
        host.close();
    }

    private void fails(Fault fault, Executable check, String said) {
        world.with(fault);
        String message = assertThrows(SmokeException.class, check).getMessage();
        assertTrue(message.contains(said), message);
    }

    private static int closedPort() {
        try {
            return SmokeMain.unusedPort();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Test
    void passesWhenTheWorkingPackIsAcceptedAndLoaded() {
        assertDoesNotThrow(packs::working);
        assertDoesNotThrow(() -> packs.asked(PackChecks.WORKING));
    }

    @Test
    void failsWhenTheGameNeverAskedForThePack() {
        String message = assertThrows(SmokeException.class, () -> packs.asked(PackChecks.WORKING)).getMessage();
        assertTrue(message.contains("never asked for /working.zip"), message);
    }

    @Test
    void failsWhenAWorkingPackHasAProblem() {
        fails(Fault.WORKING_PACK_HAS_A_PROBLEM, packs::working, "the problems a working pack brings");
    }

    @Test
    void failsWhenThePackAddressKeepsItsQuery() {
        world.acceptsPacks = true;
        fails(Fault.PACK_ADDRESS_KEEPS_ITS_QUERY, packs::missingTexture, "expected only http://127.0.0.1:");
    }

    @Test
    void passesWhenAMissingTextureIsReported() {
        world.acceptsPacks = true;
        assertDoesNotThrow(packs::missingTexture);
    }

    @Test
    void failsWhenTheWaitAnswersForThePackBefore() {
        world.acceptsPacks = true;
        fails(Fault.WAIT_ANSWERS_FOR_THE_PACK_BEFORE, packs::missingTexture,
                "/missing-texture.zip, successfully_loaded");
    }

    @Test
    void failsWhenAPackTheServerTookBackStaysListed() {
        world.acceptsPacks = true;
        world.with(Fault.TAKEN_BACK_PACK_STAYS_LISTED);
        assertDoesNotThrow(packs::missingTexture);
        fails(Fault.TAKEN_BACK_PACK_STAYS_LISTED, packs::invalidJson, "expected only");
    }

    @Test
    void passesWhenBrokenJsonIsReportedAlsoAsAMissingModel() {
        world.acceptsPacks = true;
        assertDoesNotThrow(packs::invalidJson);
    }

    @Test
    void failsWhenBrokenJsonIsReportedAsAMissingTexture() {
        world.acceptsPacks = true;
        fails(Fault.BROKEN_JSON_IS_A_MISSING_TEXTURE, packs::invalidJson,
                "expected invalid_json vitaminmcp:models/item/gem.json");
    }

    @Test
    void failsWhenBrokenJsonIsOnlyAMissingModel() {
        world.acceptsPacks = true;
        fails(Fault.BROKEN_JSON_IS_NOT_REPORTED, packs::invalidJson,
                "expected invalid_json vitaminmcp:models/item/gem.json");
    }

    @Test
    void passesWhenAnUnreachablePackFails() {
        world.acceptsPacks = true;
        packs.invalidJson();
        assertDoesNotThrow(() -> packs.unreachable(closedPort()));
    }

    @Test
    void failsWhenAFailedPackIsWaitedForToTheEnd() {
        world.acceptsPacks = true;
        fails(Fault.FAILED_PACK_IS_WAITED_FOR, () -> packs.unreachable(closedPort()), "used up its 2000 ms");
    }

    @Test
    void failsWhenTheProblemsOfThePackBeforeStay() {
        world.acceptsPacks = true;
        packs.invalidJson();
        fails(Fault.FAILED_PACK_KEEPS_OLD_PROBLEMS, () -> packs.unreachable(closedPort()),
                "a pack that never arrived has the problems");
    }

    @Test
    void failsWhenTheLogDoesNotNameTheAddress() {
        world.acceptsPacks = true;
        fails(Fault.LOG_DOES_NOT_NAME_THE_ADDRESS, () -> packs.unreachable(closedPort()),
                "the game's log does not name");
    }

    @Test
    void passesWhenAMissingItemModelAndFontEndWithThePack() {
        world.acceptsPacks = true;
        assertDoesNotThrow(packs::drawnProblemsEndWithThePack);
    }

    @Test
    void expectsNoMissingItemModelOnlyWhereItemsHaveNoneToName() {
        assertEquals(Set.of("missing_font vitaminmcp:runes", "missing_glyph minecraft:default U+E600"),
                PackChecks.drawnProblems("1.21.1"));
        assertEquals("minecraft:paper", PackChecks.badge("1.21.1"));
        for (String mc : List.of("1.21.3", "1.21.4", "1.21.8", "1.21.11", "26.1.2")) {
            assertEquals(Set.of("missing_model vitaminmcp:badge", "missing_font vitaminmcp:runes",
                    "missing_glyph minecraft:default U+E600"), PackChecks.drawnProblems(mc));
            assertEquals("minecraft:paper[minecraft:item_model=\"vitaminmcp:badge\"]", PackChecks.badge(mc));
        }
    }

    @Test
    void failsWhenAMissingItemModelIsNotReportedWhereTheModelIsTheItem() throws IOException {
        world.mc = "1.21.3";
        packs = new PackChecks(world.scene(), host, "s3cret");
        world.acceptsPacks = true;
        fails(Fault.MISSING_ITEM_MODEL_IS_NOT_REPORTED, packs::drawnProblemsEndWithThePack,
                "but got [missing_font vitaminmcp:runes, missing_glyph minecraft:default U+E600]");
    }

    @Test
    void failsWhenDrawnProblemsOutliveTheReload() {
        world.acceptsPacks = true;
        fails(Fault.DRAWN_PROBLEMS_OUTLIVE_THE_RELOAD, packs::drawnProblemsEndWithThePack,
                "expected [] but got [missing_font vitaminmcp:runes, missing_model vitaminmcp:badge]");
    }

    @Test
    void failsWhenAMissingItemModelIsNotReported() {
        world.acceptsPacks = true;
        fails(Fault.MISSING_ITEM_MODEL_IS_NOT_REPORTED, packs::drawnProblemsEndWithThePack,
                "but got [missing_font vitaminmcp:runes, missing_glyph minecraft:default U+E600]");
    }

    @Test
    void failsWhenAMissingFontIsReportedAsAMissingGlyph() {
        world.acceptsPacks = true;
        fails(Fault.MISSING_FONT_IS_A_MISSING_GLYPH, packs::drawnProblemsEndWithThePack,
                "missing_glyph vitaminmcp:runes");
    }

    @Test
    void failsWhenTheHotbarCannotBeDrawn() {
        world.acceptsPacks = true;
        fails(Fault.GAME_MODE_DOES_NOT_CHANGE, packs::drawnProblemsEndWithThePack,
                "the server never had the hotbar to be drawn");
    }

    @Test
    void failsWhenAMissingGlyphIsReportedOnlyOnce() {
        world.acceptsPacks = true;
        fails(Fault.MISSING_GLYPH_IS_REPORTED_ONLY_ONCE, packs::drawnProblemsEndWithThePack,
                "but got [missing_font vitaminmcp:runes, missing_model vitaminmcp:badge]");
    }

    @Test
    void failsWhenAMissingGlyphOutlivesThePack() {
        world.acceptsPacks = true;
        fails(Fault.MISSING_GLYPH_OUTLIVES_THE_PACK, packs::drawnProblemsEndWithThePack,
                "expected [] but got [missing_glyph minecraft:default U+E600]");
    }

    @Test
    void passesWhenAFailedReloadIsReportedAndRecoveredFrom() {
        world.acceptsPacks = true;
        assertDoesNotThrow(packs::failedReload);
    }

    @Test
    void failsWhenAPackThatCannotBeAppliedCountsAsLoaded() {
        world.acceptsPacks = true;
        fails(Fault.FILTERED_PACK_IS_APPLIED, packs::failedReload, "did not fail with pack_failed_reload");
    }

    @Test
    void failsWhenTheGameNeverSaidThatTheReloadFailed() {
        world.acceptsPacks = true;
        fails(Fault.FAILED_RELOAD_LEAVES_NO_LOG, packs::failedReload, "nothing shows that the reload failed");
    }

    @Test
    void failsWhenAFailedReloadHasNoReason() {
        world.acceptsPacks = true;
        fails(Fault.FAILED_RELOAD_HAS_NO_REASON, packs::failedReload,
                "expected 'Default font failed to load' in the reload's 'failure', got null");
    }

    @Test
    void failsWhenAFailedReloadIsNoProblem() {
        world.acceptsPacks = true;
        fails(Fault.FAILED_RELOAD_IS_NO_PROBLEM, packs::failedReload, "the problems a reload that failed brings");
    }

    @Test
    void failsWhenAFailedReloadOutlivesTheNext() {
        world.acceptsPacks = true;
        fails(Fault.FAILED_RELOAD_OUTLIVES_THE_NEXT, packs::failedReload,
                "the reload's 'failure' once another pack was applied");
    }
}
