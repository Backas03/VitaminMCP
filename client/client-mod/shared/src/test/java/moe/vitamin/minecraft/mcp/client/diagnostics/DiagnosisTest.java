package moe.vitamin.minecraft.mcp.client.diagnostics;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.CompletionException;
import java.util.concurrent.atomic.AtomicInteger;
import moe.vitamin.minecraft.mcp.client.access.Place;
import moe.vitamin.minecraft.mcp.client.access.Stay;
import moe.vitamin.minecraft.mcp.client.access.Visit;
import moe.vitamin.minecraft.mcp.client.access.Visits;
import moe.vitamin.minecraft.mcp.client.capture.Sighting;
import moe.vitamin.minecraft.mcp.client.control.GameState;
import moe.vitamin.minecraft.mcp.contract.client.ClientDiagnostics;
import moe.vitamin.minecraft.mcp.contract.client.ClientDiagnostics.LogLine;
import moe.vitamin.minecraft.mcp.contract.client.ClientDiagnostics.Problem;
import moe.vitamin.minecraft.mcp.contract.client.ClientPhase;
import moe.vitamin.minecraft.mcp.contract.client.DiagnosticsQuery;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LoggerContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

class DiagnosisTest {

    private static final Logger GAME = LoggerFactory.getLogger("game");
    private static final Logger OWN = LoggerFactory.getLogger("vitaminmcp-client");
    private static final String ADDRESS = "https://user:secret@cdn.example/pack.zip?token=secret#secret";

    private final Stay allowed = Visits.on(3, Visit.Access.ALLOWED);
    private final Object connection = new Object();
    private final Diagnosis diagnosis = new Diagnosis("0b7f", () -> this.here,
            new PrivateFolders(List.of("C:\\Users\\secret", "D:\\secret\\game", "/home/secret")));

    private volatile Stay here = allowed;

    @BeforeEach
    void listen() {
        LogTap.open(diagnosis);
    }

    @AfterEach
    void stopListening() {
        ((LoggerContext) LogManager.getContext(false)).getConfiguration().getRootLogger().removeAppender(LogTap.NAME);
    }

    @Test
    void keepsWhatTheGameLogsOnAnAllowedServer() {
        GAME.warn("Failed to download {}", ADDRESS, new IllegalStateException("no answer from " + ADDRESS));
        OWN.warn("VitaminMCP took a screenshot");
        GAME.info("second line");

        List<LogLine> lines = read().log().items();
        assertEquals(2, lines.size());
        LogLine first = lines.getFirst();
        assertEquals(0, first.sequence());
        assertEquals(3, first.visit());
        assertEquals("warn", first.level());
        assertEquals("game", first.logger());
        assertEquals("Failed to download https://cdn.example/pack.zip", first.message());
        assertTrue(first.thrown().startsWith(
                "java.lang.IllegalStateException: no answer from https://cdn.example/pack.zip\n\tat "), first.thrown());
        assertEquals(20, first.thrown().lines().count());
        assertFalse(first.toString().contains("secret"), first.toString());
        assertEquals("info", lines.get(1).level());
        assertNull(lines.get(1).thrown());
        assertEquals("client-0b7f:2", read().log().nextCursor());
    }

    @Test
    void hearsNothingOnAnyOtherServer() {
        for (Visit.Access access : Visit.Access.values()) {
            if (access != Visit.Access.ALLOWED) {
                here = access == Visit.Access.RELAYED ? relayed() : Visits.on(1, access);
                GAME.error("secret of {}", access);
            }
        }
        here = new Stay(1, null, false);
        GAME.error("secret before the server is known");
        here = Stay.LOCAL;
        GAME.error("secret of the title screen");
        here = allowed;
        assertEquals(new ClientDiagnostics.Log(List.of(), "client-0b7f:0", false, 0), read().log());
    }

    @Test
    void cutsALongLine() {
        GAME.info("a".repeat(3_000));
        GAME.info("x".repeat(1_990) + " https://user:secret@cdn.example/pack.zip");
        List<LogLine> lines = read().log().items();
        assertEquals("a".repeat(2_000), lines.getFirst().message());
        assertEquals("x".repeat(1_990) + " https://c", lines.get(1).message());
    }

