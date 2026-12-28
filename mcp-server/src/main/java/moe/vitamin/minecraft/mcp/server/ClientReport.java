package moe.vitamin.minecraft.mcp.server;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.IntFunction;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import moe.vitamin.minecraft.mcp.contract.ResponseBudget;
import moe.vitamin.minecraft.mcp.contract.client.ActResult;
import moe.vitamin.minecraft.mcp.contract.client.ActStepResult;
import moe.vitamin.minecraft.mcp.contract.client.ActTarget;
import moe.vitamin.minecraft.mcp.contract.client.ClientDiagnostics;
import moe.vitamin.minecraft.mcp.contract.client.ClientLogCursor;
import moe.vitamin.minecraft.mcp.contract.client.ClientState;
import moe.vitamin.minecraft.mcp.testkit.ClientActions;

final class ClientReport {

    private static final ObjectMapper MAPPER = new ObjectMapper()
            .addMixIn(ClientState.class, WindowOnlyWhenKnown.class);
    private static final Pattern UNPRINTABLE =
            Pattern.compile("[\\p{Cc}\\p{Cf}\\p{Zl}\\p{Zp}]");
    private static final Pattern UNPRINTABLE_IN_LINES =
            Pattern.compile("[\\p{Cc}\\p{Cf}\\p{Zl}\\p{Zp}&&[^\\n\\t]]");

    private static final int MAX_TEXT = 200;
    private static final int SHORT_TEXT = 40;
    private static final int MAX_REASON = 500;
    private static final int MAX_MESSAGE = 2_000;
    private static final int MAX_THROWN = 4_000;
    private static final int SHORT_LINE = 1_000;
    private static final int LISTS_BYTES = 10 * 1024;
    private static final int EXCERPT_LINE = 500;
    private static final int EXCERPT_BYTES = 8 * 1024;

    private ClientReport() {
    }

    record Waited(long millis, String screen) {
    }

    interface WindowOnlyWhenKnown {

        @JsonInclude(JsonInclude.Include.NON_NULL)
        ClientState.Window window();
    }

