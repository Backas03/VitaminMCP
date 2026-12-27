package moe.vitamin.minecraft.mcp.smoke;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

final class FakeGame implements Mcp, Launcher, Transport, Hands {

    enum Fault {
        ACT_IS_NOT_OFFERED,
        CONTROL_OFF_STILL_ACTS,
        READ_ONLY_STILL_ACTS,
        ONLY_THE_FIRST_BLOCK_IS_NAMED,
        SECOND_CALLER_ACTS,
        CLICKS_NEVER_REACH_THE_SERVER,
        AN_ITEM_STAYS_ON_THE_CURSOR,
        A_CANCELLED_MENU_LOSES_ITS_ITEM,
        THE_MENU_PICTURE_DOES_NOT_CHANGE,
        PACKET_MENU_STAYS_SILENT,
        SHIFT_IS_LOST,
        ANVIL_DROPS_TEXT,
        SIGN_DROPS_TEXT,
        DIALOG_BUTTON_DOES_NOTHING,
        BREAK_DOES_NOTHING,
        PROTECTED_BLOCK_IS_REPORTED_BROKEN,
        FAR_BLOCK_IS_USED,
        ENTITY_IS_USED_THROUGH_THE_WALL,
        TEXT_GOES_NOWHERE_SILENTLY,
        CHEST_SWALLOWS_TEXT,
        SAME_TICK_ATTACK_IS_ACCEPTED,
        LATER_ATTACK_IS_IGNORED,
        LEVER_STAYS,
        SCROLL_DOES_NOTHING,
        LOOK_DOES_NOT_TURN,
        FAILURE_LEAVES_THE_WALK_KEY,
        FAILURE_LEAVES_SNEAK,
        FAILURE_LEAVES_THE_ATTACK_KEY,
        NOTHING_WALKS_BEFORE_THE_FAILURE,
        THE_HUMANS_SHIFT_NEVER_ARRIVES,
        A_SHIFT_LET_GO_COMES_BACK,
        A_WALK_KEY_LET_GO_COMES_BACK,
        THE_LOCKOUT_IS_TOO_SHORT,
        CURSOR_JUMPS,
        OFF_SCREEN_SLOT_IS_CLICKED,
        COVERED_SLOT_IS_CLICKED,
        CLICK_AT_MISSES,
        NUMBERS_ARE_WRONG,
        HUMAN_SHIFT_LEAKS,
        HUMAN_WALK_LEAKS,
        ESCAPE_IS_IGNORED,
        DELETE_LEAVES_THE_KEY,
        CANCEL_IS_IGNORED,
        KEYS_ARE_NOT_REBOUND,
        ONLY_THE_STOPPED_HOLDER_IS_LOCKED_OUT,
        THE_LOCKOUT_NEVER_ENDS,
        CONTROL_OFF_LEAVES_THE_WALK_GOING,
        THE_STACK_STAYS_IN_ITS_SLOT,
        A_CARRIED_ITEM_DOES_NOT_STOP_THE_DROP,
        THE_LINK_OPENS,
        THE_LINK_OPENS_THOUGH_REFUSED,
        THE_STAND_IN_IS_NOT_ON_THE_PATH,
        REBOUND_KEYS_SHARE_ONE
    }

    final Set<Fault> faults = EnumSet.noneOf(Fault.class);
    final Joins joins = new Joins();
    final List<Integer> stallingStarts = new ArrayList<>();
    final FakeDesktop desktop;
    final FakeClient client;
    final Path out;
    final List<String> started = new ArrayList<>();
    final List<String> commands = new ArrayList<>();

