package moe.vitamin.minecraft.mcp.testkit;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import moe.vitamin.minecraft.mcp.contract.client.ActExpect;
import moe.vitamin.minecraft.mcp.contract.client.ActRequest;
import moe.vitamin.minecraft.mcp.contract.client.ActStep;
import moe.vitamin.minecraft.mcp.contract.client.ActStepResult;
import moe.vitamin.minecraft.mcp.contract.client.WaitRequest;

public final class ClientActions {

    public static final String WAIT = "wait_ticks";
    public static final String COMMAND = "command";
    public static final String REJOIN = "rejoin";
    public static final int MAX_WAITS = 5;
    public static final int MAX_WAITING_MILLIS = 50_000;
    public static final int MAX_CALL_MILLIS = 60_000;

    public static final List<String> CLICKS = List.of("left", "right", "shift_left",
            "shift_right", "drop", "drop_all", "swap_offhand", "number_1", "number_2", "number_3",
            "number_4", "number_5", "number_6", "number_7", "number_8", "number_9");
    public static final List<String> BUTTONS = List.of("left", "right", "middle");

    private static final Map<String, List<String>> FIELDS = fields();
    private static final Map<String, List<String>> WAITS = waits();

    private static final Set<String> NOT_FOR_BOTS = Set.of(
            "press_key", "type_text", "click_widget", "click_at", "scroll", WAIT);
    private static final Set<String> WITHOUT_A_WORLD = Set.of(
            "press_key", "type_text", "click_widget", "click_at", "scroll", WAIT);

    private static final Map<String, String> INSTEAD = Map.of(
            "move_to", "A real client has no pathfinding. Teleport its player with a console "
                    + "command, or hold a movement key with press_key, such as key.forward with "
                    + "ticks 20.",
            "sneak", "No key stays held after its step. Give 'sneak': true to use_block, "
                    + "place_block, use_entity or attack_entity, or hold key.sneak with press_key.",
            "sprint", "No key stays held after its step. If only the place matters, teleport the "
                    + "player with a console command.",
            "spawn", "The person at the game joins the server; leave this step out.",
            "despawn", "The person at the game leaves the server; leave this step out.",
            "assert_reachable", "It asks a bot's pathfinding, which a real client does not have. "
                    + "Leave 'client' out.");

    private static final int HOTBAR = 9;
    private static final int LARGEST_STACK = 99;
    private static final int BREAK_TICKS = 600;
    private static final int CLOSE_TICKS = 5;
    private static final int SNEAK_TICKS = 2;
    private static final int MILLIS_PER_TICK = 50;
    private static final String ESCAPE = "key.keyboard.escape";
    private static final String SNEAK = "key.sneak";
    private static final String NAMESPACE = "minecraft:";

    private ClientActions() {
    }

    private static Map<String, List<String>> fields() {
        Map<String, List<String>> fields = new LinkedHashMap<>();
        fields.put(COMMAND, List.of("command"));
        fields.put("chat", List.of("message"));
        fields.put("click_slot", List.of("slot", "click?"));
        fields.put("close_menu", List.of());
        fields.put("use_block", List.of("x", "y", "z", "face?", "sneak?"));
        fields.put("place_block", List.of("x", "y", "z", "face?", "sneak?"));
        fields.put("break_block", List.of("x", "y", "z", "ticks?"));
        fields.put("use_entity", List.of("x", "y", "z", "radius?", "entityType?", "sneak?"));
        fields.put("attack_entity", List.of("x", "y", "z", "radius?", "entityType?", "sneak?"));
        fields.put("look_at", List.of("x", "y", "z"));
        fields.put("hold_item", List.of("slot"));
        fields.put("drop_item", List.of("count?"));
        fields.put("jump", List.of());
        fields.put("press_key", List.of("key", "ticks?", "modifiers?"));
        fields.put("type_text", List.of("text"));
        fields.put("click_widget", List.of("label", "index?"));
        fields.put("click_at", List.of("x", "y", "picture", "button?", "modifiers?"));
        fields.put("scroll", List.of("amount", "x?", "y?", "picture?"));
        fields.put(WAIT, List.of("ticks"));
        return fields;
    }

