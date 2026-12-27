package moe.vitamin.minecraft.mcp.smoke;

import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

final class FakeWorld implements Mcp, Launcher {

    enum Fault {
        BOTS_ARE_AVAILABLE,
        AGENT_IS_NOT_READ_ONLY,
        STATE_IS_NEVER_IN_STEP,
        BOSS_BAR_KEEPS_ITS_OLD_PROGRESS,
        ACTION_BAR_IS_NEVER_READ,
        SIDEBAR_IS_UPSIDE_DOWN,
        TITLE_OUTLIVES_THE_CLEAR,
        POSITION_IS_OF_THE_BLOCK,
        CONSOLE_STEP_IS_NOT_DISPATCHED,
        PICTURE_STEP_NAMES_NO_FILE,
        PICTURE_WITHOUT_THE_MENU,
        MENU_HAS_ANOTHER_ITEM,
        COUNT_IS_ALWAYS_ONE,
        LORE_IS_MISSING,
        PLAIN_ITEMS_ARE_NAMED_BY_THEIR_ID,
        HOTBAR_COMES_LAST,
        PLAYER_SLOTS_ARE_MISSING,
        SLOTS_ARE_A_ROW_TOO_LOW,
        SLOTS_ARE_A_PIXEL_OFF,
        TWO_NUMBERS_ARE_SWAPPED,
        HOVERED_SLOT_IS_STUCK,
        ANNOTATED_SLOTS_DIFFER,
        ONE_SLOT_IS_NOT_NUMBERED,
        TWO_DRAWN_NUMBERS_ARE_SWAPPED,
        DRAWN_NUMBERS_START_AT_ONE,
        SOMETHING_ELSE_IS_DRAWN,
        ORIGINAL_IS_DRAWN_ON,
        WORKING_PACK_HAS_A_PROBLEM,
        BROKEN_JSON_IS_A_MISSING_TEXTURE,
        BROKEN_JSON_IS_NOT_REPORTED,
        WAIT_ANSWERS_FOR_THE_PACK_BEFORE,
        FAILED_PACK_IS_WAITED_FOR,
        FAILED_PACK_KEEPS_OLD_PROBLEMS,
        TAKEN_BACK_PACK_STAYS_LISTED,
        PACK_ADDRESS_KEEPS_ITS_QUERY,
        LOG_KEEPS_THE_QUERY,
        DRAWN_PROBLEMS_OUTLIVE_THE_RELOAD,
        MISSING_ITEM_MODEL_IS_NOT_REPORTED,
        MISSING_FONT_IS_A_MISSING_GLYPH,
        MISSING_GLYPH_IS_REPORTED_ONLY_ONCE,
        MISSING_GLYPH_OUTLIVES_THE_PACK,
        FILTERED_PACK_IS_APPLIED,
        FAILED_RELOAD_LEAVES_NO_LOG,
        FAILED_RELOAD_HAS_NO_REASON,
        FAILED_RELOAD_IS_NO_PROBLEM,
        FAILED_RELOAD_OUTLIVES_THE_NEXT,
        GAME_MODE_DOES_NOT_CHANGE,
        LOG_DOES_NOT_NAME_THE_ADDRESS,
        EVIDENCE_HAS_NO_PICTURE,
        EVIDENCE_SHOWS_ANOTHER_MOMENT,
        EVIDENCE_HAS_NO_LOG,
        EVIDENCE_HAS_OLDER_LOG,
        LOG_SKIPS_A_LINE_AT_A_PAGE,
        LOG_REPEATS_A_LINE_AT_A_PAGE,
        LOG_IGNORES_THE_LIMIT,
        READ_ONLY_REFUSES_EVERYTHING,
        READ_ONLY_RUNS_UP_TO_THE_CONSOLE_STEP,
        READ_ONLY_RUNS_THE_CONSOLE_STEP,
        REFUSAL_NAMES_NO_STEP,
        KICK_HAS_NO_REASON,
        ANSWERS_ARE_HUGE,
        LONG_LORE_NEVER_ARRIVES,
        SHORTENED_STATE_SAYS_IT_IS_WHOLE,
        SHORTENED_STATE_DOES_NOT_SAY_HOW,
        SHORTENED_TOOLTIPS_KEEP_THE_END,
        SLOTS_ARE_LEFT_OUT_INSTEAD
    }

    static final int READ_ONLY_PORT = 25566;
    static final String PLAYER = "MarkerClient";
    static final Scene.Patience PATIENCE =
            new Scene.Patience(Duration.ofSeconds(2), Duration.ofSeconds(1), Duration.ofSeconds(1));

    private static final String PROMPT =
            "This server requires the use of a custom resource pack. Rejecting it will disconnect you.";
    private static final String[] DIGITS = {
        "### #.# #.# #.# ###", ".#. ##. .#. .#. ###", "### ..# ### #.. ###", "### ..# ### ..# ###",
        "#.# #.# ### ..# ..#", "### #.. ### ..# ###", "### #.. ### #.# ###", "### ..# ..# ..# ..#",
        "### #.# ### #.# ###", "### #.# ### ..# ###"};
    private static final int DOT = 2;
    private static final BufferedImage WITHOUT_THE_MARKER = Screens.solid(new Color(0x7F7F7F), 1280, 720);
    private static final Pattern QUOTED = Pattern.compile("\"([^\"]*)\"$");
    private static final Pattern COMPONENT = Pattern.compile("\\[minecraft:(\\w+)=(.*)]$");
    private static final Set<String> READING = Set.of("wait_for", "assert_block", "assert_player",
            "assert_inventory", "assert_event", "screenshot", "client_settled", "client_pack_loaded",
            "client_screen_open");

