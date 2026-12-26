package moe.vitamin.minecraft.mcp.smoke;

import static moe.vitamin.minecraft.mcp.smoke.Checks.require;
import static moe.vitamin.minecraft.mcp.smoke.Scene.requireEqual;
import static moe.vitamin.minecraft.mcp.smoke.Scene.requireNone;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import javax.imageio.ImageIO;
import moe.vitamin.minecraft.mcp.smoke.MenuPicture.Area;

final class MenuChecks {

    static final int PLAYER_SLOTS = 36;

    private static final int FRAMES = 5;
    private static final int[] OUTSIDE = {4, 4};
    private static final Pattern COLOUR = Pattern.compile("§.");
    private static final Map<String, Integer> CARRIED = Map.of(
            "hotbar.0 with minecraft:stone 5", 0,
            "hotbar.8 with minecraft:torch 7", 8,
            "inventory.0 with minecraft:apple 2", 9,
            "inventory.26 with minecraft:bread 3", 35);

    private final Scene scene;
    private final MenuPlan plan;
    private final String title;

    MenuChecks(Scene scene, MenuPlan plan, String title) {
        this.scene = scene;
        this.plan = plan;
        this.title = title;
    }

    List<Map<String, Object>> opensAndReads() {
        return List.of(
                Map.of("action", "console", "command", command()),
                Map.of("action", "client_screen_open", "title", title, "timeoutMillis", 60_000),
                Map.of("action", "screenshot"),
                Map.of("action", "assert_inventory", "player", scene.player(), "title", title,
                        "size", plan.size(), "slots", plan.assertedSlots()));
    }

    void runsWithoutBots() {
        Set<Path> older = scene.shots().all();
        List<Map<String, Object>> steps = ScenarioChecks.passed(scene.inspector().scenario(opensAndReads()), 4);
        String console = String.valueOf(steps.getFirst().get("detail"));
        require(console.contains("dispatched=true"), "the menu command was not dispatched: " + console);
        shows(String.valueOf(steps.get(2).get("detail")), older);
    }

    void shows(String detail, Set<Path> older) {
        String open = scene.screen();
        require(open != null && open.contains(title), "the game shows the screen " + open + ", expected " + title);
        BufferedImage picture = Shots.read(scene.shots().namedIn(detail, older));
        requireNone("the picture does not show the menu", MenuPicture.frames(picture, areas(slots())));
    }

    void open() {
        String open = scene.screen();
        if (open == null || !open.contains(title)) {
            scene.server().run(List.of(command()));
            scene.awaitScreen("the menu '" + title + "' to open", screen -> screen != null && screen.contains(title));
        }
    }

    void close() {
        if (scene.screen() != null) {
            scene.client().control().input(List.of(Map.of("type", "press", "key", "key.keyboard.escape", "ticks", 1)));
            scene.awaitScreen("the menu to close", Objects::isNull);
        }
    }

    void itemsMatch() {
        String player = scene.player();
        List<String> commands = new ArrayList<>(List.of("clear " + player));
        new TreeSet<>(CARRIED.keySet()).forEach(
                item -> commands.add("item replace entity " + player + " " + item));
        scene.server().run(commands);
        open();
        List<Map<String, Object>> slots = slots();
        compare("menu", slots, plan.items().stream().map(MenuPlan.Item::slot).collect(Collectors.toSet()));
        compare("player", slots, Set.copyOf(CARRIED.values()));
    }

    private void compare(String inventory, List<Map<String, Object>> slots, Set<Integer> occupied) {
        Map<Integer, Map<String, Object>> onServer = new TreeMap<>();
        Map<String, Object> answer = scene.inspector().onServer(
                Map.of("kind", "inventory", "target", scene.player(), "which", inventory));
        for (Object item : Json.array(answer.get("items"))) {
            onServer.put(number(Json.object(item), "slot"), Json.object(item));
        }
        requireEqual("the occupied slots of the server's " + inventory,
                List.copyOf(new TreeSet<>(occupied)), List.copyOf(onServer.keySet()));
        List<String> problems = new ArrayList<>();
        for (Map<String, Object> slot : slots) {
            if (!inventory.equals(slot.get("inventory"))) {
                continue;
            }
            int index = number(slot, "index");
            Map<String, Object> there = onServer.remove(index);
            Map<String, Object> here = slot.get("item") == null ? null : Json.object(slot.get("item"));
            if ((there == null) != (here == null)) {
                problems.add(inventory + " " + index + ": the server holds " + Json.write(there)
                        + ", the client " + Json.write(here));
            } else if (there != null) {
                differences(there, here).forEach(problem -> problems.add(inventory + " " + index + ": " + problem));
            }
        }
        onServer.forEach((index, item) -> problems.add(
                inventory + " " + index + " is not among the client's slots: " + Json.write(item)));
        requireNone("the client's items are not the server's", problems);
    }

    private static List<String> differences(Map<String, Object> there, Map<String, Object> here) {
        List<String> problems = new ArrayList<>();
        String id = "minecraft:" + String.valueOf(there.get("material")).toLowerCase(Locale.ROOT);
        if (!id.equals(here.get("id"))) {
            problems.add("the server holds " + id + ", the client " + here.get("id"));
        }
        if (!Objects.equals(there.get("amount"), here.get("count"))) {
            problems.add("the server holds " + there.get("amount") + " of them, the client " + here.get("count"));
        }
        List<Object> tooltip = Json.array(here.get("tooltip"));
        if (there.get("displayName") != null) {
            List<Object> expected = new ArrayList<>(List.of(plain(there.get("displayName"))));
            Json.array(there.get("lore")).forEach(line -> expected.add(plain(line)));
            if (!expected.getFirst().equals(here.get("name"))) {
                problems.add("the server names it " + expected.getFirst() + ", the client " + here.get("name"));
            }
            if (tooltip.size() < expected.size() || !tooltip.subList(0, expected.size()).equals(expected)) {
                problems.add("the server describes it as " + expected + ", the client " + tooltip);
            }
        } else if (tooltip.isEmpty() || !tooltip.getFirst().equals(here.get("name"))) {
            problems.add("the client names it " + here.get("name") + " but its tooltip is " + tooltip);
        }
        return problems;
    }