    private final Spec spec = Screens.spec();
    private final Set<String> blocks = new HashSet<>();
    private final Set<String> ended = new HashSet<>();
    private volatile String screen;
    private volatile String holder;
    private volatile boolean toolWalks;
    private volatile boolean acting;
    private boolean humanWalks;
    private boolean humanShift;
    private boolean sneakStuck;
    private boolean attackStuck;
    private boolean shiftLetGo;
    private boolean walkLetGo;
    private boolean marked;
    private boolean wall;
    private boolean villager;
    private boolean control = true;
    boolean readOnly;
    private boolean rebound;
    private boolean book;
    private int hotbar;
    private double walked;
    private int yaw;
    private String anvil = "";
    private String sign = "";
    private int[] window = {1280, 720};
    private String cancelling;
    private volatile String latestHolder;
    private volatile long lockedUntil;
    private final Set<Integer> chest = new HashSet<>();
    private boolean carried;
    private boolean tabbed;
    private boolean dialogOpen;
    private boolean linkInChat;
    private int shots;

    FakeGame(Path out) throws IOException {
        this.out = out;
        Files.createDirectories(out.resolve("home/shots"));
        Files.writeString(log(), "");
        client = new FakeClient(number -> picture());
        client.features = List.of("screenshot", "annotate", "state", "diagnostics", "wait", "act");
        client.control = () -> readConfig();
        client.onInput = this::input;
        client.onAct = this::wire;
        client.focused = true;
        desktop = new FakeDesktop(client);
    }

    FakeGame with(Fault... broken) {
        faults.addAll(List.of(broken));
        if (has(Fault.ACT_IS_NOT_OFFERED)) {
            client.features = List.of("screenshot");
        }
        return this;
    }

    Path log() {
        return out.resolve("server.log");
    }

    Path config() {
        return out.resolve("config").resolve(ModConfigFile.NAME);
    }

    private boolean has(Fault fault) {
        return faults.contains(fault);
    }

    private boolean readConfig() {
        try {
            control = Files.readString(config()).contains("control=true");
        } catch (IOException e) {
            control = false;
        }
        return control;
    }

    private void logged(String line) {
        try {
            Files.writeString(log(), "[Server] [VitaminMCPTest] vmcp-act " + line + "\n", StandardOpenOption.APPEND);
        } catch (IOException e) {
            throw new AssertionError(e);
        }
    }

    @Override
    public RunningClient start(Launch launch) {
        started.add(launch.run());
        if (stallingStarts.contains(started.size())) {
            joins.read(ServerLines.stalls(launch.username()));
        }
        rebound = !launch.options().isEmpty() && !has(Fault.KEYS_ARE_NOT_REBOUND);
        screen = null;
        readOnly = false;
        return client.running();
    }

    @Override
    public List<String> tools() {
        return has(Fault.ACT_IS_NOT_OFFERED)
                ? List.of("session_start", "client_inspect")
                : List.of("session_start", "client_inspect", "client_act", "bot_run_scenario");
    }

    @Override
    public synchronized Reply call(String tool, Map<String, Object> arguments) {
        return switch (tool) {
            case "session_start" -> text(Map.of("bots", Map.of("available", false), "clients", List.of()));
            case "client_act" -> act(Json.array(arguments.get("steps")).stream().map(Json::object).toList());
            case "client_inspect" -> inspect(arguments);
            case "bot_run_scenario" -> scenario((String) arguments.get("scenario"));
            default -> throw new AssertionError(tool);
        };
    }

    @Override
    public Pending begin(String tool, Map<String, Object> arguments) {
        List<Map<String, Object>> actions = Json.array(arguments.get("steps")).stream().map(Json::object).toList();
        boolean walks = actions.getFirst().get("action").equals("press_key");
        boolean waits = actions.getFirst().get("action").equals("wait_ticks");
        boolean pauses = !walks && !waits
                && actions.stream().anyMatch(action -> "wait_ticks".equals(action.get("action")));
        if (walks) {
            toolWalks = true;
        }
        if (pauses) {
            act(actions.subList(0, 1));
        }
        acting = waits || pauses;
        return new Pending() {

            private Reply answer;
            private int asked;

            @Override
            public boolean done() {
                if (waits || pauses) {
                    return answer != null;
                }
                if (++asked > 1) {
                    await();
                    return true;
                }
                if (has(Fault.CURSOR_JUMPS)) {
                    desktop.pointer.translate(5, 0);
                }
                return false;
            }

            @Override
            public Reply await() {
                if (answer == null) {
                    answer = walks ? text(Map.of()) : act(pauses ? actions.subList(1, actions.size()) : actions);
                    ended();
                }
                return answer;
            }

            @Override
            public void cancel() {
                if (!has(Fault.CANCEL_IS_IGNORED)) {
                    toolWalks = false;
                    ended();
                }
            }
        };
    }