    final Set<Fault> faults = EnumSet.noneOf(Fault.class);
    final FakeTransport first = new FakeTransport();
    final FakeTransport readOnly = new FakeTransport();
    final FakeClient client;
    final Path out;
    final MenuPlan plan;
    volatile boolean arrives = true;
    boolean acceptsPacks;
    String mc = "1.21.8";

    private final Shots shots;
    private final Map<BufferedImage, BufferedImage> pictures = new HashMap<>();
    private final List<String> lines = new ArrayList<>();
    private final Map<String, Object> hud = new LinkedHashMap<>();
    private final Map<Integer, Map<String, Object>> carried = new TreeMap<>();
    private final List<Map<String, Object>> packs = new ArrayList<>();
    private final List<Map<String, Object>> problems = new ArrayList<>();
    private final Map<String, Map<String, Object>> drawn = new TreeMap<>();
    private Map<String, byte[]> resources = Map.of();
    private final Set<String> glyphs = new TreeSet<>();
    private String font;
    private String failure;
    private boolean markerIsOff;
    private boolean creative;
    private Runnable arriving = () -> {
    };
    private String asked;
    private FakeTransport where = first;
    boolean stallsNextStart;
    private String disconnect;
    private int files;

    FakeWorld(Path out) throws IOException {
        this.out = out;
        plan = MenuPlan.read(Path.of(System.getProperty("smoke.menu")));
        shots = new Shots(out.resolve("home").resolve("shots"));
        client = new FakeClient(number -> picture());
        client.features = List.of("screenshot", "annotate", "state", "diagnostics", "wait", "act");
        client.onInput = this::input;
        first.shown = "b";
        first.onCommand = command -> command(first, command);
        first.reaches = condition -> !has(Fault.GAME_MODE_DOES_NOT_CHANGE) || !condition.contains("creative");
        readOnly.onCommand = command -> command(readOnly, command);
        readOnly.reaches = condition -> !readOnly.log.contains("setblock 0 100 0 minecraft:gold_block");
        clearHud();
    }

    FakeWorld with(Fault... broken) {
        faults.addAll(List.of(broken));
        return this;
    }

    Scene scene() {
        return scene(first);
    }

    Scene readOnlyScene() {
        where = readOnly;
        readOnly.shown = "b";
        return scene(readOnly);
    }

    private Scene scene(FakeTransport server) {
        return new Scene(Screens.spec(), server, client.running(),
                new Inspector(this, server == first ? "diagnose" : "read-only"), shots, PATIENCE, mc);
    }

    @Override
    public RunningClient start(Launch launch) {
        if (stallsNextStart) {
            stallsNextStart = false;
            first.joins.read(ServerLines.stalls(launch.username()));
        }
        return client.running();
    }

    @Override
    public List<String> tools() {
        return List.of("session_start", "client_inspect", "bot_run_scenario", "state_query");
    }

    @Override
    public synchronized Reply call(String tool, Map<String, Object> arguments) {
        try {
            return switch (tool) {
                case "session_start" -> text(Map.of(
                        "bots", Map.of("available", has(Fault.BOTS_ARE_AVAILABLE)),
                        "server", Map.of("readOnly", arguments.get("session").equals("read-only")
                                && !has(Fault.AGENT_IS_NOT_READ_ONLY))));
                case "client_inspect" -> switch ((String) arguments.get("what")) {
                    case "state" -> text(state());
                    case "diagnostics" -> text(diagnostics(
                            (String) arguments.get("cursor"), (Integer) arguments.get("limit")));
                    default -> annotated();
                };
                case "state_query" -> text(arguments.get("kind").equals("player")
                        ? Map.of("x", 0.0, "y", 198.38, "z", 0.0, "world", "world")
                        : inventory((String) arguments.get("which")));
                case "bot_run_scenario" -> scenario(
                        arguments.get("session").equals("read-only"), Json.array(
                                Json.parse((String) arguments.get("scenario"))).stream().map(Json::object).toList());
                default -> throw new AssertionError(tool);
            };
        } catch (IOException e) {
            throw new AssertionError(e);
        }
    }

    @Override
    public void close() {
    }

    void stop() {
        client.close();
    }

    private boolean has(Fault fault) {
        return faults.contains(fault);
    }

    private static Reply text(Object payload) {
        return new Reply(false, Json.write(payload), List.of());
    }

    private Map<String, Object> facts(String fixture) {
        Map<String, Object> facts = new LinkedHashMap<>(Map.of("client", client.instanceId, "pairedBy", "uuid"));
        facts.putAll(Fixtures.read(fixture));
        return facts;
    }

    private static Map<String, Object> like(Object example, Object... changes) {
        Map<String, Object> changed = new LinkedHashMap<>(Json.object(example));
        for (int i = 0; i < changes.length; i += 2) {
            if (!changed.containsKey(changes[i])) {
                throw new AssertionError("the wire has no " + changes[i] + ": " + changed.keySet());
            }
            changed.put((String) changes[i], changes[i + 1]);
        }
        return changed;
    }