    private static Map<String, List<String>> waits() {
        Map<String, List<String>> waits = new LinkedHashMap<>();
        waits.put("client_settled", List.of("timeoutMillis?"));
        waits.put("client_pack_loaded", List.of("timeoutMillis?"));
        waits.put("client_screen_open", List.of("title?", "timeoutMillis?"));
        return waits;
    }

    public static List<String> names() {
        return Stream.of(FIELDS.keySet(), WAITS.keySet(), List.of(REJOIN))
                .flatMap(Collection::stream).toList();
    }

    public static String usage() {
        return Stream.of(FIELDS, WAITS, Map.of(REJOIN, List.<String>of()))
                .flatMap(actions -> actions.entrySet().stream())
                .map(action -> action.getKey() + "(" + String.join(", ", action.getValue()) + ")")
                .collect(Collectors.joining(", "));
    }

    @FunctionalInterface
    public interface Pictures {
        Pixel original(String picture, double x, double y);
    }

    public record Pixel(double x, double y, int width, int height) {
    }

    public record Plan(List<ActStep> inputs, Integer width, Integer height,
            List<String> actions, List<Integer> ends, Map<Integer, WaitRequest> waits) {

        public Plan {
            inputs = List.copyOf(inputs);
            actions = List.copyOf(actions);
            ends = List.copyOf(ends);
            waits = Map.copyOf(waits);
        }

        public boolean isOnly(String action) {
            return actions.equals(List.of(action));
        }

        public List<String> pressing() {
            return actions.stream().filter(action -> !WAITS.containsKey(action)).toList();
        }

        public WaitRequest waitAtTheEnd() {
            return waits.get(actions.size() - 1);
        }

        public List<Plan> parts() {
            if (waits.isEmpty()) {
                return List.of(this);
            }
            List<Plan> parts = new ArrayList<>();
            int from = 0;
            for (int action = 0; action < actions.size(); action++) {
                if (waits.containsKey(action) || action == actions.size() - 1) {
                    parts.add(part(from, action));
                    from = action + 1;
                }
            }
            return parts;
        }

        private Plan part(int from, int last) {
            int start = startOf(from);
            List<ActStep> own = inputs.subList(start, ends.get(last));
            boolean moves = own.stream().anyMatch(ActStep.Move.class::isInstance);
            return new Plan(own, moves ? width : null, moves ? height : null,
                    actions.subList(from, last + 1),
                    ends.subList(from, last + 1).stream().map(end -> end - start).toList(),
                    waits.containsKey(last) ? Map.of(last - from, waits.get(last)) : Map.of());
        }

        public int actionAt(int input) {
            int action = 0;
            while (action < ends.size() - 1 && ends.get(action) <= input) {
                action++;
            }
            return action;
        }

        public List<ActStepResult> of(int action, List<ActStepResult> results) {
            int from = Math.min(results.size(), startOf(action));
            return results.subList(from, Math.min(results.size(), ends.get(action)));
        }

        private int startOf(int action) {
            return action == 0 ? 0 : ends.get(action - 1);
        }
    }

    public static boolean knows(String action) {
        return FIELDS.containsKey(action) || INSTEAD.containsKey(action);
    }

    public static boolean needsClient(String action) {
        return NOT_FOR_BOTS.contains(action);
    }

    public static List<String> onAScreen() {
        return FIELDS.keySet().stream().filter(WITHOUT_A_WORLD::contains).toList();
    }

    public static boolean controls(JsonNode scenario) {
        for (JsonNode step : scenario) {
            if (step.hasNonNull("client") && knows(step.path("action").asText(""))) {
                return true;
            }
        }
        return false;
    }