    void cursorFindsEverySlot() {
        open();
        List<Map<String, Object>> slots = slots();
        List<String> problems = new ArrayList<>();
        for (Area area : areas(slots)) {
            Long hovered = hovered(area.centerX(), area.centerY(), (long) area.slot());
            if (hovered == null || hovered != area.slot()) {
                problems.add("at the centre of slot " + area.slot() + " (" + area.centerX() + "," + area.centerY()
                        + ") the game points at " + hovered);
            }
        }
        Long nothing = hovered(OUTSIDE[0], OUTSIDE[1], null);
        if (nothing != null) {
            problems.add("away from the menu the game points at slot " + nothing);
        }
        requireNone("the slot numbers are not where the game has them", problems);
    }

    private Long hovered(int x, int y, Long expected) {
        ClientControl control = scene.client().control();
        control.input(List.of(Map.of("type", "move", "x", x, "y", y)));
        long moved = frame(control.state());
        return Await.until("the game to draw " + FRAMES + " frames with the cursor at " + x + "," + y,
                scene.patience().draws(), () -> {
                    scene.alive();
                    Map<String, Object> state = control.state();
                    require(state.containsKey("hoveredSlot"), "/harness/state has no hoveredSlot: " + state.keySet());
                    Long slot = state.get("hoveredSlot") instanceof Number number ? number.longValue() : null;
                    return Objects.equals(slot, expected) || frame(state) >= moved + FRAMES
                            ? Optional.ofNullable(slot)
                            : null;
                }).orElse(null);
    }

    void annotationsMatch(Path extra) throws IOException {
        open();
        hovered(OUTSIDE[0], OUTSIDE[1], null);
        Inspection annotated = Await.until("an annotated picture of a settled game", scene.patience().answers(), () -> {
            Inspection taken = scene.inspector().annotated();
            return Boolean.TRUE.equals(taken.facts().get("settled")) ? taken : null;
        });
        annotated.copyTo(extra.resolve("menu.png"));
        List<Area> areas = areas(slots());
        require(annotated.facts().get("slots") != null,
                "annotate=slots answered without 'slots': " + annotated.facts().keySet());
        requireEqual("the annotated slots against the state", byNumber(areas),
                byNumber(Json.array(annotated.facts().get("slots")).stream().map(Area::of).toList()));
        BufferedImage original = Shots.read(extra.resolve("menu.png"));
        requireNone("the original does not have the slots where they are said to be",
                MenuPicture.frames(original, areas));
        require(annotated.reply().images().size() == 1,
                "expected one image, got " + annotated.reply().images().size());
        BufferedImage sent = ImageIO.read(new ByteArrayInputStream(annotated.reply().images().getFirst().data()));
        require(sent != null, "the image sent is not an image");
        requireNone("the numbers are not drawn on the slots", MenuPicture.marks(original, sent, areas));
    }

    private static Map<String, Object> byNumber(List<Area> areas) {
        Map<String, Object> numbered = new LinkedHashMap<>();
        areas.stream().sorted((one, other) -> Integer.compare(one.slot(), other.slot())).forEach(area ->
                numbered.put(Integer.toString(area.slot()),
                        List.of(area.x(), area.y(), area.width(), area.height())));
        return numbered;
    }

    private static List<Area> areas(List<Map<String, Object>> slots) {
        return slots.stream().map(Area::of).toList();
    }

    private List<Map<String, Object>> slots() {
        Map<String, Object> state = scene.state();
        require(state.get("screen") != null, "the state has no screen while the menu is open");
        Map<String, Object> screen = Json.object(state.get("screen"));
        requireEqual("the menu's title in the state", title, screen.get("title"));
        requireEqual("the menu's 'container' in the state", true, screen.get("container"));
        requireEqual("the menu's 'truncated' in the state", false, screen.get("truncated"));
        List<Map<String, Object>> slots = Json.array(screen.get("slots")).stream().map(Json::object).toList();
        requireEqual("the slot numbers", IntStream.range(0, plan.size() + PLAYER_SLOTS).boxed().toList(),
                slots.stream().map(slot -> number(slot, "slot")).sorted().toList());
        requireEqual("the menu's slot indices", IntStream.range(0, plan.size()).boxed().toList(),
                indices(slots, "menu"));
        requireEqual("the player's slot indices", IntStream.range(0, PLAYER_SLOTS).boxed().toList(),
                indices(slots, "player"));
        return slots;
    }

    private static List<Integer> indices(List<Map<String, Object>> slots, String inventory) {
        return slots.stream()
                .filter(slot -> inventory.equals(slot.get("inventory")))
                .map(slot -> number(slot, "index"))
                .sorted()
                .toList();
    }

    private String command() {
        return "vmcpgui " + scene.player() + " " + title;
    }

    private static int number(Map<String, Object> value, String name) {
        require(value.get(name) instanceof Number, "no number '" + name + "' in " + Json.write(value));
        return ((Number) value.get(name)).intValue();
    }

    private static long frame(Map<String, Object> state) {
        return ((Number) state.get("frame")).longValue();
    }

    private static String plain(Object text) {
        return COLOUR.matcher(String.valueOf(text)).replaceAll("");
    }
}