    private synchronized void command(FakeTransport server, String command) {
        if (server != where) {
            return;
        }
        String[] words = command.split(" ");
        Matcher quoted = QUOTED.matcher(command);
        String said = quoted.find() ? quoted.group(1) : null;
        switch (words[0]) {
            case "tellraw" -> log("[CHAT] " + said);
            case "vmcpgui" -> open(command.substring(("vmcpgui " + PLAYER + " ").length()));
            case "vmcppack" -> pushed(words[3], words[2].equals("true"));
            case "bossbar" -> bossBar(words, said);
            case "scoreboard" -> scoreboard(words, said);
            case "title" -> title(words, said);
            case "clear" -> carried.clear();
            case "item" -> carry(words);
            case "gamemode" -> creative = words[1].equals("creative") && !has(Fault.GAME_MODE_DOES_NOT_CHANGE);
            case "transfer" -> transfer(Integer.parseInt(words[2]));
            case "kick" -> {
                client.phase = "disconnected";
                client.screenTitle = "Connection Lost";
                disconnect = has(Fault.KICK_HAS_NO_REASON) ? null : words[2];
            }
            default -> {
            }
        }
    }

    private void log(String line) {
        lines.add(line);
        notifyAll();
    }

    private void open(String title) {
        client.screenTitle = title;
        client.hoveredSlot = null;
    }

    private void transfer(int port) {
        if (port == READ_ONLY_PORT && arrives) {
            where = readOnly;
            client.screenTitle = null;
            clearHud();
        }
    }

    private void clearHud() {
        hud.put("bossBars", new ArrayList<>());
        for (String gone : List.of("actionBar", "title", "subtitle", "sidebar")) {
            hud.put(gone, null);
        }
    }

    private void bossBar(String[] words, String said) {
        List<Object> bars = Json.array(hud.get("bossBars"));
        switch (words[1]) {
            case "add" -> bars.add(new LinkedHashMap<>(Map.of("title", said, "progress", 0.0)));
            case "remove" -> bars.clear();
            default -> {
                if (words[3].equals("value") && !has(Fault.BOSS_BAR_KEEPS_ITS_OLD_PROGRESS)) {
                    Json.object(bars.getFirst()).put("progress", Integer.parseInt(words[4]) / 4.0);
                }
            }
        }
    }

    private void scoreboard(String[] words, String said) {
        if (words[1].equals("players")) {
            List<Object> scores = Json.array(Json.object(hud.get("sidebar")).get("lines"));
            Map<String, Object> line = Map.of("text", words[3], "score", words[5]);
            scores.add(has(Fault.SIDEBAR_IS_UPSIDE_DOWN) ? 0 : scores.size(), line);
        } else if (words[2].equals("add")) {
            Object title = Json.parse(words[5]);
            font = title instanceof Map<?, ?> styled ? (String) styled.get("font") : null;
            hud.put("sidebar", new LinkedHashMap<>(Map.of(
                    "title", font == null ? said : Json.at(title, "text"), "lines", new ArrayList<>())));
        } else if (words[2].equals("remove")) {
            font = null;
            hud.put("sidebar", null);
        }
    }

    private void title(String[] words, String said) {
        switch (words[2]) {
            case "actionbar" -> hud.put("actionBar", has(Fault.ACTION_BAR_IS_NEVER_READ) ? null : said);
            case "title" -> hud.put("title", said);
            case "subtitle" -> hud.put("subtitle", said);
            case "clear" -> {
                if (!has(Fault.TITLE_OUTLIVES_THE_CLEAR)) {
                    hud.put("title", null);
                    hud.put("subtitle", null);
                }
            }
            default -> {
            }
        }
    }

    private void carry(String[] words) {
        String[] place = words[4].split("\\.");
        int slot = Integer.parseInt(place[1]) + (place[0].equals("hotbar") ? 0 : 9);
        Matcher component = COMPONENT.matcher(words[6]);
        Map<String, Object> item = new HashMap<>(Map.of("id", component.replaceFirst(""),
                "count", words.length > 7 ? Integer.parseInt(words[7]) : 1, "lore", List.of()));
        if (component.reset().find()) {
            Object value = component(component.group(1), Json.parse(component.group(2)));
            if (!component.group(1).equals("lore") || !has(Fault.LONG_LORE_NEVER_ARRIVES)) {
                item.put(component.group(1), value);
            }
        }
        carried.put(slot, item);
    }

    private Object component(String name, Object value) {
        if (name.equals("item_model") && !McVersion.atLeast(mc, "1.21.2")) {
            throw new AssertionError(mc + " knows no component item_model");
        }
        return name.equals("lore") && !McVersion.atLeast(mc, "1.21.5")
                ? Json.array(value).stream().map(line -> Json.parse(line.toString())).toList()
                : value;
    }