    public static Plan all(JsonNode steps, Pictures pictures) {
        if (steps == null || !steps.isArray() || steps.isEmpty()) {
            throw new IllegalArgumentException("'steps' must be an array of steps, such as "
                    + "[{\"action\":\"click_slot\",\"slot\":13}].");
        }
        Drawing drawing = new Drawing(pictures);
        int number = 0;
        for (JsonNode step : steps) {
            number++;
            String action = step.path("action").asText("");
            try {
                if (WAITS.containsKey(action)) {
                    drawing.waitFor(action, step);
                } else if (REJOIN.equals(action)) {
                    drawing.rejoin(step, steps.size());
                } else {
                    drawing.add(action, step);
                }
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException(
                        "step " + number + " ('" + action + "'): " + e.getMessage(), e);
            }
        }
        return drawing.plan();
    }

    public static Plan one(JsonNode scenarioStep, Pictures pictures) {
        String action = scenarioStep.path("action").asText("");
        if (WAIT.equals(action)) {
            throw new IllegalArgumentException("a scenario has no " + WAIT + " step. Use "
                    + "wait_for, client_settled or client_screen_open and name what you are "
                    + "waiting for.");
        }
        ObjectNode step = scenarioStep.deepCopy();
        step.remove("client");
        if ("chat".equals(action)) {
            step.remove("timeoutMillis");
        }
        Drawing drawing = new Drawing(pictures);
        drawing.add(action, step);
        return drawing.plan();
    }

    private static final class Drawing {

        private final Pictures pictures;
        private final List<ActStep> inputs = new ArrayList<>();
        private final List<String> actions = new ArrayList<>();
        private final List<Integer> ends = new ArrayList<>();
        private final Map<Integer, WaitRequest> waits = new LinkedHashMap<>();
        private final List<Integer> untimed = new ArrayList<>();
        private int waitedAt;
        private int holding;
        private Integer width;
        private Integer height;

        private Drawing(Pictures pictures) {
            this.pictures = pictures;
        }

        private Plan plan() {
            shareTime();
            return new Plan(inputs, width, height, actions, ends, waits);
        }

        private void shareTime() {
            if (waits.isEmpty()) {
                return;
            }
            long waiting = waits.entrySet().stream()
                    .filter(wait -> !untimed.contains(wait.getKey()))
                    .mapToLong(wait -> wait.getValue().timeoutMillis()).sum();
            long others = (ticks() - holding) * MILLIS_PER_TICK;
            long left = Math.min(MAX_WAITING_MILLIS, MAX_CALL_MILLIS - others) - waiting;
            long share = untimed.isEmpty() ? 0 : left / untimed.size();
            if (left < 0 || !untimed.isEmpty() && share < 1) {
                throw new IllegalArgumentException("the waits may take " + waiting + " ms and the "
                        + "other steps " + others + " ms, " + (waiting + others) + " ms in all"
                        + (untimed.isEmpty() ? "" : ", which leaves nothing for a wait without "
                                + "'timeoutMillis'")
                        + ". The most is " + MAX_WAITING_MILLIS + " ms of waiting and "
                        + MAX_CALL_MILLIS + " ms in all, and break_block counts as "
                        + BREAK_TICKS * MILLIS_PER_TICK + " ms unless 'ticks' says less. Give "
                        + "less time, or split the steps over several calls.");
            }
            untimed.forEach(action -> waits.computeIfPresent(action, (at, wait) ->
                    new WaitRequest(wait.condition(), wait.title(), (int) share)));
        }

        private long ticks() {
            return inputs.stream().mapToLong(ActStep::ticks).sum();
        }

        private void waitFor(String action, JsonNode step) {
            requireOnly(WAITS.get(action), action, step);
            if (waits.size() == MAX_WAITS) {
                throw new IllegalArgumentException("a call waits " + MAX_WAITS + " times at most. "
                        + "Split the steps over several calls.");
            }
            boolean timed = step.hasNonNull("timeoutMillis");
            if (!timed) {
                untimed.add(actions.size());
            }
            waits.put(actions.size(), new WaitRequest(action.substring("client_".length()),
                    step.hasNonNull("title") ? text(step, "title") : null,
                    timed ? whole(step, "timeoutMillis") : 1));
            boolean holds = inputs.size() == waitedAt;
            holding += holds ? 1 : 0;
            add(action, holds ? List.of(new ActStep.Wait(1)) : List.of());
            waitedAt = inputs.size();
        }