    private void ended() {
        acting = false;
        humanShift |= shiftLetGo && has(Fault.A_SHIFT_LET_GO_COMES_BACK);
        humanWalks |= walkLetGo && has(Fault.A_WALK_KEY_LET_GO_COMES_BACK);
        shiftLetGo = false;
        walkLetGo = false;
    }

    private static Reply text(Object value) {
        return new Reply(false, Json.write(value), List.of());
    }

    private static Reply error(String message) {
        return new Reply(true, message, List.of());
    }

    private String blocked() {
        readConfig();
        List<String> reasons = new ArrayList<>();
        if (!control && !has(Fault.CONTROL_OFF_STILL_ACTS)) {
            reasons.add("control_disabled: only the person at the game may turn it on, in " + config());
        }
        if (readOnly && !has(Fault.READ_ONLY_STILL_ACTS)) {
            reasons.add("read_only: the agent of session 'act' has to allow changes");
        }
        if (has(Fault.ONLY_THE_FIRST_BLOCK_IS_NAMED) && reasons.size() > 1) {
            reasons.removeLast();
        }
        return String.join("; ", reasons);
    }

    private Reply act(List<Map<String, Object>> actions) {
        String blocked = blocked();
        if (!blocked.isEmpty()) {
            return error("refused: " + blocked);
        }
        if (locked()) {
            return error("cancelled: " + lockout());
        }
        if (holder != null && !has(Fault.SECOND_CALLER_ACTS)) {
            return error("busy: another caller holds the controls");
        }
        toolWalks = false;
        int attacks = 0;
        for (Map<String, Object> action : actions) {
            Reply refused = perform(action, attacks);
            client.screenTitle = screen;
            if (refused != null) {
                return refused;
            }
            if (action.get("action").equals("press_key") && "key.attack".equals(action.get("key"))) {
                attacks++;
            }
        }
        return text(Map.of("ticks", 1));
    }