    private void draw() {
        Map<String, Object> held = creative ? carried.get(0) : null;
        if (held != null && held.get("item_model") instanceof String model
                && !resources.containsKey("assets/" + model.replace(":",
                        McVersion.atLeast(mc, "1.21.4") ? "/items/" : "/models/item/") + ".json")
                && !has(Fault.MISSING_ITEM_MODEL_IS_NOT_REPORTED)) {
            drawn("missing_model", model);
        }
        if (font != null && !resources.containsKey("assets/" + font.replace(":", "/font/") + ".json")) {
            drawn(has(Fault.MISSING_FONT_IS_A_MISSING_GLYPH) ? "missing_glyph" : "missing_font", font);
        }
        if (hud.get("sidebar") != null) {
            String vanilla = new String(resources.getOrDefault("assets/minecraft/font/default.json", new byte[0]),
                    StandardCharsets.UTF_8);
            Json.array(Json.at(hud, "sidebar", "lines")).stream()
                    .flatMapToInt(line -> Json.at(line, "text").toString().codePoints())
                    .filter(point -> Character.getType(point) == Character.PRIVATE_USE)
                    .filter(point -> vanilla.indexOf(point) < 0)
                    .mapToObj(point -> String.format("minecraft:default U+%04X", point))
                    .filter(glyphs::add)
                    .forEach(glyph -> drawn("missing_glyph", glyph));
        }
    }

    private void drawn(String kind, String subject) {
        drawn.put(kind + subject, problemOf(kind, subject));
    }

    private synchronized void input() {
        String posted = client.inputs.getLast();
        for (Object element : Json.array(Json.at(Json.parse(posted), "steps"))) {
            Map<String, Object> step = Json.object(element);
            if (step.get("type").equals("move") && !has(Fault.HOVERED_SLOT_IS_STUCK)) {
                client.hoveredSlot = menuIsOpen()
                        ? at(((Long) step.get("x")).intValue(), ((Long) step.get("y")).intValue())
                        : null;
            }
        }
        if (posted.contains("key.keyboard.escape")) {
            client.screenTitle = null;
        }
        if (posted.contains("key.keyboard.enter") && PROMPT.equals(client.screenTitle)) {
            client.screenTitle = null;
            acceptsPacks = true;
            arrived(asked);
        }
    }

    private boolean menuIsOpen() {
        return client.screenTitle != null && !client.screenTitle.equals(PROMPT) && client.phase.equals("play");
    }

    private static int[] corner(int slot) {
        int row = slot / 9;
        int below = row < 6 ? 18 + 18 * row : row < 9 ? 139 + 18 * (row - 6) : 197;
        return new int[] {2 * (232 + 8 + 18 * (slot % 9)), 2 * (69 + below)};
    }

    private static Integer at(int x, int y) {
        for (int slot = 0; slot < 90; slot++) {
            int[] corner = corner(slot);
            if (x >= corner[0] - 2 && x < corner[0] + 34 && y >= corner[1] - 2 && y < corner[1] + 34) {
                return slot;
            }
        }
        return null;
    }

    private int[] corner(int slot, boolean read) {
        int[] corner = corner(slot);
        if (read && has(Fault.SLOTS_ARE_A_ROW_TOO_LOW)) {
            corner[1] += 36;
        }
        if (read && has(Fault.SLOTS_ARE_A_PIXEL_OFF)) {
            corner[0] += 1;
        }
        return corner;
    }

    private synchronized BufferedImage picture() {
        if (client.phase.equals("disconnected")) {
            return Screens.titleScreen();
        }
        String set = where.shown.equals("none") ? "b" : where.shown;
        BufferedImage world = markerIsOff ? WITHOUT_THE_MARKER : Screens.normal(set);
        return menuIsOpen() ? pictures.computeIfAbsent(world, FakeWorld::menu) : world;
    }

    private static BufferedImage menu(BufferedImage behind) {
        BufferedImage image = Screens.copy(behind);
        Screens.fill(image, new Spec.Rect(464, 138, 352, 444), new Color(0xC6C6C6));
        for (int slot = 0; slot < 90; slot++) {
            int[] corner = corner(slot);
            Screens.fill(image, new Spec.Rect(corner[0] - 2, corner[1] - 2, 34, 34), new Color(0x373737));
            Screens.fill(image, new Spec.Rect(corner[0], corner[1], 34, 34), Color.WHITE);
            Screens.fill(image, new Spec.Rect(corner[0], corner[1], 32, 32), new Color(0x8B8B8B));
        }
        return image;
    }

    private Map<String, Object> state() {
        Map<String, Object> facts = facts(
                client.phase.equals("disconnected") ? "state-disconnected" : "state-container");
        if (client.phase.equals("disconnected")) {
            return facts;
        }
        Object screen = facts.get("screen");
        Map<String, Object> shown = new LinkedHashMap<>(hud);
        shown.put("bossBars", Json.array(hud.get("bossBars")).stream()
                .map(bar -> like(Json.array(Json.at(facts, "hud", "bossBars")).getFirst(),
                        Json.object(bar).entrySet().stream()
                                .flatMap(entry -> Stream.of(entry.getKey(), entry.getValue()))
                                .toArray()))
                .toList());
        facts.put("hud", shown);
        hud.put("actionBar", null);
        facts.put("synced", !has(Fault.STATE_IS_NEVER_IN_STEP));
        facts.put("syncSkipped", has(Fault.STATE_IS_NEVER_IN_STEP) ? "no_reply" : null);
        facts.put("player", like(facts.get("player"), "x", has(Fault.POSITION_IS_OF_THE_BLOCK) ? 0.5 : 0.0,
                "y", 198.38, "z", 0.0, "yaw", 0.0, "pitch", 0.0));
        facts.put("screen", client.screenTitle == null ? null : like(screen,
                "title", client.screenTitle,
                "container", menuIsOpen(),
                "slots", menuIsOpen() ? slots(Json.array(Json.object(screen).get("slots")).getFirst()) : List.of()));
        shorten(facts);
        if (has(Fault.ANSWERS_ARE_HUGE)) {
            facts.put("renderer", "x".repeat(DiagnoseRun.MOST_BYTES));
        }
        return facts;
    }

