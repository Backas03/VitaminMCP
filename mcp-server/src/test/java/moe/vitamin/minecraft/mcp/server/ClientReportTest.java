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

        ObjectNode diagnostics = StandInMod.fixture("diagnostics-broken-packs");
        ObjectNode found = ClientReport.diagnostics(
                about(), MAPPER.treeToValue(diagnostics, ClientDiagnostics.class));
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
                    .filter(line -> line.sequence() >= from).toList(), 1_600));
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
                new ClientDiagnostics.Log(List.of(line(5, wide, wide), line(6, "after", null)),
                        "client-" + ID + ":7", false, 0)));

        assertFits(found);
        assertEquals(40, found.path("problems").size());
        assertEquals(1, found.path("log").path("items").size());
        assertEquals(5, found.path("log").path("items").path(0).path("sequence").asInt());
        assertEquals("client-" + ID + ":6", found.path("log").path("nextCursor").asText());
        assertTrue(found.path("log").path("truncated").asBoolean());
        assertEquals(List.of("log to the first 1 of 2 lines; pass nextCursor to read on",
                "log texts to 300 characters"), shortened(found));
    }

    @Test
    void problemsThatAloneAreTooMuchAreCountedAsDropped() {
        List<ClientDiagnostics.Problem> problems = Collections.nCopies(200,
                new ClientDiagnostics.Problem("missing_texture", "a".repeat(200),
                        "\uac00".repeat(500), 1));
        ObjectNode found = ClientReport.diagnostics(about(), new ClientDiagnostics("play", 3, true,
                null, new ClientDiagnostics.Reload(false, null), List.of(), problems, 5, null,
                new ClientDiagnostics.Log(List.of(line(1, "one", null)),
                        "client-" + ID + ":2", false, 0)));

        assertFits(found);
        int kept = found.path("problems").size();
        assertTrue(kept > 0 && kept < 200, "kept " + kept);
        assertEquals(205 - kept, found.path("problemsDropped").asInt());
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
                        List.of(), "client-" + ID + ":2", false, 0)));

        assertFits(found);
        assertTrue(found.path("packs").size() > 0);
        assertEquals(1, shortened(found).size());
    }

    @Test
    void textIsCleanedOfWhatCannotBeSeenButKeepsCustomGlyphsAndLines() {
        ObjectNode read = ClientReport.state(about(), chest(1, 1, "Sh\nop\u202e\ue001\u0007"));
        assertEquals("Shop\ue001", read.path("screen").path("slots").path(0).path("item")
                .path("name").asText());

        ObjectNode found = ClientReport.diagnostics(about(), log(
                List.of(line(1, "one\n\ttwo\u001b\u202e", "at a\nat b\u0007")), 2));
        JsonNode line = found.path("log").path("items").path(0);
        assertEquals("one\n\ttwo", line.path("message").asText());
        assertEquals("at a\nat b", line.path("thrown").asText());
    }

    @Test
    void anExcerptForAFailedStepIsBoundedAndSaysThereIsMore() throws Exception {
        assertEquals("[]", ClientReport.excerpt(
                new ClientDiagnostics.Log(List.of(), "client-" + ID + ":0", false, 0)));

        List<ClientDiagnostics.LogLine> lines = IntStream.range(0, 50)
                .mapToObj(i -> line(i, i + "\uac00".repeat(2_000), null)).toList();
        String excerpt = ClientReport.excerpt(
                new ClientDiagnostics.Log(lines, "client-" + ID + ":50", false, 0));

        assertTrue(excerpt.getBytes(StandardCharsets.UTF_8).length < 9 * 1024);
        assertTrue(excerpt.endsWith("and more, which client_inspect what='diagnostics' reads"),
                excerpt.substring(excerpt.length() - 80));
        JsonNode first = MAPPER.readTree(excerpt).path(0);
        assertEquals("0" + "\uac00".repeat(499), first.path("message").asText());
        assertFalse(first.has("thrown"));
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
                                new ClientState.Line(text, text)))));
    }

    private static ClientDiagnostics log(List<ClientDiagnostics.LogLine> lines, long next) {
        return new ClientDiagnostics("play", 3, true, null,
                new ClientDiagnostics.Reload(false, null), List.of(), List.of(), 0, null,
                new ClientDiagnostics.Log(lines, "client-" + ID + ":" + next, false, 0));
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