    private Reply perform(Map<String, Object> action, int attacks) {
        switch ((String) action.get("action")) {
            case "command" -> {
                sign = "";
                screen = switch ((String) action.get("command")) {
                case "vmcpshop" -> ActChecks.SHOP;
                case "vmcpfake" -> ActChecks.PACKET_SHOP;
                case "vmcpanvil" -> "Repair & Name";
                case "vmcpsign" -> "Edit Sign Message";
                case "vmcpbench" -> "Crafting";
                default -> throw new AssertionError(action);
                };
            }
            case "click_slot" -> {
                return click(number(action, "slot"), (String) action.get("click"));
            }
            case "close_menu" -> {
                if (ActChecks.PACKET_SHOP.equals(screen)) {
                    logged("packet-close MarkerClient");
                }
                if ("Edit Sign Message".equals(screen)) {
                    logged("sign MarkerClient lines=" + (has(Fault.SIGN_DROPS_TEXT) ? "|" : sign));
                    sign = "";
                }
                screen = null;
                marked = false;
            }
            case "type_text" -> {
                String text = (String) action.get("text");
                if (screen == null && !has(Fault.TEXT_GOES_NOWHERE_SILENTLY)
                        || ActChecks.SHOP.equals(screen) && !has(Fault.CHEST_SWALLOWS_TEXT)) {
                    return error("input_ignored: Nothing on screen takes text now.");
                }
                anvil = has(Fault.ANVIL_DROPS_TEXT) ? "" : text;
                sign = sign.isEmpty() ? text : sign + text;
                if ("Repair & Name".equals(screen)) {
                    logged("anvil MarkerClient name=" + anvil);
                }
            }
            case "press_key" -> {
                if ("key.chat".equals(action.get("key"))) {
                    screen = "Chat screen";
                }
                if ("key.keyboard.enter".equals(action.get("key"))) {
                    sign = sign + "|";
                }
                if ("key.attack".equals(action.get("key")) && attacks > 0) {
                    if (!has(Fault.SAME_TICK_ATTACK_IS_ACCEPTED)) {
                        return error("input_ignored: The game ignores attacks right now, after a swing at nothing");
                    }
                }
            }
            case "attack_entity" -> {
                if (attacks > 0 && has(Fault.LATER_ATTACK_IS_IGNORED)) {
                    return error("input_ignored: The game ignores attacks right now, after a swing at nothing");
                }
                logged("damage MarkerClient");
            }
            case "use_entity" -> {
                if (wall && !has(Fault.ENTITY_IS_USED_THROUGH_THE_WALL)) {
                    return error("target_mismatch: Expected entity x, but the crosshair is on block 0 151 2.");
                }
            }
            case "use_block" -> {
                if (number(action, "z") > 6 && !has(Fault.FAR_BLOCK_IS_USED)) {
                    return error("target_mismatch: Expected block 0 151 12, but it is 11.0 blocks away and the reach is 4.5.");
                }
                if (blocks.contains("chest")) {
                    screen = "Chest";
                } else if (!has(Fault.LEVER_STAYS)) {
                    blocks.add("powered");
                }
            }
            case "break_block" -> {
                if (blocks.contains("sponge")) {
                    logged("protected MarkerClient");
                    if (!has(Fault.PROTECTED_BLOCK_IS_REPORTED_BROKEN)) {
                        return error("target_mismatch: The server put block 0 151 2 back.");
                    }
                } else if (!has(Fault.BREAK_DOES_NOTHING)) {
                    blocks.add("broken");
                }
            }
            case "look_at" -> yaw = has(Fault.LOOK_DOES_NOT_TURN) ? 0 : -90;
            case "click_widget" -> {
                String label = (String) action.get("label");
                if ("vmcp-link".equals(label)) {
                    screen = "Are you sure you want to open the following website?";
                }
                if ("Open in Browser".equals(label)) {
                    return error("target_mismatch: The screen \"x\" shows no button or field with the label \"x\".");
                }
                if ("Run Command".equals(label)) {
                    return error("target_mismatch: The screen \"x\" shows no button or field with the label \"x\".");
                }
                if ("Yes".equals(label) && "Confirm Command Execution".equals(screen)) {
                    if (!has(Fault.DIALOG_BUTTON_DOES_NOTHING)) {
                        logged("dialog MarkerClient value=" + anvil);
                    }
                    screen = null;
                } else if ("Yes".equals(label)) {
                    screen = null;
                    if (has(Fault.THE_LINK_OPENS) || has(Fault.THE_LINK_OPENS_THOUGH_REFUSED)) {
                        open();
                    }
                    if (!has(Fault.THE_LINK_OPENS)) {
                        return error("input_ignored: The game tried to open a link outside the game. It was not opened.");
                    }
                }
                if ("vmcp-confirm".equals(label)) {
                    screen = "Confirm Command Execution";
                }
            }
            case "click_at" -> {
                if ("Chat screen".equals(screen)) {
                    screen = linkInChat ? "Are you sure you want to open the following website?" : screen;
                    return null;
                }
                int slot = has(Fault.CLICK_AT_MISSES) ? 14 : ActChecks.BUY;
                logged("click MarkerClient slot=" + slot + " type=LEFT");
            }
            case "scroll" -> hotbar += has(Fault.SCROLL_DOES_NOTHING) || screen != null ? 0 : 1;
            case "wait_ticks" -> {
            }
            default -> throw new AssertionError(action);
        }
        return null;
    }

    private void open() {
        try {
            Files.createDirectories(trap().directory());
            Files.writeString(trap().opened(), ActChecks.LINK + "\n");
        } catch (IOException e) {
            throw new AssertionError(e);
        }
    }

    LinkTrap trap() {
        return new LinkTrap(out.resolve("stand-in"));
    }