    private void shorten(Map<String, Object> facts) {
        int kept = 40;
        while (Json.write(facts).length() > DiagnoseRun.MOST_BYTES - 200) {
            kept--;
            Map<String, Object> screen = Json.object(facts.get("screen"));
            List<Object> slots = Json.array(screen.get("slots"));
            if (has(Fault.SLOTS_ARE_LEFT_OUT_INSTEAD)) {
                slots.removeLast();
            } else {
                for (Object slot : slots) {
                    if (Json.object(slot).get("item") != null) {
                        List<Object> lines = Json.array(Json.at(slot, "item", "tooltip"));
                        while (lines.size() > kept) {
                            lines.remove(has(Fault.SHORTENED_TOOLTIPS_KEEP_THE_END) ? 0 : lines.size() - 1);
                        }
                    }
                }
            }
            screen.put("truncated", !has(Fault.SHORTENED_STATE_SAYS_IT_IS_WHOLE));
            if (!has(Fault.SHORTENED_STATE_DOES_NOT_SAY_HOW)) {
                facts.put("shortened", List.of("tooltips to " + kept + " lines each"));
            }
        }
    }

    private List<Object> slots(Object example) {
        List<Object> slots = new ArrayList<>();
        for (int place = 0; place < (has(Fault.PLAYER_SLOTS_ARE_MISSING) ? 54 : 90); place++) {
            int[] corner = corner(place, true);
            boolean menu = place < 54;
            int index = menu ? place : place < 81 ? place - 45 : place - 81;
            Map<String, Object> item = menu ? menuItem(place) : playerItem(index);
            slots.add(like(example,
                    "slot", numbered(place),
                    "inventory", menu ? "menu" : "player",
                    "index", menu ? numbered(place) : has(Fault.HOTBAR_COMES_LAST) ? place - 54 : index,
                    "x", corner[0], "y", corner[1], "width", 32, "height", 32,
                    "item", item == null ? null : like(Json.object(example).get("item"),
                            item.entrySet().stream()
                                    .flatMap(entry -> Stream.of(entry.getKey(), entry.getValue()))
                                    .toArray())));
        }
        return slots;
    }

    private int numbered(int place) {
        if (!has(Fault.TWO_NUMBERS_ARE_SWAPPED) || place != 30 && place != 31) {
            return place;
        }
        return 61 - place;
    }

    private Map<String, Object> menuItem(int slot) {
        for (MenuPlan.Item item : plan.items()) {
            if (item.slot() == slot) {
                boolean other = has(Fault.MENU_HAS_ANOTHER_ITEM) && slot == 0;
                List<Object> tooltip = new ArrayList<>(List.of(item.name()));
                tooltip.addAll(has(Fault.LORE_IS_MISSING) ? List.of() : item.lore());
                return Map.of(
                        "id", other ? "minecraft:dirt" : "minecraft:" + item.material().toLowerCase(Locale.ROOT),
                        "count", has(Fault.COUNT_IS_ALWAYS_ONE) ? 1 : item.amount(),
                        "name", item.name(),
                        "tooltip", tooltip);
            }
        }
        return null;
    }

    private Map<String, Object> playerItem(int index) {
        Map<String, Object> item = carried.get(index);
        if (item == null) {
            return null;
        }
        String id = item.get("id").toString();
        int letter = id.indexOf(':') + 1;
        String name = has(Fault.PLAIN_ITEMS_ARE_NAMED_BY_THEIR_ID)
                ? id
                : Character.toUpperCase(id.charAt(letter)) + id.substring(letter + 1);
        List<Object> tooltip = new ArrayList<>(List.of(name));
        tooltip.addAll(Json.array(item.get("lore")));
        return Map.of("id", id, "count", item.get("count"), "name", name, "tooltip", tooltip);
    }

    private Map<String, Object> inventory(String which) {
        List<Object> items = new ArrayList<>();
        if (which.equals("menu")) {
            for (MenuPlan.Item item : plan.items()) {
                items.add(Map.of("slot", item.slot(), "material", item.material(), "amount", item.amount(),
                        "displayName", "§6" + item.name(),
                        "lore", item.lore().stream().map(line -> "§7" + line).toList()));
            }
        } else {
            carried.forEach((slot, item) -> items.add(Map.of(
                    "slot", slot,
                    "material", item.get("id").toString().substring("minecraft:".length()).toUpperCase(Locale.ROOT),
                    "amount", item.get("count"),
                    "lore", List.of())));
        }
        return Map.of("items", items);
    }

    private String save(BufferedImage image) throws IOException {
        Path file = Files.createDirectories(out.resolve("home/shots/id")).resolve(++files + ".png");
        Screens.save(image, file);
        return file.toString();
    }