        private void rejoin(JsonNode step, int all) {
            requireOnly(List.of(), REJOIN, step);
            if (all > 1) {
                throw new IllegalArgumentException("it has to be the only step of its call.");
            }
            add(REJOIN, List.of());
        }

        private static void requireOnly(List<String> fields, String action, JsonNode step) {
            step.fieldNames().forEachRemaining(field -> {
                if (!field.equals("action") && !fields.contains(field)
                        && !fields.contains(field + "?")) {
                    throw new IllegalArgumentException("'" + action + "' takes " + fields
                            + " for a real client, not '" + field + "'.");
                }
            });
        }

        private void add(String action, JsonNode step) {
            if (INSTEAD.containsKey(action)) {
                throw new IllegalArgumentException("a real client cannot do '" + action + "'. "
                        + INSTEAD.get(action));
            }
            List<String> fields = FIELDS.get(action);
            if (fields == null) {
                throw new IllegalArgumentException("a real client can do " + names() + ", not '"
                        + action + "'.");
            }
            requireOnly(fields, action, step);
            add(action, inputsOf(action, step));
        }

        private void add(String action, List<ActStep> own) {
            inputs.addAll(own);
            actions.add(action);
            ends.add(inputs.size());
            if (inputs.size() > ActRequest.MAX_STEPS) {
                throw new IllegalArgumentException("with this step the call needs more than "
                        + ActRequest.MAX_STEPS + " inputs, and some steps need several. Split the "
                        + "steps over several calls.");
            }
            long ticks = ticks();
            if (ticks > ActRequest.MAX_TICKS) {
                throw new IllegalArgumentException("with this step the call may take " + ticks
                        + " ticks, and the most is " + ActRequest.MAX_TICKS + ". break_block "
                        + "counts as " + BREAK_TICKS + " unless 'ticks' says less. Give fewer "
                        + "ticks, or split the steps over several calls.");
            }
        }

        private List<ActStep> inputsOf(String action, JsonNode step) {
            return switch (action) {
                case COMMAND -> {
                    String command = text(step, "command");
                    yield said(command.startsWith("/") ? command : "/" + command);
                }
                case "chat" -> {
                    String message = text(step, "message");
                    if (message.strip().startsWith("/")) {
                        throw new IllegalArgumentException("Use the command action for slash "
                                + "commands; chat sends player chat.");
                    }
                    yield said(message);
                }
                case "click_slot" -> List.of(clicked(
                        whole(step, "slot"), choice(step, "click", CLICKS)));
                case "close_menu" -> List.of(closing(ESCAPE));
                case "use_block" -> sneaking(step, usedOn(step, face(step, null)));
                case "place_block" -> sneaking(step, usedOn(step, face(step, "up")));
                case "break_block" -> List.of(new ActStep.LookBlock(block(step), null),
                        new ActStep.Press("key.attack", whole(step, "ticks", BREAK_TICKS),
                                List.of(), ActStep.BROKEN,
                                ActExpect.ofBlock(block(step), null)));
                case "use_entity" -> sneaking(step, onEntity(step, "key.use"));
                case "attack_entity" -> sneaking(step, onEntity(step, "key.attack"));
                case "look_at" -> List.of(new ActStep.Look(
                        number(step, "x"), number(step, "y"), number(step, "z")));
                case "hold_item" -> List.of(inGame(
                        "key.hotbar." + (between(step, "slot", 0, HOTBAR - 1) + 1), List.of()));
                case "drop_item" -> dropped(step);
                case "jump" -> List.of(inGame("key.jump", List.of()));
                case "press_key" -> List.of(new ActStep.Press(text(step, "key"),
                        whole(step, "ticks", 1), modifiers(step), null, null));
                case "type_text" -> List.of(new ActStep.Text(text(step, "text")));
                case "click_widget" -> List.of(new ActStep.Widget(text(step, "label"),
                        step.hasNonNull("index") ? whole(step, "index") : null));
                case "click_at" -> List.of(moved(step), new ActStep.Press(
                        "key.mouse." + choice(step, "button", BUTTONS), 1, modifiers(step), null,
                        ActExpect.ofScreenOpen(true)));
                case "scroll" -> scrolled(step);
                case WAIT -> List.of(new ActStep.Wait(whole(step, "ticks")));
                default -> throw new IllegalStateException(action);
            };
        }

