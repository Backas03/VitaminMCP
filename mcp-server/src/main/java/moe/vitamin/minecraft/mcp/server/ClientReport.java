package moe.vitamin.minecraft.mcp.server;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.function.IntFunction;
import java.util.regex.Pattern;
import moe.vitamin.minecraft.mcp.contract.ResponseBudget;
import moe.vitamin.minecraft.mcp.contract.client.ClientDiagnostics;
import moe.vitamin.minecraft.mcp.contract.client.ClientLogCursor;
import moe.vitamin.minecraft.mcp.contract.client.ClientState;

final class ClientReport {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final Pattern UNPRINTABLE =
            Pattern.compile("[\\p{Cc}\\p{Cf}\\p{Zl}\\p{Zp}]");
    private static final Pattern UNPRINTABLE_IN_LINES =
            Pattern.compile("[\\p{Cc}\\p{Cf}\\p{Zl}\\p{Zp}&&[^\\n\\t]]");

    private static final int MAX_TEXT = 200;
    private static final int SHORT_TEXT = 40;
    private static final int MAX_REASON = 500;
    private static final int MAX_MESSAGE = 2_000;
    private static final int MAX_THROWN = 4_000;
    private static final int SHORT_LINE = 300;
    private static final int EXCERPT_LINE = 500;
    private static final int EXCERPT_BYTES = 8 * 1024;

    private ClientReport() {
    }

    static String printable(String text, int most) {
        return clean(text, most, UNPRINTABLE);
    }

    static ObjectNode state(ObjectNode about, ClientState state) {
        int slots = state.screen() == null ? 0 : state.screen().slots().size();
        ObjectNode whole = state(about, state, ClientState.MOST_TOOLTIP_LINES, MAX_TEXT, slots);
        if (fits(whole)) {
            return whole;
        }
        ObjectNode fewerLines = largest(0, ClientState.MOST_TOOLTIP_LINES - 1,
                lines -> state(about, state, lines, MAX_TEXT, slots));
        if (fewerLines != null) {
            return fewerLines;
        }
        ObjectNode fewerSlots = largest(0, slots,
                kept -> state(about, state, 0, SHORT_TEXT, kept));
        return fewerSlots != null ? fewerSlots : state(about, state, 0, SHORT_TEXT, 0);
    }

    static ObjectNode diagnostics(ObjectNode about, ClientDiagnostics found) {
        int lines = found.log().items().size();
        int problems = found.problems().size();
        int packs = found.packs().size();
        ObjectNode whole = diagnostics(about, found, lines, MAX_MESSAGE, problems, packs);
        if (fits(whole)) {
            return whole;
        }
        ObjectNode fewerLines = largest(1, lines - 1,
                kept -> diagnostics(about, found, kept, MAX_MESSAGE, problems, packs));
        if (fewerLines != null) {
            return fewerLines;
        }
        int one = Math.min(1, lines);
        ObjectNode fewerProblems = largest(0, problems,
                kept -> diagnostics(about, found, one, SHORT_LINE, kept, packs));
        if (fewerProblems != null) {
            return fewerProblems;
        }
        ObjectNode fewerPacks = largest(0, packs,
                kept -> diagnostics(about, found, one, SHORT_LINE, 0, kept));
        return fewerPacks != null
                ? fewerPacks
                : diagnostics(about, found, one, SHORT_LINE, 0, 0);
    }

    static String excerpt(ClientDiagnostics.Log log) {
        ArrayNode kept = MAPPER.createArrayNode();
        int bytes = 0;
        for (ClientDiagnostics.LogLine line : log.items()) {
            ObjectNode entry = (ObjectNode) clean("", MAPPER.valueToTree(line), MAX_TEXT);
            entry.remove("sequence");
            cutLine(entry, EXCERPT_LINE);
            if (entry.path("thrown").isNull()) {
                entry.remove("thrown");
            }
            bytes += size(entry);
            if (bytes > EXCERPT_BYTES) {
                break;
            }
            kept.add(entry);
        }
        return kept + (kept.size() < log.items().size() || log.truncated()
                ? " and more, which client_inspect what='diagnostics' reads" : "");
    }

    private static ObjectNode state(
            ObjectNode about, ClientState state, int tooltipLines, int text, int slots) {
        ObjectNode read = (ObjectNode) clean("", MAPPER.valueToTree(state), text);
        List<String> shortened = new ArrayList<>();
        if (tooltipLines < ClientState.MOST_TOOLTIP_LINES) {
            read.path("screen").path("slots").forEach(slot ->
                    keep(slot.path("item").path("tooltip"), tooltipLines));
            shortened.add("tooltips to " + tooltipLines + " lines each");
        }
        if (text < MAX_TEXT) {
            shortened.add("names and texts to " + text + " characters");
        }
        JsonNode listed = read.path("screen").path("slots");
        if (slots < listed.size()) {
            shortened.add("slots to the first " + slots + " of " + listed.size());
            keep(listed, slots);
        }
        if (!shortened.isEmpty() && read.path("screen") instanceof ObjectNode screen) {
            screen.put("truncated", true);
        }
        return answer(about, read, shortened);
    }