    private Reply annotated() throws IOException {
        Map<String, Object> facts = facts("screenshot-slots");
        facts.remove("png");
        BufferedImage original = picture();
        BufferedImage sent = Screens.copy(original);
        List<Object> listed = new ArrayList<>();
        for (Object value : slots(Json.array(Json.at(facts("state-container"), "screen", "slots")).getFirst())) {
            Map<String, Object> slot = Json.object(value);
            int number = (Integer) slot.get("slot");
            int x = (Integer) slot.get("x");
            int y = (Integer) slot.get("y");
            if (!has(Fault.ONE_SLOT_IS_NOT_NUMBERED) || number != 17) {
                label(sent, x, y, has(Fault.DRAWN_NUMBERS_START_AT_ONE) ? number + 1
                        : has(Fault.TWO_DRAWN_NUMBERS_ARE_SWAPPED) && (number == 45 || number == 54) ? 99 - number
                        : number);
            }
            listed.add(like(Json.array(facts.get("slots")).getFirst(), "slot", number,
                    "x", has(Fault.ANNOTATED_SLOTS_DIFFER) && number == 89 ? x + 36 : x,
                    "y", y, "width", 32, "height", 32));
        }
        if (has(Fault.SOMETHING_ELSE_IS_DRAWN)) {
            Screens.fill(sent, new Spec.Rect(20, 20, 5, 5), Color.RED);
        }
        facts.put("slots", listed);
        facts.put("file", save(has(Fault.ORIGINAL_IS_DRAWN_ON) ? overFrames(sent) : original));
        return new Reply(false, Json.write(facts), List.of(new Image("image/png", Screens.png(sent))));
    }

    private static void label(BufferedImage image, int x, int y, int number) {
        String digits = Integer.toString(number);
        Screens.fill(image, new Spec.Rect(x, y, (4 * digits.length() + 1) * DOT, 7 * DOT), Color.BLACK);
        for (int i = 0; i < digits.length(); i++) {
            String[] rows = DIGITS[digits.charAt(i) - '0'].split(" ");
            for (int row = 0; row < rows.length; row++) {
                for (int column = 0; column < rows[row].length(); column++) {
                    if (rows[row].charAt(column) == '#') {
                        Screens.fill(image, new Spec.Rect(x + (1 + 4 * i + column) * DOT, y + (1 + row) * DOT,
                                DOT, DOT), Color.WHITE);
                    }
                }
            }
        }
    }

    private static BufferedImage overFrames(BufferedImage image) {
        int[] corner = corner(12);
        Screens.fill(image, new Spec.Rect(corner[0] - 2, corner[1] - 2, 36, 36), Color.YELLOW);
        return image;
    }

    private void pushed(String url, boolean required) {
        if (!has(Fault.TAKEN_BACK_PACK_STAYS_LISTED)) {
            packs.clear();
        }
        asked = url;
        String shown = has(Fault.PACK_ADDRESS_KEEPS_ITS_QUERY) ? url : bare(url);
        Map<String, Object> pack = like(
                Json.array(Fixtures.read("diagnostics-broken-packs").get("packs")).getFirst(),
                "id", "id-" + packs.size(), "url", shown, "required", required, "status", "waiting");
        if (!acceptsPacks) {
            packs.add(pack);
            client.screenTitle = PROMPT;
        } else if (has(Fault.WAIT_ANSWERS_FOR_THE_PACK_BEFORE) && url.contains(PackChecks.MISSING_TEXTURE)) {
            packs.add(like(pack, "url", shown.replace(PackChecks.MISSING_TEXTURE, PackChecks.WORKING),
                    "status", "successfully_loaded"));
        } else {
            packs.add(pack);
            arriving = () -> arrived(url);
        }
    }

    private static String bare(String url) {
        URI whole = URI.create(url);
        return whole.getScheme() + "://" + whole.getHost() + ":" + whole.getPort() + whole.getPath();
    }

    private void arrived(String url) {
        List<Map<String, Object>> old = List.copyOf(problems);
        problems.clear();
        drawn.clear();
        draw();
        resources = Map.of();
        failure = has(Fault.FAILED_RELOAD_OUTLIVES_THE_NEXT) ? failure : null;
        String status = "successfully_loaded";
        try {
            HttpURLConnection connection = (HttpURLConnection) URI.create(url).toURL().openConnection();
            find(connection.getInputStream().readAllBytes(), url);
            if (withoutDefaultFont() && !has(Fault.FILTERED_PACK_IS_APPLIED)) {
                status = "failed_reload";
                recover();
            }
        } catch (IOException e) {
            status = "failed_download";
            if (has(Fault.FAILED_PACK_KEEPS_OLD_PROBLEMS)) {
                problems.addAll(old);
            }
            log("Failed to download " + (has(Fault.LOG_DOES_NOT_NAME_THE_ADDRESS) ? "a pack"
                    : has(Fault.LOG_KEEPS_THE_QUERY) ? url : bare(url)));
        }
        if (!has(Fault.DRAWN_PROBLEMS_OUTLIVE_THE_RELOAD)) {
            drawn.clear();
        }
        if (has(Fault.MISSING_GLYPH_OUTLIVES_THE_PACK)) {
            glyphs.forEach(glyph -> drawn("missing_glyph", glyph));
        }
        if (!has(Fault.MISSING_GLYPH_IS_REPORTED_ONLY_ONCE)) {
            glyphs.clear();
        }
        draw();
        packs.getLast().put("status", status);
    }