        private List<ActStep> scrolled(JsonNode step) {
            ActStep scroll = new ActStep.Scroll(number(step, "amount"));
            boolean placed = step.hasNonNull("x") || step.hasNonNull("y")
                    || step.hasNonNull("picture");
            return placed ? List.of(moved(step), scroll) : List.of(scroll);
        }

        private ActStep moved(JsonNode step) {
            if (!step.hasNonNull("picture")) {
                throw new IllegalArgumentException("'picture' is missing: the 'file' that "
                        + "client_inspect gave for the image x and y were read from.");
            }
            Pixel pixel = pictures.original(
                    text(step, "picture"), number(step, "x"), number(step, "y"));
            if (width != null && (width != pixel.width() || height != pixel.height())) {
                throw new IllegalArgumentException("its picture is " + pixel.width() + "x"
                        + pixel.height() + " and an earlier step's is " + width + "x" + height
                        + ". The game window has one size at a time: take one new picture and "
                        + "read every x and y from it.");
            }
            width = pixel.width();
            height = pixel.height();
            return new ActStep.Move(pixel.x(), pixel.y());
        }
    }

    private static List<ActStep> said(String line) {
        return List.of(
                inGame("key.chat", List.of()),
                new ActStep.Press("key.keyboard.end", 1, List.of(), null, null),
                new ActStep.Press("key.keyboard.home", 1, List.of("shift"), null, null),
                new ActStep.Text(line),
                closing("key.keyboard.enter"));
    }

    private static ActStep inGame(String key, List<String> modifiers) {
        return new ActStep.Press(key, 1, modifiers, null, ActExpect.ofScreenOpen(false));
    }

    private static ActStep closing(String key) {
        return new ActStep.Press(key, CLOSE_TICKS, List.of(), ActStep.CLOSED,
                ActExpect.ofScreenOpen(true));
    }

    private static ActStep clicked(int slot, String click) {
        String key = switch (click) {
            case "left", "shift_left" -> ActStep.LEFT_CLICK;
            case "right", "shift_right" -> "key.mouse.right";
            case "drop", "drop_all" -> "key.drop";
            case "swap_offhand" -> "key.swapOffhand";
            default -> "key.hotbar." + click.substring("number_".length());
        };
        List<String> modifiers = switch (click) {
            case "shift_left", "shift_right" -> List.of("shift");
            case "drop_all" -> List.of("control");
            default -> List.of();
        };
        return new ActStep.Slot(slot, key, modifiers);
    }

    private static List<ActStep> usedOn(JsonNode step, String face) {
        String block = block(step);
        return List.of(new ActStep.LookBlock(block, face), new ActStep.Press(
                "key.use", 1, List.of(), null, ActExpect.ofBlock(block, face)));
    }

    private static List<ActStep> onEntity(JsonNode step, String key) {
        return List.of(new ActStep.LookEntity(number(step, "x"), number(step, "y"),
                        number(step, "z"), step.hasNonNull("radius")
                                ? number(step, "radius") : ActStep.DEFAULT_RADIUS,
                        entityType(step)),
                new ActStep.Press(key, 1, List.of(), null, ActExpect.lookedEntity()));
    }