    static String printable(String text, int most) {
        return text == null ? null : first(UNPRINTABLE.matcher(text).replaceAll(""), most);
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

    static ObjectNode diagnostics(
            ObjectNode about, ClientDiagnostics found, boolean readingOn) {
        int every = found.log().items().size();
        ObjectNode whole =
                diagnostics(about, found, readingOn, every, MAX_MESSAGE, Integer.MAX_VALUE);
        if (fits(whole)) {
            return whole;
        }
        int least = Math.min(1, every);
        ObjectNode fullLines = largest(least, every, kept ->
                diagnostics(about, found, readingOn, kept, MAX_MESSAGE, LISTS_BYTES));
        ObjectNode best = fullLines != null ? fullLines : largest(least, every, kept ->
                diagnostics(about, found, readingOn, kept, SHORT_LINE, LISTS_BYTES));
        if (best == null) {
            return diagnostics(about, found, readingOn, least, SHORT_LINE, LISTS_BYTES);
        }
        int lines = best.path("log").path("items").size();
        int lineText = fullLines != null ? MAX_MESSAGE : SHORT_LINE;
        ObjectNode fullerLists = largest(LISTS_BYTES, ResponseBudget.DEFAULT.maxBytes(), bytes ->
                diagnostics(about, found, readingOn, lines, lineText, bytes));
        return fullerLists != null ? fullerLists : best;
    }

    static ObjectNode acted(ObjectNode about, ClientActions.Plan plan, ActResult result,
            Map<Integer, Waited> waits) {
        int all = plan.actions().size();
        return largest(0, all, kept -> acted(about, plan, result, waits, all - kept));
    }

    private static ObjectNode acted(ObjectNode about, ClientActions.Plan plan, ActResult result,
            Map<Integer, Waited> waits, int first) {
        ObjectNode answer = about.deepCopy();
        answer.put("screen", printable(result.screen(), MAX_TEXT));
        answer.put("ticks", result.ticks());
        ArrayNode steps = answer.putArray("steps");
        for (int action = first; action < plan.actions().size(); action++) {
            ObjectNode step = steps.addObject();
            step.put("step", action + 1);
            step.put("action", plan.actions().get(action));
            Waited waited = waits.get(action);
            if (waited != null) {
                step.put("waitedMillis", waited.millis());
                put(step, "screen", waited.screen());
                continue;
            }
            List<ActStepResult> inputs = plan.of(action, result.results());
            inputs.forEach(input -> into(step, input));
            if (!inputs.isEmpty()) {
                put(step, "screen", inputs.getLast().screen());
            }
        }
        ArrayNode shortcuts = answer.putArray("shortcuts");
        result.shortcuts().forEach(shortcut -> shortcuts.add(printable(shortcut, SHORT_TEXT)));
        if (first > 0) {
            answer.putArray("shortened").add(
                    "'steps' to the last " + (plan.actions().size() - first));
        }
        return answer;
    }

    private static void into(ObjectNode step, ActStepResult input) {
        ActTarget at = input.at();
        if (at != null) {
            ObjectNode found = step.putObject("at");
            put(found, "block", at.block());
            put(found, "face", at.face());
            put(found, "entity", at.entity());
            put(found, "entityType", at.entityType());
            if (at.slot() != null) {
                found.put("slot", at.slot());
            }
            put(found, "widget", at.widget());
        }
        if (input.yaw() != null) {
            step.put("yaw", input.yaw());
        }
        if (input.pitch() != null) {
            step.put("pitch", input.pitch());
        }
        if (input.verified() != null) {
            step.put("verified", input.verified() && step.path("verified").asBoolean(true));
        }
    }

    private static void put(ObjectNode into, String name, String text) {
        if (text != null) {
            into.put(name, printable(text, MAX_TEXT));
        }
    }

    static String excerpt(String client, List<ClientDiagnostics.LogLine> lines, String unread,
            String whyUnread) {
        ArrayNode kept = MAPPER.createArrayNode();
        Set<String> cut = new LinkedHashSet<>();
        int bytes = 0;
        for (int i = lines.size() - 1; i >= 0; i--) {
            Set<String> cutHere = new LinkedHashSet<>();
            ObjectNode entry = (ObjectNode) clean(
                    "", MAPPER.valueToTree(lines.get(i)), MAX_TEXT, EXCERPT_LINE, cutHere);
            entry.remove("sequence");
            if (entry.path("thrown").isNull()) {
                entry.remove("thrown");
            }
            bytes += size(entry);
            if (bytes > EXCERPT_BYTES) {
                break;
            }
            kept.insert(0, entry);
            cut.addAll(cutHere);
        }
        int leftOut = lines.size() - kept.size();
        return kept
                + (cut.isEmpty() ? "" : " (shortened: " + String.join(", ", cut) + ")")
                + (leftOut == 0 ? "" : " (left out " + leftOut + " earlier lines; "
                        + readWith(new ClientLogCursor(client, lines.get(0).sequence())) + ")")
                + (unread == null ? "" : " (" + whyUnread + "; " + readWith(unread) + ")");
    }

    private static String readWith(Object cursor) {
        return "client_inspect what='diagnostics' cursor='" + cursor + "' reads them";
    }

    private static ObjectNode state(
            ObjectNode about, ClientState state, int tooltipLines, int text, int slots) {
        ObjectNode read = MAPPER.valueToTree(state);
        Set<String> shortened = new LinkedHashSet<>();
        JsonNode listed = read.path("screen").path("slots");
        if (tooltipLines < ClientState.MOST_TOOLTIP_LINES) {
            listed.forEach(slot -> keep(slot.path("item").path("tooltip"), tooltipLines));
            shortened.add("tooltips to " + tooltipLines + " lines each");
        }
        if (slots < listed.size()) {
            shortened.add("slots to the first " + slots + " of " + listed.size());
            keep(listed, slots);
        }
        if (!shortened.isEmpty() && read.path("screen") instanceof ObjectNode screen) {
            screen.put("truncated", true);
        }
        clean("", read, text, MAX_MESSAGE, shortened);
        return answer(about, read, shortened);
    }

    private static ObjectNode diagnostics(ObjectNode about, ClientDiagnostics found,
            boolean readingOn, int lines, int lineText, int listsBytes) {
        ObjectNode read = MAPPER.valueToTree(found);
        ObjectNode header = about.deepCopy();
        Set<String> shortened = new LinkedHashSet<>();
        JsonNode packs = read.remove("packs");
        JsonNode problems = read.remove("problems");
        if (readingOn) {
            header.put("packCount", packs.size());
            header.put("problemCount", problems.size()
                    + read.remove("problemsDropped").asLong());
            if (!packs.isEmpty() || !problems.isEmpty()) {
                shortened.add("packs and problems to their number; leave out cursor to read them");
            }
        } else {
            ArrayNode packsKept = firstPacks(packs,
                    Math.max(listsBytes / 2, listsBytes - size(problems)), shortened);
            ArrayNode problemsKept = problemsOfEveryKind(
                    problems, listsBytes - size(packsKept), shortened);
            header.set("packs", packsKept);
            header.set("problems", problemsKept);
            if (problemsKept.size() < problems.size()) {
                read.put("problemsDropped", read.path("problemsDropped").asLong()
                        + problems.size() - problemsKept.size());
            }
        }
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
        clean("", read, MAX_TEXT, lineText, shortened);
        return answer(header, read, shortened);
    }

    private static ArrayNode firstPacks(JsonNode packs, int bytes, Set<String> shortened) {
        ArrayNode kept = MAPPER.createArrayNode();
        int used = size(kept);
        for (JsonNode entry : packs) {
            Set<String> cut = new LinkedHashSet<>();
            JsonNode cleaned = clean("", entry, MAX_TEXT, MAX_MESSAGE, cut);
            used += size(cleaned) + 1;
            if (used > bytes) {
                shortened.add("packs to the first " + kept.size() + ", leaving out "
                        + (packs.size() - kept.size()));
                break;
            }
            kept.add(cleaned);
            shortened.addAll(cut);
        }
        return kept;
    }

    private static ArrayNode problemsOfEveryKind(
            JsonNode problems, int bytes, Set<String> shortened) {
        Map<String, Deque<Integer>> waiting = new LinkedHashMap<>();
        Map<String, Integer> found = new LinkedHashMap<>();
        for (int i = 0; i < problems.size(); i++) {
            String kind = printable(problems.path(i).path("kind").asText(), MAX_TEXT);
            waiting.computeIfAbsent(kind, first -> new ArrayDeque<>()).add(i);
            found.merge(kind, 1, Integer::sum);
        }
        Map<Integer, JsonNode> kept = new TreeMap<>();
        int used = size(MAPPER.createArrayNode());
        List<Deque<Integer>> open = new ArrayList<>(waiting.values());
        while (!open.isEmpty()) {
            for (Iterator<Deque<Integer>> kinds = open.iterator(); kinds.hasNext(); ) {
                Deque<Integer> kind = kinds.next();
                Set<String> cut = new LinkedHashSet<>();
                JsonNode cleaned = clean(
                        "", problems.path(kind.element()), MAX_TEXT, MAX_MESSAGE, cut);
                int added = size(cleaned) + 1;
                if (used + added > bytes) {
                    kinds.remove();
                    continue;
                }
                used += added;
                kept.put(kind.remove(), cleaned);
                shortened.addAll(cut);
                if (kind.isEmpty()) {
                    kinds.remove();
                }
            }
        }
        if (kept.size() < problems.size()) {
            shortened.add("problems, leaving out " + waiting.entrySet().stream()
                    .filter(kind -> !kind.getValue().isEmpty())
                    .map(kind -> kind.getValue().size() + " of " + found.get(kind.getKey())
                            + " " + kind.getKey())
                    .collect(Collectors.joining(", ")));
        }
        return MAPPER.createArrayNode().addAll(kept.values());
    }

    private static ObjectNode answer(
            ObjectNode about, ObjectNode read, Set<String> shortened) {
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

    private static JsonNode clean(
            String name, JsonNode node, int text, int line, Set<String> cut) {
        if (node instanceof ObjectNode object) {
            object.fieldNames().forEachRemaining(field ->
                    object.set(field, clean(field, object.get(field), text, line, cut)));
        } else if (node instanceof ArrayNode array) {
            for (int i = 0; i < array.size(); i++) {
                array.set(i, clean(name, array.get(i), text, line, cut));
            }
        } else if (node.isTextual()) {
            boolean inLines = List.of("message", "thrown", "detail", "failure", "disconnect")
                    .contains(name);
            int most = switch (name) {
                case "message" -> line;
                case "thrown" -> line == MAX_MESSAGE ? MAX_THROWN : line;
                case "detail", "failure", "disconnect", "url" -> MAX_REASON;
                case "id", "type", "dimension", "nextCursor" -> MAX_TEXT;
                default -> text;
            };
            String visible = (inLines ? UNPRINTABLE_IN_LINES : UNPRINTABLE)
                    .matcher(node.asText()).replaceAll("");
            String kept = first(visible, most);
            if (kept.length() < visible.length()) {
                cut.add("'" + name + "' to " + most + " characters");
            }
            return MAPPER.getNodeFactory().textNode(kept);
        }
        return node;
    }

    private static String first(String text, int most) {
        return text.codePointCount(0, text.length()) <= most
                ? text
                : text.substring(0, text.offsetByCodePoints(0, most));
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