    @Test
    void findsProblemsInWhatTheGameLogsWhileItReloads() {
        here = Stay.LOCAL;
        diagnosis.reloadStarted(false);
        GAME.error("Failed to load model {}", "marker:models/item/coin.json",
                new IllegalStateException("see " + ADDRESS));
        GAME.warn("Missing textures in model {}:\n{}", "marker:item/bag", "    marker:item/coin");
        GAME.warn("Missing textures in model {}:\n{}", "marker:item/box", "    marker:item/coin");
        here = allowed;
        assertEquals(List.of(
                new Problem("invalid_json", "marker:models/item/coin.json", "see https://cdn.example/pack.zip", 1),
                new Problem("missing_texture", "marker:item/coin", "used by marker:item/bag", 2)), read().problems());
        assertEquals(List.of(), read().log().items());
    }

    @Test
    void startsOverWithEveryReloadButKeepsTheListThroughARecovery() {
        diagnosis.reloadStarted(true);
        GAME.error("Failed to load model {}", "marker:models/item/coin.json", new IllegalStateException("broken"));
        diagnosis.itemModelMissing("marker:gem");
        diagnosis.fontMissing("marker:lost");
        diagnosis.glyphMissing("marker:icons", 0xE001);
        diagnosis.reloadFailed(new CompletionException(new IllegalStateException("no " + ADDRESS)));
        GAME.error("Failed to load model {}", "marker:models/item/coin.json", new IllegalStateException("broken"));

        ClientDiagnostics failed = read();
        assertEquals(List.of("invalid_json", "missing_model", "missing_font", "missing_glyph", "reload_failed"),
                failed.problems().stream().map(Problem::kind).toList());
        assertEquals(2, failed.problems().getFirst().count());
        assertEquals(new Problem("missing_glyph", "marker:icons U+E001", null, 1), failed.problems().get(3));
        assertEquals(new Problem("reload_failed", "java.lang.IllegalStateException",
                "no https://cdn.example/pack.zip", 1), failed.problems().getLast());
        assertEquals("java.lang.IllegalStateException: no https://cdn.example/pack.zip", failed.reload().failure());

        diagnosis.reloadStarted(false);
        assertEquals(List.of(), read().problems());
        assertNull(read().reload().failure());
    }

    @Test
    void namesAGlyphOnlyInAFontThatExists() {
        diagnosis.fontMissing("marker:lost");
        diagnosis.glyphMissing("marker:lost", 'A');
        diagnosis.glyphMissing("marker:icons", 0x1F4E6);
        assertEquals(List.of(new Problem("missing_font", "marker:lost", null, 1),
                new Problem("missing_glyph", "marker:icons U+1F4E6", null, 1)), read().problems());
        diagnosis.reloadStarted(false);
        diagnosis.glyphMissing("marker:lost", 'A');
        assertEquals(List.of(), read().problems());
        diagnosis.fontsReplaced();
        diagnosis.glyphMissing("marker:lost", 'A');
        assertEquals(List.of(new Problem("missing_glyph", "marker:lost U+0041", null, 1)), read().problems());
    }

    @Test
    void forgetsWhatTheOldResourcesDrewWhenTheNewOnesTakeOver() {
        drawWithTheOldResources();
        diagnosis.reloadStarted(true);
        assertEquals(List.of(), subjects());

        GAME.error("Failed to load model {}", "marker:models/item/coin.json", new IllegalStateException("broken"));
        GAME.warn("Missing block model: {}", "marker:gem");
        drawWithTheOldResources();
        assertEquals(List.of("marker:models/item/coin.json", "marker:gem", "marker:lost", "marker:icons U+E001"),
                subjects());
        assertEquals(2, read().problems().get(1).count());

        diagnosis.fontsReplaced();
        diagnosis.itemModelMissing("marker:gem");
        assertEquals(List.of("marker:models/item/coin.json", "marker:gem"), subjects());
        assertEquals(2, read().problems().get(1).count());

        diagnosis.modelsReplaced();
        assertEquals(List.of("marker:models/item/coin.json", "marker:gem"), subjects());
        assertEquals(new Problem("missing_model", "marker:gem", null, 1), read().problems().get(1));

        diagnosis.itemModelMissing("marker:ruby");
        diagnosis.glyphMissing("marker:icons", 0xE001);
        diagnosis.glyphMissing("marker:lost", 'A');
        assertEquals(List.of("marker:models/item/coin.json", "marker:gem", "marker:ruby", "marker:icons U+E001",
                "marker:lost U+0041"), subjects());
    }

