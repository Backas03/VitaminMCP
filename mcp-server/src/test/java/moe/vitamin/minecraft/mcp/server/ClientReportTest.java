package moe.vitamin.minecraft.mcp.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.stream.IntStream;
import moe.vitamin.minecraft.mcp.contract.ResponseBudget;
import moe.vitamin.minecraft.mcp.contract.client.ClientDiagnostics;
import moe.vitamin.minecraft.mcp.contract.client.ClientLogCursor;
import moe.vitamin.minecraft.mcp.contract.client.ClientState;
import org.junit.jupiter.api.Test;

class ClientReportTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String ID = StandInMod.FIRST;

    @Test
    void anAnswerThatFitsIsTheClientsOwn() throws Exception {
        ObjectNode state = StandInMod.fixture("state-container");
        ObjectNode read = ClientReport.state(
                about(), MAPPER.treeToValue(state, ClientState.class));
        assertEquals(ID, read.remove("client").asText());
        assertEquals(state, MAPPER.readTree(read.toString()));

        ObjectNode sized = StandInMod.fixture("state-window");
        ObjectNode window = ClientReport.state(
                about(), MAPPER.treeToValue(sized, ClientState.class));
        assertEquals(ID, window.remove("client").asText());
        assertEquals(sized, MAPPER.readTree(window.toString()));

        ObjectNode diagnostics = StandInMod.fixture("diagnostics-broken-packs");
        ObjectNode found = ClientReport.diagnostics(
                about(), MAPPER.treeToValue(diagnostics, ClientDiagnostics.class), false);
        assertEquals(ID, found.remove("client").asText());
        assertEquals(diagnostics, MAPPER.readTree(found.toString()));
    }

    @Test
    void whatIsSaidAboutTheReadingWinsOverTheClientsOwnFields() throws Exception {
        ObjectNode about = about().put("synced", false).put("syncSkipped", "agent_wait_failed");

        ObjectNode read = ClientReport.state(about, MAPPER.treeToValue(
                StandInMod.fixture("state-container"), ClientState.class));

        assertFalse(read.path("synced").asBoolean());
        assertEquals("agent_wait_failed", read.path("syncSkipped").asText());
    }

    @Test
    void aFullChestLosesTooltipLinesBeforeAnythingElse() {
        ObjectNode read = ClientReport.state(about(), chest(90, 40, "x".repeat(20)));

        assertFits(read);
        JsonNode slots = read.path("screen").path("slots");
        assertEquals(90, slots.size());
        int kept = slots.path(0).path("item").path("tooltip").size();
        assertTrue(kept > 0 && kept < 40, "kept " + kept);
        assertEquals("x".repeat(20), slots.path(89).path("item").path("name").asText());
        assertTrue(read.path("screen").path("truncated").asBoolean());
        assertEquals(List.of("tooltips to " + kept + " lines each"), shortened(read));

        assertTrue(size(ClientReport.state(about(), chest(90, kept + 1, "x".repeat(20))))
                <= ResponseBudget.DEFAULT.maxBytes());
        assertEquals(kept, ClientReport.state(about(), chest(90, kept + 1, "x".repeat(20)))
                .path("screen").path("slots").path(0).path("item").path("tooltip").size());
    }

    @Test
    void theLargestStateAClientMaySendStillFits() {
        for (String text : List.of("\ud83d\ude00".repeat(200), "\"\\".repeat(100),
                "\ue001".repeat(200))) {
            ObjectNode read = ClientReport.state(about(), chest(200, 40, text));

            assertFits(read);
            assertTrue(read.path("screen").path("truncated").asBoolean());
            JsonNode slots = read.path("screen").path("slots");
            assertTrue(slots.size() > 40 && slots.size() <= 200, "slots " + slots.size());
            assertTrue(shortened(read).get(0).startsWith("tooltips to 0"),
                    shortened(read).toString());
            assertEquals(20, read.path("hud").path("bossBars").size());
        }
    }

    @Test
    void aLongLogIsReadToItsEndByFollowingTheCursor() {
        List<ClientDiagnostics.LogLine> all = IntStream.range(0, 200)
                .mapToObj(i -> line(1_000 + i * 3L, i + " " + "\uac00".repeat(i * 10 % 1_900),
                        i % 7 == 0 ? "at x\n".repeat(20) : null))
                .toList();
        List<Long> read = new ArrayList<>();
        ClientLogCursor cursor = new ClientLogCursor(ID, 0);
        int answers = 0;
        boolean more = true;
        while (more) {
            long from = cursor.next();
            ObjectNode found = ClientReport.diagnostics(about(), log(all.stream()
                    .filter(line -> line.sequence() >= from).toList(), 1_600), from > 0);
            assertFits(found);
            JsonNode items = found.path("log").path("items");
            assertTrue(items.size() > 0);
            items.forEach(line -> read.add(line.path("sequence").asLong()));
            more = found.path("log").path("truncated").asBoolean();
            assertEquals(more, found.has("shortened"));
            cursor = ClientLogCursor.parse(found.path("log").path("nextCursor").asText());
            answers++;
        }

        assertEquals(all.stream().map(ClientDiagnostics.LogLine::sequence).toList(), read);
        assertEquals(1_600, cursor.next());
        assertTrue(answers > 1);
    }

    @Test
    void aLongLineBesideManyProblemsIsCutRatherThanBlockingTheRest() {
        String wide = "\ud83d\ude00".repeat(5_000);
        List<ClientDiagnostics.Problem> problems = Collections.nCopies(40,
                new ClientDiagnostics.Problem("missing_model", "a".repeat(100), null, 1));
        ObjectNode found = ClientReport.diagnostics(about(), new ClientDiagnostics("play", 3, true,
                null, new ClientDiagnostics.Reload(false, null), List.of(), problems, 0, null,
                new ClientDiagnostics.Log(List.of(line(5, wide, wide), line(6, wide, wide),
                        line(7, wide, wide), line(8, "after", null)),
                        "client-" + ID + ":9", false, 0)), false);

        assertFits(found);
        assertEquals(40, found.path("problems").size());
        assertEquals(2, found.path("log").path("items").size());
        assertEquals(5, found.path("log").path("items").path(0).path("sequence").asInt());
        assertEquals("client-" + ID + ":7", found.path("log").path("nextCursor").asText());
        assertTrue(found.path("log").path("truncated").asBoolean());
        assertEquals(List.of("log to the first 2 of 4 lines; pass nextCursor to read on",
                "'message' to 1000 characters", "'thrown' to 1000 characters"),
                shortened(found));
    }

    @Test
    void problemsThatAloneAreTooMuchAreCountedAsDropped() {
        List<ClientDiagnostics.Problem> problems = Collections.nCopies(200,
                new ClientDiagnostics.Problem("missing_texture", "a".repeat(200),
                        "\uac00".repeat(500), 1));
        ObjectNode found = ClientReport.diagnostics(about(), new ClientDiagnostics("play", 3, true,
                null, new ClientDiagnostics.Reload(false, null), List.of(), problems, 5, null,
                new ClientDiagnostics.Log(List.of(line(1, "one", null)),
                        "client-" + ID + ":2", false, 0)), false);

        assertFits(found);
        int kept = found.path("problems").size();
        assertTrue(kept > 0 && kept < 200, "kept " + kept);
        assertEquals(205 - kept, found.path("problemsDropped").asInt());
        assertEquals(List.of("problems, leaving out " + (200 - kept)
                + " of 200 missing_texture"), shortened(found));
        assertEquals(1, found.path("log").path("items").size());
        assertEquals("client-" + ID + ":2", found.path("log").path("nextCursor").asText());
        assertFalse(found.path("log").path("truncated").asBoolean());
    }

    @Test
    void manyLongPacksStillFit() {
        ObjectNode found = ClientReport.diagnostics(about(), new ClientDiagnostics("play", 3, true,
                null, new ClientDiagnostics.Reload(false, "\uac00".repeat(9_000)),
                Collections.nCopies(500, new ClientDiagnostics.Pack(
                        ID, "http://127.0.0.1/" + "a".repeat(900), true, "waiting")),
                List.of(), 0, "\uac00".repeat(9_000), new ClientDiagnostics.Log(
                        List.of(), "client-" + ID + ":2", false, 0)), false);

        assertFits(found);
        int kept = found.path("packs").size();
        assertTrue(kept > 0);
        assertEquals(List.of("'url' to 500 characters",
                "packs to the first " + kept + ", leaving out " + (500 - kept),
                "'failure' to 500 characters", "'disconnect' to 500 characters"),
                shortened(found));
    }

    @Test
    void textIsCleanedOfWhatCannotBeSeenButKeepsCustomGlyphsAndLines() {
        ObjectNode read = ClientReport.state(about(), chest(1, 1, "Sh\nop\u202e\ue001\u0007"));
        assertEquals("Shop\ue001", read.path("screen").path("slots").path(0).path("item")
                .path("name").asText());

        ObjectNode found = ClientReport.diagnostics(about(), log(
                List.of(line(1, "one\n\ttwo\u001b\u202e", "at a\nat b\u0007")), 2), false);
        JsonNode line = found.path("log").path("items").path(0);
        assertEquals("one\n\ttwo", line.path("message").asText());
        assertEquals("at a\nat b", line.path("thrown").asText());
    }

    @Test
    void aPackWithManyProblemsStillLeavesRoomForTheLog() {
        List<ClientDiagnostics.Problem> problems = IntStream.range(0, 200)
                .mapToObj(i -> new ClientDiagnostics.Problem("missing_texture",
                        "marker:item/" + "a".repeat(100) + i, "in marker:model/" + i, 1))
                .toList();
        List<ClientDiagnostics.LogLine> all = IntStream.range(0, 120)
                .mapToObj(i -> line(i, i + " " + "x".repeat(120), null)).toList();

        List<Integer> answers = new ArrayList<>();
        List<Long> read = new ArrayList<>();
        ClientLogCursor cursor = new ClientLogCursor(ID, 0);
        boolean more = true;
        while (more) {
            long from = cursor.next();
            List<ClientDiagnostics.LogLine> page = all.stream()
                    .filter(line -> line.sequence() >= from).limit(50).toList();
            boolean end = page.get(page.size() - 1).sequence() == 119;
            ObjectNode found = ClientReport.diagnostics(about(), new ClientDiagnostics("play", 3,
                    true, null, new ClientDiagnostics.Reload(false, null), List.of(), problems, 5,
                    null, new ClientDiagnostics.Log(page, "client-" + ID + ":"
                            + (page.get(page.size() - 1).sequence() + 1), !end, 0)), from > 0);
            assertFits(found);
            if (from == 0) {
                int kept = found.path("problems").size();
                int bytes = found.path("problems").toString().length()
                        + found.path("packs").toString().length();
                assertTrue(bytes > 10 * 1024 - 300, "bytes " + bytes);
                assertEquals(List.of("problems, leaving out " + (200 - kept)
                        + " of 200 missing_texture"), shortened(found));
            } else {
                assertFalse(found.has("problems"));
                assertFalse(found.has("packs"));
                assertFalse(found.has("problemsDropped"));
                assertEquals(205, found.path("problemCount").asInt());
                assertEquals(0, found.path("packCount").asInt());
                assertEquals(List.of("packs and problems to their number; leave out cursor to "
                        + "read them"), shortened(found));
            }
            JsonNode items = found.path("log").path("items");
            items.forEach(line -> read.add(line.path("sequence").asLong()));
            answers.add(items.size());
            more = found.path("log").path("truncated").asBoolean();
            cursor = ClientLogCursor.parse(found.path("log").path("nextCursor").asText());
        }

        assertEquals(List.of(50, 50, 20), answers);
        assertEquals(all.stream().map(ClientDiagnostics.LogLine::sequence).toList(), read);
    }

    @Test
    void problemsUseTheRoomAShortLogLeaves() {
        List<ClientDiagnostics.Problem> problems = problems(200, "missing_texture", 40);

        ObjectNode all = ClientReport.diagnostics(
                about(), broken(problems, List.of(line(1, "one", null))), false);
        assertFits(all);
        assertTrue(all.path("problems").toString().length() > 15 * 1024);
        assertEquals(200, all.path("problems").size());
        assertFalse(all.has("shortened"));

        ObjectNode most = ClientReport.diagnostics(about(), broken(
                problems(200, "missing_texture", 150), List.of(line(1, "one", null))), false);
        assertFits(most);
        assertTrue(size(most) > ResponseBudget.DEFAULT.maxBytes() - 400, "bytes " + size(most));
        assertEquals(1, most.path("log").path("items").size());
    }

    @Test
    void aFullLogAndManyProblemsBothKeepTheirShare() {
        List<ClientDiagnostics.LogLine> lines = IntStream.range(0, 50)
                .mapToObj(i -> line(i, i + "x".repeat(700), null)).toList();
        ObjectNode found = ClientReport.diagnostics(
                about(), broken(problems(200, "missing_texture", 150), lines), false);

        assertFits(found);
        int bytes = found.path("problems").toString().length();
        assertTrue(bytes > 10 * 1024 - 300 && bytes < 12 * 1024, "bytes " + bytes);
        int kept = found.path("log").path("items").size();
        assertTrue(kept > 12 && kept < 50, "lines " + kept);
        assertEquals("client-" + ID + ":" + kept,
                found.path("log").path("nextCursor").asText());
        assertEquals(List.of("problems, leaving out " + (200 - found.path("problems").size())
                + " of 200 missing_texture", "log to the first " + kept
                + " of 50 lines; pass nextCursor to read on"), shortened(found));
    }

    @Test
    void everyKindOfProblemKeepsItsShareInTheOrderTheyWereFound() {
        List<ClientDiagnostics.Problem> problems =
                new ArrayList<>(problems(150, "missing_texture", 150));
        problems.addAll(problems(49, "missing_model", 150));
        problems.addAll(problems(1, "missing_font", 150));

        ObjectNode found = ClientReport.diagnostics(
                about(), broken(problems, List.of(line(1, "one", null))), false);

        assertFits(found);
        List<String> kinds = new ArrayList<>();
        List<String> subjects = new ArrayList<>();
        found.path("problems").forEach(problem -> {
            kinds.add(problem.path("kind").asText());
            subjects.add(problem.path("subject").asText());
        });
        int textures = Collections.frequency(kinds, "missing_texture");
        int models = Collections.frequency(kinds, "missing_model");
        assertEquals(1, Collections.frequency(kinds, "missing_font"));
        assertTrue(models == 49 || Math.abs(textures - models) <= 1, textures + " " + models);
        assertEquals(problems.stream().map(ClientDiagnostics.Problem::subject)
                .filter(subjects::contains).toList(), subjects);
        assertEquals(List.of("problems, leaving out " + (150 - textures)
                + " of 150 missing_texture" + (models == 49 ? "" : ", " + (49 - models)
                + " of 49 missing_model")), shortened(found));
    }

    @Test
    void everyTextThatWasCutIsNamedAndNothingElseIs() {
        for (int more : new int[] {0, 1}) {
            ObjectNode found = ClientReport.diagnostics(about(), new ClientDiagnostics("play", 3,
                    true, null, new ClientDiagnostics.Reload(false, "f".repeat(500 + more)),
                    List.of(new ClientDiagnostics.Pack(ID, "u".repeat(500 + more), true, "ok")),
                    List.of(new ClientDiagnostics.Problem("missing_font", "s".repeat(200 + more),
                            "d".repeat(500 + more), 1)), 0, "c".repeat(500 + more),
                    new ClientDiagnostics.Log(List.of(new ClientDiagnostics.LogLine(1, 1, 3,
                            "warn", "l".repeat(200 + more), "m".repeat(2_000 + more),
                            "t".repeat(4_000 + more))), "client-" + ID + ":2", false, 0)), false);

            assertEquals(more == 0 ? List.of() : List.of("'url' to 500 characters",
                    "'subject' to 200 characters", "'detail' to 500 characters",
                    "'failure' to 500 characters", "'disconnect' to 500 characters",
                    "'logger' to 200 characters", "'message' to 2000 characters",
                    "'thrown' to 4000 characters"), shortened(found));

            ObjectNode state = ClientReport.state(about(), chest(1, 1, "n".repeat(200 + more)));
            assertEquals(more == 1, shortened(state).contains("'name' to 200 characters"));
            assertEquals(more == 1, shortened(state).contains("'tooltip' to 200 characters"));
            assertEquals(more == 1, state.has("shortened"));
        }
    }

    @Test
    void anExcerptForAFailedStepKeepsTheLastLinesAndSaysWhatItLeftOut() throws Exception {
        assertEquals("[]", ClientReport.excerpt(ID, List.of(), null, null));
        String whole = ClientReport.excerpt(ID, List.of(line(1, "only", null)), null, "x");
        assertEquals("only", MAPPER.readTree(whole).path(0).path("message").asText());
        assertTrue(whole.endsWith("}]"), whole);

        List<ClientDiagnostics.LogLine> lines = IntStream.range(10, 60)
                .mapToObj(i -> line(i, i + "\uac00".repeat(2_000), null)).toList();
        String excerpt = ClientReport.excerpt(
                ID, lines, "client-" + ID + ":60", "there was no time for the rest");

        assertTrue(excerpt.getBytes(StandardCharsets.UTF_8).length < 9 * 1024);
        JsonNode kept = MAPPER.readTree(excerpt);
        assertTrue(kept.size() > 2, "kept " + kept.size());
        assertEquals("59" + "\uac00".repeat(498),
                kept.path(kept.size() - 1).path("message").asText());
        assertTrue(kept.path(0).path("message").asText().startsWith(60 - kept.size() + "\uac00"));
        assertFalse(kept.path(0).has("thrown"));
        assertTrue(excerpt.endsWith("] (shortened: 'message' to 500 characters) (left out "
                + (50 - kept.size()) + " earlier lines; client_inspect what='diagnostics' "
                + "cursor='client-" + ID + ":10' reads them) (there was no time for the "
                + "rest; client_inspect what='diagnostics' cursor='client-" + ID
                + ":60' reads them)"), excerpt.substring(excerpt.length() - 400));
    }

    private static ObjectNode about() {
        return MAPPER.createObjectNode().put("client", ID);
    }

    private static ClientState chest(int slots, int tooltipLines, String text) {
        List<ClientState.Slot> listed = IntStream.range(0, slots)
                .mapToObj(i -> new ClientState.Slot(i, ClientState.Slot.MENU, i, 100 + i, 200, 32,
                        32, new ClientState.Item("minecraft:diamond", 64, text,
                                Collections.nCopies(tooltipLines, text))))
                .toList();
        return new ClientState("play", 3, true, null, 18_342, 143, true, false, false, true,
                new ClientState.Player(0.5, 151, -3.5, 0, 0, "minecraft:overworld"),
                new ClientState.Screen("ContainerScreen", text, true, listed, false),
                new ClientState.Hud(Collections.nCopies(20, new ClientState.BossBar(text, 0.5f)),
                        text, text, text, new ClientState.Sidebar(text, Collections.nCopies(15,
                                new ClientState.Line(text, text))), false),
                new ClientState.Window(7_680, 4_320, 16, 480, 270));
    }

    private static ClientDiagnostics log(List<ClientDiagnostics.LogLine> lines, long next) {
        return new ClientDiagnostics("play", 3, true, null,
                new ClientDiagnostics.Reload(false, null), List.of(), List.of(), 0, null,
                new ClientDiagnostics.Log(lines, "client-" + ID + ":" + next, false, 0));
    }

    private static ClientDiagnostics broken(
            List<ClientDiagnostics.Problem> problems, List<ClientDiagnostics.LogLine> lines) {
        return new ClientDiagnostics("play", 3, true, null,
                new ClientDiagnostics.Reload(false, null), List.of(), problems, 0, null,
                new ClientDiagnostics.Log(lines, "client-" + ID + ":" + lines.size(), false, 0));
    }

    private static List<ClientDiagnostics.Problem> problems(int count, String kind, int text) {
        return IntStream.range(0, count).mapToObj(i -> new ClientDiagnostics.Problem(
                kind, kind + i + "a".repeat(text), null, 1)).toList();
    }

    private static ClientDiagnostics.LogLine line(long sequence, String message, String thrown) {
        return new ClientDiagnostics.LogLine(
                sequence, 1_766_700_000_000L, 3, "warn", "a.b.C", message, thrown);
    }

    private static List<String> shortened(ObjectNode result) {
        List<String> said = new ArrayList<>();
        result.path("shortened").forEach(what -> said.add(what.asText()));
        return said;
    }

    private static int size(ObjectNode result) {
        return result.toString().getBytes(StandardCharsets.UTF_8).length;
    }

    private static void assertFits(ObjectNode result) {
        assertTrue(size(result) <= ResponseBudget.DEFAULT.maxBytes(), "bytes " + size(result));
    }
}