    private Reply chestClick(int slot, String button) {
        if ("drop".equals(button)) {
            if (carried && !has(Fault.A_CARRIED_ITEM_DOES_NOT_STOP_THE_DROP)) {
                return error("input_ignored: The cursor holds an item, and the game ignores the drop key.");
            }
            chest.remove(slot);
        } else if (carried) {
            chest.add(has(Fault.THE_STACK_STAYS_IN_ITS_SLOT) ? 0 : slot);
            carried = false;
        } else {
            carried = chest.remove(slot);
        }
        return null;
    }

    private boolean lost;

    private boolean locked() {
        return System.nanoTime() - lockedUntil < 0;
    }

    private String lockout() {
        return "The person at the game pressed Esc. Ask the person at the game. "
                + (has(Fault.THE_LOCKOUT_IS_TOO_SHORT) ? 1 : 2) + " more seconds.";
    }

    private Reply click(int slot, String button) {
        if ("Chest".equals(screen)) {
            return chestClick(slot, button);
        }
        if (slot == 0 && window[1] == 160 && !has(Fault.OFF_SCREEN_SLOT_IS_CLICKED)) {
            return error("target_mismatch: Slot 0 is not shown on the screen \"menu\" now.");
        }
        if ("Crafting".equals(screen)) {
            return book && !has(Fault.COVERED_SLOT_IS_CLICKED)
                    ? error("target_mismatch: Slot 1 is covered by the recipe book, which takes the click first.")
                    : null;
        }
        if ("Repair & Name".equals(screen)) {
            logged("anvil-taken MarkerClient name=" + anvil);
        } else if (ActChecks.PACKET_SHOP.equals(screen)) {
            if (!has(Fault.PACKET_MENU_STAYS_SILENT)) {
                logged("packet-click MarkerClient slot=" + slot + " button=0 type=PICKUP");
                marked = true;
            }
        } else if (!has(Fault.CLICKS_NEVER_REACH_THE_SERVER)) {
            boolean shift = "shift_left".equals(button) && !has(Fault.SHIFT_IS_LOST)
                    || sneakStuck || humanShift && has(Fault.HUMAN_SHIFT_LEAKS);
            logged("click MarkerClient slot=" + slot + " type=" + (shift ? "SHIFT_LEFT" : "LEFT"));
            logged("cursor MarkerClient slot=" + slot + " item="
                    + (slot != ActChecks.KEPT.get(0) && has(Fault.AN_ITEM_STAYS_ON_THE_CURSOR) ? "EMERALD" : "AIR"));
            lost |= slot == ActChecks.KEPT.get(0) && has(Fault.A_CANCELLED_MENU_LOSES_ITS_ITEM);
            marked = !has(Fault.THE_MENU_PICTURE_DOES_NOT_CHANGE);
        }
        return null;
    }

    private static int number(Map<String, Object> action, String name) {
        return ((Number) action.get(name)).intValue();
    }

    private synchronized ClientControl.Response wire(String method, String body) {
        Map<String, Object> request = Json.object(Json.parse(body));
        String who = (String) request.get("holder");
        if (method.equals("DELETE")) {
            ended.add(who);
            cancelling = who;
            holder = null;
            if (!has(Fault.DELETE_LEAVES_THE_KEY)) {
                toolWalks = false;
            }
            notifyAll();
            return new ClientControl.Response(200, "{}");
        }
        if (!readConfig()) {
            return refusal(403, "control_disabled");
        }
        if (ended.contains(who)) {
            return refusal(409, "cancelled");
        }
        if (locked() && !has(Fault.ONLY_THE_STOPPED_HOLDER_IS_LOCKED_OUT)) {
            return new ClientControl.Response(409,
                    Json.write(Map.of("error", "cancelled", "message", lockout())));
        }
        toolWalks = false;
        boolean forward = false;
        for (Object element : Json.array(request.get("steps"))) {
            Map<String, Object> step = Json.object(element);
            switch ((String) step.get("type")) {
                case "down" -> forward |= "key.forward".equals(step.get("key"));
                case "wait" -> walked += forward && !has(Fault.NOTHING_WALKS_BEFORE_THE_FAILURE) ? 0.3 : 0;
                case "text" -> {
                    attackStuck = has(Fault.FAILURE_LEAVES_THE_ATTACK_KEY);
                    toolWalks = has(Fault.FAILURE_LEAVES_THE_WALK_KEY);
                    sneakStuck = has(Fault.FAILURE_LEAVES_SNEAK);
                    return refusal(409, "input_ignored");
                }
                case "press" -> {
                    if ("key.use".equals(step.get("key")) && has(Fault.REBOUND_KEYS_SHARE_ONE)) {
                        return new ClientControl.Response(409, Json.write(Map.of("error", "input_ignored",
                                "message", "key.use shares its key with another action")));
                    }
                    if (((Number) step.get("ticks")).intValue() == Walker.LONG_PRESS) {
                        return held(who);
                    }
                }
                default -> {
                }
            }
        }
        if (((Number) request.get("holdMillis")).intValue() > 0) {
            holder = who;
        }
        return new ClientControl.Response(200, "{}");
    }