    private boolean withoutDefaultFont() {
        Object filter = Json.object(Json.parse(new String(resources.get(Pack.METADATA), StandardCharsets.UTF_8)))
                .get("filter");
        return filter != null && !resources.containsKey("assets/minecraft/font/default.json")
                && Json.array(Json.at(filter, "block")).stream().anyMatch(block ->
                        Pattern.compile(Json.at(block, "namespace").toString()).matcher("minecraft").find()
                                && Pattern.compile(Json.at(block, "path").toString())
                                        .matcher("font/default.json").find());
    }

    private void recover() {
        resources = Map.of();
        markerIsOff = true;
        if (!has(Fault.FAILED_RELOAD_LEAVES_NO_LOG)) {
            log("Caught error loading resourcepacks, removing all selected resourcepacks");
        }
        if (!has(Fault.FAILED_RELOAD_HAS_NO_REASON)) {
            failure = "java.lang.IllegalStateException: Default font failed to load";
        }
        if (!has(Fault.FAILED_RELOAD_IS_NO_PROBLEM)) {
            problem("reload_failed", "java.lang.IllegalStateException");
        }
    }

    private void find(byte[] zip, String url) throws IOException {
        Map<String, byte[]> files = new TreeMap<>();
        try (ZipInputStream entries = new ZipInputStream(new ByteArrayInputStream(zip))) {
            for (ZipEntry entry = entries.getNextEntry(); entry != null; entry = entries.getNextEntry()) {
                files.put(entry.getName(), entries.readAllBytes());
            }
        }
        resources = files;
        for (Map.Entry<String, byte[]> file : files.entrySet()) {
            Matcher model = Pattern.compile("assets/([^/]+)/(models/(.+)\\.json)").matcher(file.getKey());
            if (!model.matches()) {
                continue;
            }
            Map<String, Object> read;
            try {
                read = Json.object(Json.parse(new String(file.getValue(), StandardCharsets.UTF_8)));
            } catch (IllegalArgumentException e) {
                if (!has(Fault.BROKEN_JSON_IS_NOT_REPORTED)) {
                    problem(has(Fault.BROKEN_JSON_IS_A_MISSING_TEXTURE) ? "missing_texture" : "invalid_json",
                            model.group(1) + ":" + model.group(2));
                }
                problem("missing_model", model.group(1) + ":" + model.group(3));
                continue;
            }
            if (read.get("textures") != null) {
                String[] texture = Json.at(read, "textures", "layer0").toString().split(":");
                if (!texture[0].equals("minecraft")
                        && !files.containsKey("assets/" + texture[0] + "/textures/" + texture[1] + ".png")) {
                    problem("missing_texture", texture[0] + ":" + texture[1]);
                }
            }
        }
        problem("missing_texture", "minecraft:block/something_of_the_game");
        if (has(Fault.WORKING_PACK_HAS_A_PROBLEM) && url.contains(PackChecks.WORKING)) {
            problem("missing_texture", BrokenPacks.TEXTURE);
        }
    }

    private void problem(String kind, String subject) {
        problems.add(problemOf(kind, subject));
    }

    private static Map<String, Object> problemOf(String kind, String subject) {
        return like(Json.array(Fixtures.read("diagnostics-broken-packs").get("problems")).getFirst(),
                "kind", kind, "subject", subject);
    }

    private Map<String, Object> diagnostics(String cursor, Integer limit) {
        boolean disconnected = client.phase.equals("disconnected");
        Map<String, Object> facts = facts(disconnected ? "diagnostics-disconnected" : "diagnostics-broken-packs");
        Object line = Json.array(Json.at(Fixtures.read("diagnostics-broken-packs"), "log", "items")).getFirst();
        String stream = "client-" + client.instanceId + ":";
        int from = cursor == null ? 0 : Integer.parseInt(cursor.substring(stream.length()));
        if (cursor != null && limit != null && limit < Inspector.MOST_LINES && from > 0) {
            from += has(Fault.LOG_SKIPS_A_LINE_AT_A_PAGE) ? 1 : has(Fault.LOG_REPEATS_A_LINE_AT_A_PAGE) ? -1 : 0;
        }
        int most = limit == null || has(Fault.LOG_IGNORES_THE_LIMIT) ? 50 : limit;
        int to = Math.min(lines.size(), from + most);
        List<Object> items = new ArrayList<>();
        for (int i = from; i < to; i++) {
            items.add(like(line, "sequence", i, "message", lines.get(i)));
        }
        facts.put("packs", List.copyOf(packs));
        facts.put("reload", like(facts.get("reload"), "failure", failure));
        facts.put("problems", Stream.concat(problems.stream(), drawn.values().stream()).toList());
        facts.put("disconnect", disconnected ? disconnect : null);
        Object log = facts.get("log");
        do {
            facts.put("log", like(log, "items", items, "nextCursor", stream + (from + items.size()),
                    "truncated", from + items.size() < lines.size()));
        } while (Json.write(facts).length() > DiagnoseRun.MOST_BYTES - 200 && items.removeLast() != null);
        return facts;
    }