    private void drawWithTheOldResources() {
        diagnosis.itemModelMissing("marker:gem");
        diagnosis.fontMissing("marker:lost");
        diagnosis.glyphMissing("marker:lost", 'A');
        diagnosis.glyphMissing("marker:icons", 0xE001);
    }

    @Test
    void keepsAnotherServersPackProblemsToItself() {
        here = Visits.on(1, Visit.Access.NOT_LISTED);
        diagnosis.reloadStarted(true);
        GAME.error("Failed to load model {}", "secret:models/item/coin.json", new IllegalStateException("secret"));
        diagnosis.itemModelMissing("secret:gem");
        diagnosis.reloadFailed(new IllegalStateException("secret"));
        diagnosis.packs().pushed(new Object(), new UUID(1, 1), ADDRESS, true);
        here = allowed;
        ClientDiagnostics seen = read();
        assertFalse(seen.toString().contains("secret"), seen.toString());
        assertEquals(List.of(), seen.problems());
        assertEquals(List.of(), seen.packs());

        here = new Stay(4, null, true);
        diagnosis.reloadStarted(true);
        GAME.error("Failed to load model {}", "secret:models/item/coin.json", new IllegalStateException("secret"));
        assertEquals(List.of(), read().problems());
    }

    @Test
    void reportsThePacksOfThisConnection() {
        diagnosis.packs().pushed(connection, new UUID(1, 1), ADDRESS, true);
        assertEquals(List.of(new ClientDiagnostics.Pack(
                new UUID(1, 1).toString(), "https://cdn.example/pack.zip", true, "waiting")), read().packs());
    }

    @Test
    void hidesThePlayersFoldersInEveryText() {
        String path = "C:\\Users\\Secret\\mods or d:/secret/game/logs";
        GAME.warn("Cannot open {}", path, new IllegalStateException("no " + path));
        diagnosis.reloadStarted(false);
        GAME.error("Failed to load model {}", path, new IllegalStateException("broken " + path));
        diagnosis.reloadFailed(new IllegalStateException(path));
        ClientDiagnostics seen = read("Kicked for " + path);
        assertFalse(seen.toString().toLowerCase(Locale.ROOT).contains("secret"), seen.toString());
        assertEquals("Cannot open ~\\mods or ~/logs", seen.log().items().getFirst().message());
        assertEquals("broken ~\\mods or ~/logs", seen.problems().getFirst().detail());
        assertEquals("Kicked for ~\\mods or ~/logs", seen.disconnect());
    }

    @Test
    void cleansAndCutsTheReasonForADisconnect() {
        assertNull(read(null).disconnect());
        assertEquals("You were kicked\nSee https://cdn.example/pack.zip",
                read("\u00a7cYou were kicked\u0007\nSee ht\u00a7rtps" + ADDRESS.substring("https".length()))
                        .disconnect());
        assertEquals("a".repeat(181) + " https://cdn.exampl",
                read("a".repeat(181) + " https://user:secret@cdn.example/x").disconnect());
        assertEquals(20 * 200 + 19, read(("b".repeat(300) + "\n").repeat(30)).disconnect().length());

        diagnosis.packs().pushed(connection, new UUID(1, 1), "http://cdn.example/my pack.zip?token=secret", true);
        assertEquals("No http://cdn.example/my pack.zip",
                read("No http://cdn.example/my pack.zip?token=secret").disconnect());
    }

    @Test
    void writesAFailureOfTheModInOneCleanLine() {
        diagnosis.packs().pushed(connection, new UUID(1, 1), "http://cdn.example/my pack?token=secret a", true);
        assertEquals("java.lang.IllegalStateException: no ~\\mods and https://cdn.example/pack.zip or"
                        + " http://cdn.example/my pack",
                diagnosis.inOneLine("java.lang.IllegalStateException: no C:\\Users\\Secret\\mods\r\nand " + ADDRESS
                        + "\n\u00a7cor http://cdn.example/my pack?token=secret a"));
        assertEquals(500, diagnosis.inOneLine("a".repeat(65_000)).length());
    }