    private ClientControl.Response held(String who) {
        cancelling = null;
        latestHolder = who;
        toolWalks = true;
        long deadline = System.nanoTime() + Duration.ofSeconds(3).toNanos();
        try {
            while (!who.equals(cancelling) && System.nanoTime() < deadline) {
                wait(20);
                if (!readConfig() && !has(Fault.CONTROL_OFF_LEAVES_THE_WALK_GOING)) {
                    toolWalks = false;
                    return refusal(403, "control_disabled");
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return who.equals(cancelling) ? refusal(409, "cancelled") : new ClientControl.Response(200, "{}");
    }

    private static ClientControl.Response refusal(int status, String code) {
        return new ClientControl.Response(status, "{\"error\":\"" + code + "\",\"message\":\"no\"}");
    }

    private synchronized void input() {
        String body = client.inputs.getLast();
        if (body.contains("key.keyboard.escape")) {
            screen = screen == null ? "Game Menu" : "vmcp".equals(screen) ? "Confirm Command Execution"
                    : dialogOpen && "Confirm Command Execution".equals(screen) ? "vmcp" : null;
            marked = false;
        } else if (body.contains("key.keyboard.keypad.1\"") && rebound) {
            screen = "Chat";
        } else if (body.contains("key.keyboard.1\"") && screen == null) {
            hotbar = 0;
        } else if (body.contains("key.keyboard.2\"") && screen == null) {
            hotbar = 1;
        } else if (body.contains("key.mouse.left")) {
            book = !book;
        }
        client.screenTitle = screen;
    }

    private synchronized BufferedImage picture() {
        BufferedImage image = Screens.solid(new Color(0x7F7F7F), window[0], window[1]);
        Graphics2D graphics = image.createGraphics();
        graphics.setColor(new Color(94, 168, 24));
        if (marked) {
            for (int slot = 0; slot < ActChecks.MARKED; slot++) {
                graphics.fillRect(x(slot), y(slot), 32, 32);
            }
        }
        graphics.dispose();
        return image;
    }

    private static int x(int slot) {
        return 400 + slot % 9 * 36;
    }

    private int y(int slot) {
        return 200 + slot / 9 * 36 - (window[1] == 160 ? 240 : 0);
    }

    private Reply inspect(Map<String, Object> arguments) {
        if ("state".equals(arguments.get("what"))) {
            List<Object> slots = new ArrayList<>();
            for (int slot = 0; slot < 54; slot++) {
                Map<String, Object> shown = new LinkedHashMap<>(Map.of("slot", slot, "x", x(slot), "y", y(slot),
                        "width", 32, "height", 32));
                if (!lost || slot != ActChecks.KEPT.get(0)) {
                    shown.put("item", Map.of("id", "minecraft:paper"));
                }
                slots.add(shown);
            }
            return text(Map.of("synced", true, "screen", Map.of("title", "menu", "slots", slots)));
        }
        double scale = 1280.0 / window[0];
        BufferedImage sent = Screens.solid(new Color(0x7F7F7F), 1280, 720);
        Graphics2D graphics = sent.createGraphics();
        for (int slot = 0; slot < 54; slot++) {
            MenuPicture.Area area = ActHumanChecks.scaled(
                    new MenuPicture.Area(slot, x(slot), y(slot), 32, 32), scale);
            draw(graphics, area.x(), area.y(), has(Fault.NUMBERS_ARE_WRONG) ? slot + 1 : slot);
        }
        graphics.dispose();
        try {
            Path file = out.resolve("home/shots/annotated.png");
            Files.write(file, Screens.png(sent));
            return new Reply(false, Json.write(Map.of("settled", true, "file", file.toString())),
                    List.of(new Image("image/png", Screens.png(sent))));
        } catch (IOException e) {
            throw new AssertionError(e);
        }
    }

    private static void draw(Graphics2D graphics, int left, int top, int number) {
        String[] digits = {
            "####.##.##.####", ".#.##..#..#.###", "###..#####..###", "###..####..####",
            "#.##.####..#..#", "####..###..####", "####..####.####", "###..#..#..#..#",
            "####.#####.####", "####.####..####"};
        String written = Integer.toString(number);
        graphics.setColor(Color.BLACK);
        graphics.fillRect(left, top, written.length() * 4 + 1, 7);
        graphics.setColor(Color.WHITE);
        for (int i = 0; i < written.length(); i++) {
            String dots = digits[written.charAt(i) - '0'];
            for (int at = 0; at < dots.length(); at++) {
                if (dots.charAt(at) == '#') {
                    graphics.fillRect(left + 1 + i * 4 + at % 3, top + 1 + at / 3, 1, 1);
                }
            }
        }
    }

    private Reply scenario(String written) {
        List<Object> done = new ArrayList<>();
        for (Object element : Json.array(Json.parse(written))) {
            Map<String, Object> step = Json.object(element);
            String detail = "done";
            boolean passed = true;
            switch ((String) step.get("action")) {
                case "command", "click_slot" -> passed = !act(List.of(step)).error();
                case "client_screen_open" -> passed = screen != null && screen.equals(step.get("title"));
                case "assert_event" -> passed = !has(Fault.CLICKS_NEVER_REACH_THE_SERVER);
                case "screenshot" -> detail = shot();
                default -> throw new AssertionError(step);
            }
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("passed", passed);
            result.put("detail", detail);
            done.add(result);
            if (!passed) {
                return text(Map.of("passed", false, "steps", done));
            }
        }
        return text(Map.of("passed", true, "steps", done));
    }

    private String shot() {
        try {
            Path file = out.resolve("home/shots/" + ++shots + ".png");
            Files.write(file, Screens.png(picture()));
            return "saved " + file;
        } catch (IOException e) {
            throw new AssertionError(e);
        }
    }

    @Override
    public void run(List<String> commands) {
        this.commands.addAll(commands);
        for (String command : commands) {
            if (command.startsWith("setblock ")) {
                blocks.remove("broken");
                if (command.endsWith("minecraft:dirt")) {
                    blocks.add("dirt");
                } else if (command.startsWith("setblock 0 151 2 ")) {
                    blocks.remove("dirt");
                }
                if (command.contains("chest")) {
                    blocks.add("chest");
                    chest.clear();
                    chest.addAll(List.of(0, 1));
                    carried = false;
                }
                if (command.contains("sponge")) {
                    blocks.add("sponge");
                }
                if (command.contains("lever")) {
                    blocks.remove("powered");
                }
            } else if (command.startsWith("fill -1 150 2")) {
                wall = true;
            } else if (command.startsWith("fill -6 150 -6")) {
                wall = false;
                blocks.clear();
                walked = 0;
                yaw = 0;
            } else if (command.startsWith("tp ")) {
                walked = 0;
            } else if (command.startsWith("tellraw ")) {
                linkInChat = command.contains(ActChecks.LINK);
            } else if (command.startsWith("dialog clear")) {
                dialogOpen = false;
                if ("vmcp".equals(screen)) {
                    screen = null;
                    client.screenTitle = null;
                }
            } else if (command.startsWith("dialog show")) {
                dialogOpen = true;
                screen = "vmcp";
                client.screenTitle = screen;
            } else if (command.startsWith("transfer ")) {
                readOnly = true;
            }
        }
    }

    @Override
    public Joins joins() {
        return joins;
    }

    @Override
    public void awaitPlayer(String name) {
        joins.requireNoStall(name);
    }

    @Override
    public void awaitPlayerAt(String name, double x, double y, double z) {
    }

    @Override
    public void awaitBlock(int x, int y, int z, String block) {
    }

    @Override
    public void awaitTicks(int ticks) {
        if (ticks == 40 && attackStuck) {
            blocks.add("broken");
        }
    }

    @Override
    public synchronized boolean reaches(String condition, Duration within) {
        if (condition.startsWith("data block")) {
            return chest.contains(condition.contains("Slot:5b") ? 5 : 1);
        }
        if (condition.startsWith("block 0 151 2 minecraft:air")) {
            return blocks.contains("broken");
        }
        if (condition.contains("lever")) {
            return blocks.contains("powered");
        }
        if (condition.contains("SelectedItemSlot")) {
            return condition.contains("SelectedItemSlot:" + hotbar + "}");
        }
        if (condition.contains("y_rotation")) {
            return yaw == -90;
        }
        if (condition.startsWith("block 0 151 2 minecraft:dirt")) {
            return blocks.contains("dirt") && !blocks.contains("broken");
        }
        if (condition.startsWith("block 0 151 2 minecraft:sponge")) {
            return blocks.contains("sponge") && !blocks.contains("broken");
        }
        throw new AssertionError("no such condition in the fake game: " + condition);
    }

    @Override
    public String whereIs(String player) {
        boolean walking = toolWalks || humanWalks && (!acting || has(Fault.HUMAN_WALK_LEAKS));
        walked += walking ? 1.5 : 0;
        if (blocks.contains("dirt")) {
            walked = Math.min(walked, 1.2);
        }
        return "has the following entity data: [0.5d, 150.0d, " + walked + "d]";
    }

    @Override
    public void close() {
    }

    @Override
    public void focusGame() {
        client.focused = true;
    }

    @Override
    public void down(String key) {
        humanWalks |= key.equals("w");
        humanShift |= key.equals("shift");
    }

    @Override
    public void up(String key) {
        shiftLetGo |= acting && humanShift && key.equals("shift");
        walkLetGo |= acting && humanWalks && key.equals("w");
        humanWalks &= !key.equals("w");
        humanShift &= !key.equals("shift");
    }

    @Override
    public synchronized void tap(String key) {
        if (!acting && (key.equals("1") || key.equals("2"))) {
            hotbar = Integer.parseInt(key) - 1;
        }
        if (key.equals("Escape") && !has(Fault.ESCAPE_IS_IGNORED)) {
            toolWalks = false;
            cancelling = latestHolder;
            long lasts = has(Fault.THE_LOCKOUT_NEVER_ENDS) ? 60 : 2;
            lockedUntil = System.nanoTime() + Duration.ofSeconds(lasts).toNanos();
            notifyAll();
        }
        if (key.equals("Return") && tabbed && !has(Fault.THE_STAND_IN_IS_NOT_ON_THE_PATH)) {
            open();
            screen = null;
        }
        tabbed = key.equals("Tab");
    }

    @Override
    public void click(int x, int y) {
        int slot = (x - 400) / 36 + (y - 200) / 36 * 9;
        boolean shift = humanShift && !has(Fault.THE_HUMANS_SHIFT_NEVER_ARRIVES);
        logged("click MarkerClient slot=" + slot + " type=" + (shift ? "SHIFT_LEFT" : "LEFT"));
    }

    @Override
    public void resizeGame(int width, int height) {
        window = new int[] {width, height};
    }

    Function<String, ModConfigFile> configs() {
        return run -> new ModConfigFile(config());
    }
}