    private static ObjectNode diagnostics(ObjectNode about, ClientDiagnostics found, int lines,
            int lineText, int problems, int packs) {
        ObjectNode read = (ObjectNode) clean("", MAPPER.valueToTree(found), MAX_TEXT);
        List<String> shortened = new ArrayList<>();
        ObjectNode log = (ObjectNode) read.path("log");
        List<ClientDiagnostics.LogLine> items = found.log().items();
        if (lines < items.size()) {
            shortened.add("log to the first " + lines + " of " + items.size()
                    + " lines; pass nextCursor to read on");
            keep(log.path("items"), lines);
            log.put("nextCursor", new ClientLogCursor(
                    about.path("client").asText(), items.get(lines).sequence()).toString());
            log.put("truncated", true);
        }
        if (lineText < MAX_MESSAGE && lines > 0) {
            shortened.add("log texts to " + lineText + " characters");
            log.path("items").forEach(line -> cutLine((ObjectNode) line, lineText));
        }
        if (problems < found.problems().size()) {
            shortened.add("problems to the first " + problems + " of " + found.problems().size());
            keep(read.path("problems"), problems);
            read.put("problemsDropped",
                    found.problemsDropped() + found.problems().size() - problems);
        }
        if (packs < found.packs().size()) {
            shortened.add("packs to the first " + packs + " of " + found.packs().size());
            keep(read.path("packs"), packs);
        }
        return answer(about, read, shortened);
    }

    private static ObjectNode answer(ObjectNode about, ObjectNode read, List<String> shortened) {
        ObjectNode result = about.deepCopy();
        read.fields().forEachRemaining(field -> {
            if (!result.has(field.getKey())) {
                result.set(field.getKey(), field.getValue());
            }
        });
        if (!shortened.isEmpty()) {
            ArrayNode said = result.putArray("shortened");
            shortened.forEach(said::add);
        }
        return result;
    }

    private static void keep(JsonNode list, int most) {
        if (list instanceof ArrayNode array) {
            while (array.size() > most) {
                array.remove(array.size() - 1);
            }
        }
    }

    private static void cutLine(ObjectNode line, int most) {
        for (String field : List.of("message", "thrown")) {
            line.put(field, clean(line.path(field).asText(null), most, UNPRINTABLE_IN_LINES));
        }
    }

    private static JsonNode clean(String name, JsonNode node, int text) {
        if (node instanceof ObjectNode object) {
            object.fieldNames().forEachRemaining(
                    field -> object.set(field, clean(field, object.get(field), text)));
        } else if (node instanceof ArrayNode array) {
            for (int i = 0; i < array.size(); i++) {
                array.set(i, clean(name, array.get(i), text));
            }
        } else if (node.isTextual()) {
            String said = node.asText();
            return MAPPER.getNodeFactory().textNode(switch (name) {
                case "message" -> clean(said, MAX_MESSAGE, UNPRINTABLE_IN_LINES);
                case "thrown" -> clean(said, MAX_THROWN, UNPRINTABLE_IN_LINES);
                case "detail", "failure", "disconnect" ->
                        clean(said, MAX_REASON, UNPRINTABLE_IN_LINES);
                case "url" -> printable(said, MAX_REASON);
                case "id", "type", "dimension", "nextCursor" -> printable(said, MAX_TEXT);
                default -> printable(said, text);
            });
        }
        return node;
    }

    private static String clean(String text, int most, Pattern unwanted) {
        if (text == null) {
            return null;
        }
        String clean = unwanted.matcher(text).replaceAll("");
        return clean.codePointCount(0, clean.length()) <= most
                ? clean
                : clean.substring(0, clean.offsetByCodePoints(0, most));
    }

    private static ObjectNode largest(int least, int most, IntFunction<ObjectNode> cut) {
        ObjectNode best = null;
        int low = least;
        int high = most;
        while (low <= high) {
            int middle = (low + high) >>> 1;
            ObjectNode tried = cut.apply(middle);
            if (fits(tried)) {
                best = tried;
                low = middle + 1;
            } else {
                high = middle - 1;
            }
        }
        return best;
    }

    private static boolean fits(ObjectNode result) {
        return size(result) <= ResponseBudget.DEFAULT.maxBytes();
    }

    private static int size(JsonNode node) {
        return node.toString().getBytes(StandardCharsets.UTF_8).length;
    }
}