    private Reply scenario(boolean guarded, List<Map<String, Object>> steps) throws IOException {
        List<Object> results = new ArrayList<>();
        if (guarded) {
            for (Map<String, Object> step : steps) {
                String action = (String) step.get("action");
                if (READING.contains(action) && !has(Fault.READ_ONLY_REFUSES_EVERYTHING)) {
                    if (has(Fault.READ_ONLY_RUNS_UP_TO_THE_CONSOLE_STEP) && action.equals("screenshot")) {
                        run(step, 0);
                    }
                    continue;
                }
                if (action.equals("console") && has(Fault.READ_ONLY_RUNS_THE_CONSOLE_STEP)) {
                    readOnly.run(List.of((String) step.get("command")));
                }
                return new Reply(true, "the agent is read-only"
                        + (has(Fault.REFUSAL_NAMES_NO_STEP) ? "" : ", so it cannot run " + action), List.of());
            }
        }
        boolean passed = true;
        for (int index = 0; index < steps.size() && passed; index++) {
            Map<String, Object> result = run(steps.get(index), index);
            passed = (Boolean) result.get("passed");
            results.add(result);
        }
        return text(Map.of("passed", passed, "summary", passed ? "passed" : "failed", "steps", results));
    }

    private Map<String, Object> run(Map<String, Object> step, int index) throws IOException {
        int start = lines.size();
        long millis = step.get("timeoutMillis") instanceof Number number ? number.longValue() : 15_000;
        String wrong = null;
        String detail = "ok";
        switch ((String) step.get("action")) {
            case "console" -> {
                if (!has(Fault.CONSOLE_STEP_IS_NOT_DISPATCHED)) {
                    where.run(List.of((String) step.get("command")));
                }
                detail = "dispatched=" + !has(Fault.CONSOLE_STEP_IS_NOT_DISPATCHED) + " output=[]";
            }
            case "screenshot" -> detail = has(Fault.PICTURE_STEP_NAMES_NO_FILE) ? "saved" : "saved to "
                    + save(has(Fault.PICTURE_WITHOUT_THE_MENU) ? Screens.normal("b") : picture());
            case "client_screen_open" -> wrong = client.screenTitle != null
                    && client.screenTitle.contains((String) step.get("title"))
                    ? null
                    : waited(start, "screen");
            case "client_pack_loaded" -> wrong = packLoaded(millis);
            case "assert_inventory" -> wrong = held(step);
            case "wait_for" -> wrong = step.get("condition").equals("player_online")
                    && step.get("name").equals(PLAYER) ? null : "timed out";
            case "assert_block" -> wrong = step.get("material").equals("BEDROCK") ? null : "found BEDROCK";
            case "assert_player" -> wrong = step.get("player").equals(PLAYER)
                    && step.get("gameMode").equals("SPECTATOR") ? null : "found " + PLAYER;
            default -> {
            }
        }
        Map<String, Object> result = new LinkedHashMap<>(Map.of(
                "step", index, "action", step.get("action"), "passed", wrong == null,
                "detail", wrong == null ? detail : wrong));
        if (wrong != null) {
            result.put("evidence", evidence(start));
        }
        return result;
    }

    private String waited(int start, String waitingFor) {
        long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
        while (lines.size() == start && System.nanoTime() < deadline) {
            pause(50);
        }
        return "waitingFor=[" + waitingFor + "]";
    }

    private void pause(long millis) {
        try {
            wait(millis);
        } catch (InterruptedException e) {
            throw new AssertionError(e);
        }
    }

    private String packLoaded(long millis) {
        arriving.run();
        arriving = () -> {
        };
        Object status = packs.getLast().get("status");
        if (status.equals("successfully_loaded")) {
            return null;
        }
        if (has(Fault.FAILED_PACK_IS_WAITED_FOR)) {
            pause(millis);
        }
        return "waitingFor=[pack_" + status + "]";
    }

    private String held(Map<String, Object> step) {
        if (!step.get("player").equals(PLAYER) || !step.get("title").equals(client.screenTitle)
                || !step.get("size").equals((long) plan.size())) {
            return "expected " + step + " but the menu is " + client.screenTitle;
        }
        for (Object expected : Json.array(step.get("slots"))) {
            Map<String, Object> slot = Json.object(expected);
            Map<String, Object> item = menuItem(((Long) slot.get("slot")).intValue());
            if (item == null ? !Boolean.TRUE.equals(slot.get("empty"))
                    : !item.get("name").equals(slot.get("name"))
                            || !((Integer) item.get("count")).equals(((Long) slot.get("amount")).intValue())
                            || slot.get("lore") != null
                                    && !Json.array(item.get("tooltip")).contains(slot.get("lore"))) {
                return "slot " + slot + " holds " + item;
            }
        }
        return null;
    }

    private String evidence(int start) throws IOException {
        StringBuilder evidence = new StringBuilder("events:0");
        if (!has(Fault.EVIDENCE_HAS_NO_PICTURE)) {
            evidence.append(" picture: ").append(Json.write(save(
                    has(Fault.EVIDENCE_SHOWS_ANOTHER_MOMENT) ? Screens.normal("b") : picture())));
        }
        if (!has(Fault.EVIDENCE_HAS_NO_LOG)) {
            evidence.append(" log: ").append(
                    lines.subList(has(Fault.EVIDENCE_HAS_OLDER_LOG) ? 0 : start, lines.size()));
        }
        return evidence.toString();
    }
}