    private static List<ActStep> sneaking(JsonNode step, List<ActStep> inputs) {
        JsonNode sneak = step.path("sneak");
        if (step.hasNonNull("sneak") && !sneak.isBoolean()) {
            throw new IllegalArgumentException("'sneak' must be true or false but was " + sneak);
        }
        if (!sneak.asBoolean(false)) {
            return inputs;
        }
        List<ActStep> held = new ArrayList<>();
        held.add(new ActStep.Down(SNEAK));
        held.add(new ActStep.Wait(SNEAK_TICKS));
        held.addAll(inputs);
        held.add(new ActStep.Up(SNEAK));
        return held;
    }

    private static List<ActStep> dropped(JsonNode step) {
        if (!step.hasNonNull("count")) {
            return List.of(inGame("key.drop", List.of("control")));
        }
        List<ActStep> presses = new ArrayList<>();
        for (int i = between(step, "count", 1, LARGEST_STACK); i > 0; i--) {
            presses.add(inGame("key.drop", List.of()));
        }
        return presses;
    }

    private static String block(JsonNode step) {
        return whole(step, "x") + " " + whole(step, "y") + " " + whole(step, "z");
    }

    private static String face(JsonNode step, String otherwise) {
        return step.hasNonNull("face")
                ? text(step, "face").strip().toLowerCase(Locale.ROOT) : otherwise;
    }

    private static String entityType(JsonNode step) {
        if (!step.hasNonNull("entityType")) {
            return null;
        }
        String type = text(step, "entityType").strip().toLowerCase(Locale.ROOT);
        return type.indexOf(':') >= 0 ? type : NAMESPACE + type;
    }

    private static String choice(JsonNode step, String field, List<String> choices) {
        if (!step.hasNonNull(field)) {
            return choices.get(0);
        }
        String chosen = text(step, field).toLowerCase(Locale.ROOT);
        if (!choices.contains(chosen)) {
            throw new IllegalArgumentException(
                    "'" + field + "' must be one of " + choices + " but was '" + chosen + "'");
        }
        return chosen;
    }

    private static List<String> modifiers(JsonNode step) {
        if (!step.hasNonNull("modifiers")) {
            return List.of();
        }
        List<String> held = new ArrayList<>();
        JsonNode given = step.get("modifiers");
        given.forEach(modifier -> held.add(modifier.asText("").toLowerCase(Locale.ROOT)));
        if (!given.isArray()) {
            throw new IllegalArgumentException("'modifiers' must be an array of "
                    + ActStep.MODIFIERS + " but was " + given);
        }
        return held;
    }

    private static String text(JsonNode step, String field) {
        JsonNode given = needed(step, field);
        if (!given.isTextual() || given.asText().isEmpty()) {
            throw new IllegalArgumentException("'" + field + "' must be text but was " + given);
        }
        return given.asText();
    }

    private static double number(JsonNode step, String field) {
        JsonNode given = needed(step, field);
        if (!given.isNumber()) {
            throw new IllegalArgumentException("'" + field + "' must be a number but was " + given);
        }
        return given.asDouble();
    }

    private static int whole(JsonNode step, String field, int otherwise) {
        return step.hasNonNull(field) ? whole(step, field) : otherwise;
    }

    private static int whole(JsonNode step, String field) {
        JsonNode given = needed(step, field);
        if (!given.isNumber() || !given.canConvertToExactIntegral() || !given.canConvertToInt()) {
            throw new IllegalArgumentException(
                    "'" + field + "' must be a whole number but was " + given);
        }
        return given.asInt();
    }

    private static int between(JsonNode step, String field, int least, int most) {
        int given = whole(step, field);
        if (given < least || given > most) {
            throw new IllegalArgumentException("'" + field + "' must be from " + least + " to "
                    + most + " but was " + given);
        }
        return given;
    }

    private static JsonNode needed(JsonNode step, String field) {
        if (!step.hasNonNull(field)) {
            throw new IllegalArgumentException("step needs '" + field + "'");
        }
        return step.get(field);
    }
}