    @Test
    void letsNothingOutWhereALongTextIsCut() {
        String spaced = "http://user:secret@cdn.example/my pack/x.zip?token=secret a/nd secret";
        diagnosis.packs().pushed(connection, new UUID(1, 1), spaced, true);
        String filler = "http://cdn.example/a?";
        for (String hidden : List.of(spaced, "https://user:" + "secret".repeat(100) + "@cdn.example/a.zip?token=secret",
                "C:\\Users\\secret\\a", "file:///home/secret/a")) {
            for (int kept = 0; kept <= hidden.length(); kept++) {
                String text = filler + "q".repeat(Diagnosis.LONGEST_RAW - filler.length() - 1 - kept) + " " + hidden;
                String shown = read(text + " end").disconnect();
                assertTrue(shown.startsWith("http://cdn.example/a"), shown);
                assertFalse(shown.contains("sec"), shown);
                assertFalse(shown.contains("end"), shown);
            }
        }
        assertEquals("a".repeat(200), read("a".repeat(65_000)).disconnect());
    }

    @Test
    void isNotHeldUpByTheWorstTextsAServerCanSend() {
        List<String> texts = List.of("a".repeat(65_000), "http://".repeat(9_000),
                ("http://" + "a".repeat(190)).repeat(330), "/".repeat(65_000), "/home".repeat(13_000),
                "C:" + "\\".repeat(65_000), "C:\\Users".repeat(8_000), "http://" + "a:".repeat(32_000));
        for (String start : List.of("a".repeat(1_990), "http://" + "a".repeat(190), "http://".repeat(28))) {
            for (int i = 0; i < ServerPacks.MOST_PACKS; i++) {
                diagnosis.packs().pushed(connection, new UUID(1, i), start + (char) (0x4E00 + i) + " a", true);
            }
            assertTimeoutPreemptively(Duration.ofSeconds(30), () -> {
                for (int round = 0; round < 20; round++) {
                    texts.forEach(this::read);
                }
            });
        }
    }

    @Test
    void writesWhatIsDrawnEveryFrameDownOnlyOnceOnEveryServer() {
        AtomicInteger written = new AtomicInteger();
        Object id = new Object() {
            @Override
            public String toString() {
                written.incrementAndGet();
                return "marker:icons";
            }
        };
        for (int frame = 0; frame < 100; frame++) {
            diagnosis.glyphMissing(id, 0xE001);
            diagnosis.itemModelMissing(id);
        }
        assertEquals(2, written.get());
        here = Visits.on(4, Visit.Access.NOT_LISTED);
        diagnosis.glyphMissing(id, 0xE001);
        assertEquals(3, written.get());
        assertEquals(List.of(1L, 1L), read().problems().stream().map(Problem::count).toList());

        for (int character = 0; character < 3 * Problems.MOST_KEPT; character++) {
            diagnosis.glyphMissing(id, character);
        }
        assertEquals(2 + Problems.MOST_KEPT, written.get());
        here = allowed;
        diagnosis.glyphMissing(id, 0xE002);
        assertEquals(List.of("marker:icons U+E001", "marker:icons", "marker:icons U+E002"), subjects());

        written.set(0);
        for (int frame = 0; frame < 100; frame++) {
            diagnosis.fontMissing(id);
        }
        assertEquals(1, written.get());
    }

    @Test
    void isNotHeldUpByTheWorstPackAServerCanSend() {
        String name = "marker:" + "/home".repeat(8_000);
        String many = "    a\n".repeat(100_000);
        String large = ("    " + name + "\n").repeat(LoggedProblems.MOST_LINES);
        for (Stay on : List.of(Visits.on(4, Visit.Access.NOT_LISTED), allowed)) {
            here = on;
            assertTimeoutPreemptively(Duration.ofSeconds(20), () -> {
                diagnosis.reloadStarted(true);
                logged(LoggedProblems.MISSING_REFERENCES, name, many);
                logged(LoggedProblems.MISSING_TEXTURES, name, many);
                assertEquals(on == allowed ? 200_000 : 0, count());
                diagnosis.reloadStarted(true);
                for (int i = 0; i < 20; i++) {
                    logged(LoggedProblems.MISSING_TEXTURES, name, large);
                }
                diagnosis.reloadStarted(true);
                for (int i = 0; i < 20_000; i++) {
                    logged(LoggedProblems.MODEL_NOT_FOUND, name + i);
                }
            });
        }
        diagnosis.reloadStarted(true);
        logged(LoggedProblems.MODEL_NOT_FOUND, "marker:gem");
        assertEquals(List.of("marker:gem"), subjects());
    }

    private void logged(String format, Object... arguments) {
        diagnosis.logged(1, "WARN", "game", format, arguments, () -> "", null);
    }

    private long count() {
        ClientDiagnostics seen = read();
        return seen.problemsDropped() + seen.problems().stream().mapToLong(Problem::count).sum();
    }

    @Test
    void isNotHeldUpWhileItDrawsByNamesWithOneHash() {
        List<String> fonts = ProblemsTest.namesWithOneHash().subList(0, Problems.MOST_KEPT - 1);
        assertTimeoutPreemptively(Duration.ofSeconds(20), () -> {
            for (int frame = 0; frame < 3_000; frame++) {
                fonts.forEach(font -> diagnosis.glyphMissing(font, 'A'));
            }
        });
        assertEquals(fonts.size(), count());
    }

    @Test
    void keepsOnlySoManyLettersOfTheNamesItHasDrawn() {
        int length = 40_000;
        for (int i = 0; i < 3 * Drawn.MOST_LETTERS / length; i++) {
            diagnosis.itemModelMissing((char) ('A' + i) + "a".repeat(length - 1));
        }
        assertEquals(Drawn.MOST_LETTERS / length, count());
        diagnosis.fontMissing("marker:lost");
        assertEquals("marker:lost", subjects().getLast());
        diagnosis.modelsReplaced();
        diagnosis.itemModelMissing("marker:gem");
        assertEquals(List.of("marker:lost", "marker:gem"), subjects());
    }

    @Test
    void remembersOnlyTheNewestMissingFonts() {
        for (int i = 0; i <= Diagnosis.MOST_FONTS; i++) {
            diagnosis.fontMissing("marker:lost" + i);
        }
        diagnosis.glyphMissing("marker:lost1", 'A');
        diagnosis.glyphMissing("marker:lost0", 'A');
        assertEquals("marker:lost0 U+0041", subjects().getLast());
        assertEquals(Diagnosis.MOST_FONTS + 2, subjects().size());
    }

    @Test
    void leavesTheProblemsOfASingleplayerWorldThere() {
        here = Stay.LOCAL;
        diagnosis.reloadStarted(false);
        here = new Stay(1, null, false);
        GAME.error("Failed to load model {}", "marker:models/item/coin.json", new IllegalStateException("broken"));
        diagnosis.itemModelMissing("world:gem");
        diagnosis.fontMissing("world:lost");
        diagnosis.glyphMissing("world:icons", 0xE001);
        here = allowed;
        assertEquals(List.of("marker:models/item/coin.json"), subjects());
        diagnosis.glyphMissing("world:icons", 0xE001);
        assertEquals(List.of("marker:models/item/coin.json", "world:icons U+E001"), subjects());
    }

    @Test
    void holdsTheLogBackUntilTheNameOfTheServerIsKnown() {
        here = Visits.on(4, Visit.Access.LOOKING_UP);
        GAME.info("Connected");
        assertEquals(List.of(), read().log().items());
        Visits.judge(here.visit(), Visit.Access.NOT_LISTED);
        diagnosis.frameStarted();
        Visits.judge(here.visit(), Visit.Access.LOOKING_UP);
        GAME.info("Loaded");
        Visits.judge(here.visit(), Visit.Access.ALLOWED);
        assertEquals(List.of("Loaded"), read().log().items().stream().map(LogLine::message).toList());
    }

    private List<String> subjects() {
        return read().problems().stream().map(Problem::subject).toList();
    }

    private ClientDiagnostics read() {
        return read(null);
    }

    private ClientDiagnostics read(String disconnect) {
        GameState state = new GameState(true, null, false, false, false, true, null, null, 1, "gpu");
        Place place = new Place(ClientPhase.PLAY, 3, "localhost", allowed.visit(), null);
        return diagnosis.read(new Sighting(state, place, true, 0), connection, DiagnosticsQuery.latest(), disconnect);
    }

    private static Stay relayed() {
        return new Stay(1, new Visit(null, Visits.judged(Visit.Access.ALLOWED).remote()), false);
    }
}
