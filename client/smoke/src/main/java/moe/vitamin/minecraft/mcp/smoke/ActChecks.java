package moe.vitamin.minecraft.mcp.smoke;

import static moe.vitamin.minecraft.mcp.smoke.ActCalls.attackEntity;
import static moe.vitamin.minecraft.mcp.smoke.ActCalls.breakBlock;
import static moe.vitamin.minecraft.mcp.smoke.ActCalls.clickAt;
import static moe.vitamin.minecraft.mcp.smoke.ActCalls.clickSlot;
import static moe.vitamin.minecraft.mcp.smoke.ActCalls.clickWidget;
import static moe.vitamin.minecraft.mcp.smoke.ActCalls.closeMenu;
import static moe.vitamin.minecraft.mcp.smoke.ActCalls.command;
import static moe.vitamin.minecraft.mcp.smoke.ActCalls.lookAt;
import static moe.vitamin.minecraft.mcp.smoke.ActCalls.pressKey;
import static moe.vitamin.minecraft.mcp.smoke.ActCalls.typeText;
import static moe.vitamin.minecraft.mcp.smoke.ActCalls.useBlock;
import static moe.vitamin.minecraft.mcp.smoke.ActCalls.useEntity;
import static moe.vitamin.minecraft.mcp.smoke.ActCalls.waitTicks;
import static moe.vitamin.minecraft.mcp.smoke.Checks.require;

import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

final class ActChecks {

    static final String SHOP = "VitaminMCP Shop";
    static final String PACKET_SHOP = "VitaminMCP Packet Shop";
    static final int BUY = 13;
    static final int MARKED = 9;
    static final List<Integer> KEPT = List.of(29, 31, 33);
    private static final int HELD_TICKS = 5;
    private static final double HELD_DISTANCE = 0.1;
    static final int REPEATS = 3;
    private static final String CONFIRM_COMMAND = "Confirm Command Execution";
    static final String LINK = "http://127.0.0.1:9/vmcp";
    private static final int[] NEWEST_CHAT_LINE = {40, 632};
    private static final String VILLAGER = "minecraft:villager";
    private static final double MARKED_SHARE = 0.3;

    private final ActStage stage;
    private final String nonce;

    ActChecks(ActStage stage, String nonce) {
        this.stage = stage;
        this.nonce = nonce;
    }

    void listed() {
        Object features = stage.control().hello().get("features");
        require(Json.array(features).contains("act"), "hello does not list act: " + Json.write(features));
        require(stage.mcp().tools().contains(ActCalls.TOOL), "the MCP server does not list " + ActCalls.TOOL);
    }

    void controlOffIsNamed() {
        stage.config().apply(false, stage.scene().client(), stage.scene().patience());
        try {
            Mcp.Reply reply = stage.send(waitTicks(1));
            require(reply.error(), "client_act ran while control is off: " + reply.text());
            require(reply.text().contains(ActAnswers.CONTROL_REASON),
                    "the refusal does not name the mod's config file: " + reply.text());
            require(!reply.text().contains(ActAnswers.READ_ONLY_REASON),
                    "the refusal blames read-only, which is off: " + reply.text());
            ClientControl.Response direct = stage.walker().act(Walker.holder(), 0,
                    List.of(Map.of("type", "wait", "ticks", 1)));
            require(ActAnswers.CONTROL_DISABLED.equals(ClientControl.code(direct.body())),
                    "the mod itself answered " + direct.status() + " " + direct.body());
        } finally {
            stage.config().apply(true, stage.scene().client(), stage.scene().patience());
        }
    }

    void readOnlyIsNamed() {
        Mcp.Reply reply = stage.send(waitTicks(1));
        require(reply.error(), "client_act ran on a read-only server: " + reply.text());
        require(reply.text().contains(ActAnswers.READ_ONLY_REASON),
                "the refusal does not name read-only: " + reply.text());
        require(!reply.text().contains(ActAnswers.CONTROL_REASON),
                "the refusal blames the mod's config, which allows control: " + reply.text());
    }

    void bothBlocksAreNamed() {
        stage.config().apply(false, stage.scene().client(), stage.scene().patience());
        try {
            Mcp.Reply reply = stage.send(waitTicks(1));
            require(reply.error(), "client_act ran while control is off and the server is read-only");
            require(reply.text().contains(ActAnswers.CONTROL_REASON)
                            && reply.text().contains(ActAnswers.READ_ONLY_REASON),
                    "the refusal does not name both blocks at once: " + reply.text());
        } finally {
            stage.config().apply(true, stage.scene().client(), stage.scene().patience());
        }
    }

    void secondCallerIsBusy() {
        stage.reset();
        String holder = Walker.holder();
        ClientControl.Response first = stage.walker().act(holder, 30_000, List.of(Map.of("type", "wait", "ticks", 1)));
        require(first.status() == 200, "the first caller was refused: " + first.status() + " " + first.body());
        try {
            Mcp.Reply reply = stage.send(waitTicks(1));
            require(reply.error(), "a second caller acted while the first holds the controls: " + reply.text());
            require(reply.text().contains(ActAnswers.BUSY), "expected busy: " + reply.text());
            require(!reply.text().contains(holder), "the refusal tells who holds the controls: " + reply.text());
        } finally {
            stage.control().release(holder);
        }
        stage.act(waitTicks(1));
    }

    void menuScenario() {
        for (int run = 1; run <= REPEATS; run++) {
            stage.reset();
            int mark = stage.log().mark();
            List<Map<String, Object>> steps = new ArrayList<>(opens("vmcpshop", SHOP));
            steps.add(Map.of("action", "assert_event", "eventType", "InventoryClickEvent",
                    "player", stage.player()));
            steps.add(Map.of("action", "screenshot"));
            Set<java.nio.file.Path> older = stage.scene().shots().all();
            List<Map<String, Object>> done;
            try {
                done = ScenarioChecks.passed(new Inspector(stage.mcp(), stage.session()).scenario(steps),
                        steps.size());
                stage.log().await(mark, "click " + stage.player() + " slot=" + BUY + " type=LEFT",
                        stage.scene().patience().answers());
                marked(Shots.read(stage.scene().shots().namedIn(String.valueOf(done.getLast().get("detail")), older)));
                stage.act(closeMenu());
                stage.scene().awaitScreen("close_menu to close the menu", screen -> screen == null);
            } catch (SmokeException e) {
                throw new SmokeException("run " + run + " of " + REPEATS + ": " + e.getMessage());
            }
        }
    }

    void packetMenuScenario() {
        for (int run = 1; run <= REPEATS; run++) {
            stage.reset();
            int mark = stage.log().mark();
            try {
                Inspector inspector = new Inspector(stage.mcp(), stage.session());
                List<Map<String, Object>> steps = opens("vmcpfake", PACKET_SHOP);
                ScenarioChecks.passed(inspector.scenario(steps), steps.size());
                stage.log().await(mark, "packet-click " + stage.player() + " slot=" + BUY + " button=0",
                        stage.scene().patience().answers());
                stage.server().awaitTicks(2);
                Set<java.nio.file.Path> older = stage.scene().shots().all();
                List<Map<String, Object>> shot =
                        ScenarioChecks.passed(inspector.scenario(List.of(Map.of("action", "screenshot"))), 1);
                marked(Shots.read(stage.scene().shots().namedIn(String.valueOf(shot.getFirst().get("detail")), older)));
                stage.act(closeMenu());
                stage.log().await(mark, "packet-close " + stage.player(), stage.scene().patience().answers());
            } catch (SmokeException e) {
                throw new SmokeException("run " + run + " of " + REPEATS + ": " + e.getMessage());
            }
        }
    }

    private List<Map<String, Object>> opens(String command, String title) {
        return List.of(
                ActCalls.inScenario(command(command)),
                Map.of("action", "client_screen_open", "title", title, "timeoutMillis", 60_000),
                ActCalls.inScenario(clickSlot(BUY, "left")));
    }

    private void marked(BufferedImage picture) {
        List<String> problems = new ArrayList<>();
        for (int number = 0; number < MARKED; number++) {
            MenuPicture.Area area = stage.slot(number);
            double share = limeShare(picture, area);
            if (share < MARKED_SHARE) {
                problems.add("slot " + number + " is only " + Math.round(share * 100) + "% lime");
            }
        }
        Scene.requireNone("the picture does not show the menu the click changed", problems);
    }

    static double limeShare(BufferedImage picture, MenuPicture.Area area) {
        int lime = 0;
        int seen = 0;
        for (int y = Math.max(0, area.y()); y < Math.min(picture.getHeight(), area.y() + area.height()); y++) {
            for (int x = Math.max(0, area.x()); x < Math.min(picture.getWidth(), area.x() + area.width()); x++) {
                int rgb = picture.getRGB(x, y);
                int red = rgb >> 16 & 255;
                int green = rgb >> 8 & 255;
                int blue = rgb & 255;
                seen++;
                lime += green > 60 && green * 10 > red * 12 && green * 10 > blue * 20 ? 1 : 0;
            }
        }
        return seen == 0 ? 0 : (double) lime / seen;
    }

    void shiftClick() {
        stage.open("vmcpshop", SHOP);
        int mark = stage.log().mark();
        stage.act(clickSlot(BUY, "shift_left"));
        stage.log().await(mark, "click " + stage.player() + " slot=" + BUY + " type=SHIFT_LEFT",
                stage.scene().patience().answers());
    }

    void clicksOfACancelledMenu() {
        stage.open("vmcpshop", SHOP);
        int mark = stage.log().mark();
        stage.act(clickSlot(KEPT.get(0), "left"), clickSlot(KEPT.get(1), "left"), clickSlot(KEPT.get(2), "left"));
        String clicked = "click " + stage.player() + " ";
        String cursor = "cursor " + stage.player() + " ";
        stage.log().await(mark, cursor + "slot=" + KEPT.get(KEPT.size() - 1), stage.scene().patience().answers());
        stage.server().awaitTicks(10);
        requireClicks(mark, clicked, KEPT.stream().map(slot -> "slot=" + slot + " type=LEFT").toList(),
                "the three clicks");
        requireClicks(mark, cursor, KEPT.stream().map(slot -> "slot=" + slot + " item=AIR").toList(),
                "the cursor at the three clicks");
        List<Long> filled = stage.slots().stream().filter(slot -> slot.get("item") != null)
                .map(ActChecks::number).toList();
        require(KEPT.stream().allMatch(slot -> filled.contains(slot.longValue())),
                "the menu no longer shows its items in slots " + KEPT + ", only in " + filled);
    }

    private void requireClicks(int mark, String start, List<String> expected, String what) {
        List<String> said = stage.log().lines(mark).stream().filter(line -> line.contains(" " + start))
                .map(line -> line.substring(line.indexOf(" " + start) + start.length() + 1).strip()).toList();
        require(expected.equals(said), what + " reached the server as " + said + ", not as " + expected);
    }

    void anvil() {
        stage.open("vmcpanvil", null);
        Await.until("the anvil to hold its item", stage.scene().patience().answers(),
                () -> stage.slots().stream().anyMatch(slot -> Long.valueOf(0).equals(number(slot))
                        && slot.get("item") != null) ? true : null);
        String name = "anvil-" + nonce;
        int mark = stage.log().mark();
        stage.act(pressKey("key.keyboard.end", 1), pressKey("key.keyboard.home", 1, "shift"), typeText(name));
        stage.log().await(mark, "anvil " + stage.player() + " name=" + name, stage.scene().patience().answers());
        stage.keepPicture("anvil");
        stage.act(clickSlot(2, "left"));
        stage.log().await(mark, "anvil-taken " + stage.player() + " name=" + name,
                stage.scene().patience().answers());
    }

    private static Long number(Map<String, Object> slot) {
        return slot.get("slot") instanceof Number number ? number.longValue() : null;
    }

    void sign() {
        stage.open("vmcpsign", null);
        int mark = stage.log().mark();
        stage.act(typeText(nonce), pressKey("key.keyboard.enter", 1), typeText("two"), closeMenu());
        stage.log().await(mark, "sign " + stage.player() + " lines=" + nonce + "|two",
                stage.scene().patience().answers());
    }

    void dialog() {
        stage.reset();
        stage.server().run(List.of("dialog show " + stage.player()
                + " {type:\"minecraft:notice\",title:\"vmcp\","
                + "inputs:[{type:\"minecraft:text\",key:\"name\",label:\"vmcp-name\"}],"
                + "action:{label:\"vmcp-confirm\","
                + "action:{type:\"minecraft:dynamic/run_command\",template:\"vmcpdialog $(name)\"}}}"));
        stage.scene().awaitScreen("the dialog to open", screen -> screen != null);
        int mark = stage.log().mark();
        stage.act(clickWidget("vmcp-name"), typeText(nonce));
        stage.keepPicture("dialog");
        stage.act(clickWidget("vmcp-confirm"));
        String said = "dialog " + stage.player() + " value=" + nonce;
        boolean asks = Await.until("the command to run or the game to ask about it",
                stage.scene().patience().answers(), () -> {
                    String screen = stage.scene().screen();
                    if (screen != null && screen.contains(CONFIRM_COMMAND)) {
                        return true;
                    }
                    return stage.log().lines(mark).stream().anyMatch(line -> line.contains(said)) ? false : null;
                });
        if (asks) {
            Mcp.Reply reply = clickEither("Run Command", "Yes");
            require(!reply.error(), "the confirmation of the command could not be clicked: " + reply.text());
        }
        stage.log().await(mark, said, stage.scene().patience().answers());
    }

    void farBlock() {
        stage.reset();
        stage.server().run(List.of("setblock 0 151 12 minecraft:stone"));
        stage.server().awaitTicks(2);
        ActAnswers.refused(stage.send(useBlock(0, 151, 12)), ActAnswers.TARGET_MISMATCH, ActAnswers.OUT_OF_REACH);
    }

    void entityBehindAWall() {
        stage.reset();
        stage.server().run(List.of("fill -1 150 2 1 152 2 minecraft:stone", villager(3)));
        stage.server().awaitTicks(2);
        ActAnswers.refused(stage.send(useEntity(0.5, 150, 3.5, VILLAGER)),
                ActAnswers.TARGET_MISMATCH, ActAnswers.BEHIND_A_WALL);
    }

    private static String villager(int z) {
        return "summon minecraft:villager 0.5 150 " + z + ".5 {NoAI:1b,Tags:[\"vmcp\"]}";
    }

    void textWithoutAScreen() {
        stage.reset();
        ActAnswers.refused(stage.send(typeText("nowhere-" + nonce)),
                ActAnswers.INPUT_IGNORED, ActAnswers.NOWHERE_TO_TYPE);
    }

    void textInAChest() {
        stage.open("vmcpshop", SHOP);
        ActAnswers.refused(stage.send(typeText("chest-" + nonce)),
                ActAnswers.INPUT_IGNORED, ActAnswers.NOWHERE_TO_TYPE);
    }

    void attackInTheSameTick() {
        stage.reset();
        ActAnswers.refused(
                stage.send(lookAt(0.5, 170, 0.6), pressKey("key.attack", 1), pressKey("key.attack", 1)),
                ActAnswers.INPUT_IGNORED, ActAnswers.ATTACK_LOCKED);
    }

    void attackThreeTicksAfterAMiss() {
        stage.reset();
        stage.server().run(List.of(villager(2)));
        stage.server().awaitTicks(2);
        int mark = stage.log().mark();
        stage.act(lookAt(0.5, 170, 0.6), pressKey("key.attack", 1), waitTicks(3),
                attackEntity(0.5, 150, 2.5, VILLAGER));
        stage.log().await(mark, "damage " + stage.player(), stage.scene().patience().answers());
    }

    void breaks() {
        stage.reset();
        stage.server().run(List.of("setblock 0 151 2 minecraft:dirt"));
        stage.server().awaitTicks(2);
        stage.act(breakBlock(0, 151, 2, 200));
        stage.reaches("block 0 151 2 minecraft:air", "break_block succeeded but the block is still there");
    }

    void protectedBlock() {
        stage.reset();
        stage.server().run(List.of("setblock 0 151 2 minecraft:sponge"));
        stage.server().awaitTicks(2);
        int mark = stage.log().mark();
        Mcp.Reply reply = stage.send(breakBlock(0, 151, 2, 200));
        stage.log().await(mark, "protected " + stage.player(), stage.scene().patience().answers());
        ActAnswers.refused(reply, ActAnswers.TARGET_MISMATCH, ActAnswers.SERVER_REFUSED);
        stage.reaches("block 0 151 2 minecraft:sponge", "the protected block is gone");
    }

    void stackMovesBetweenSlots() {
        chest();
        act(clickSlot(0, "left"));
        act(clickSlot(5, "left"));
        stage.reaches("data block 0 150 2 Items[{Slot:5b,id:\"minecraft:dirt\"}]",
                "the server did not see the stack in slot 5");
    }

    void dropWithAnItemOnTheCursor() {
        chest();
        act(clickSlot(0, "left"));
        ActAnswers.refused(stage.send(clickSlot(1, "drop")), ActAnswers.INPUT_IGNORED, ActAnswers.CURSOR_FULL);
        stage.reaches("data block 0 150 2 Items[{Slot:1b,id:\"minecraft:stone\",count:16}]",
                "the stack in slot 1 changed although the drop was refused");
    }

    private void act(Map<String, Object> action) {
        stage.act(action);
    }

    private void chest() {
        stage.reset();
        stage.server().run(List.of("setblock 0 150 2 minecraft:chest{Items:["
                + "{Slot:0b,id:\"minecraft:dirt\",count:16},{Slot:1b,id:\"minecraft:stone\",count:16}]}"));
        stage.server().awaitTicks(2);
        stage.act(useBlock(0, 150, 2));
        stage.scene().awaitScreen("the chest to open", screen -> screen != null);
    }

    void linkStaysInTheGame(LinkTrap trap, Hands hands) {
        followLink();
        ActAnswers.refused(clickEither("Open in Browser", "Yes"), ActAnswers.INPUT_IGNORED, ActAnswers.LINK);
        stage.server().awaitTicks(40);
        if (trap == null) {
            return;
        }
        require(trap.what().isEmpty(), "the link left the game: " + trap.what());
        followLink();
        hands.focusGame();
        hands.tap("Tab");
        hands.tap("Return");
        Await.until("the stand-in xdg-open to record the link a person opens, or the check above proves nothing",
                stage.scene().patience().answers(), () -> trap.what().contains(LINK) ? true : null);
        trap.forget();
    }

    private void followLink() {
        stage.reset();
        if (McVersion.hasDialogs(stage.scene().mc())) {
            stage.server().run(List.of("dialog show " + stage.player()
                    + " {type:\"minecraft:notice\",title:\"vmcp\",action:{label:\"vmcp-link\","
                    + "action:{type:\"minecraft:open_url\",url:\"" + LINK + "\"}}}"));
            stage.scene().awaitScreen("the dialog to open", screen -> screen != null);
            stage.act(clickWidget("vmcp-link"));
        } else {
            stage.server().run(List.of("tellraw " + stage.player() + " " + chatLink(stage.scene().mc())));
            stage.server().awaitTicks(2);
            stage.act(pressKey("key.chat", 1));
            stage.scene().awaitScreen("the chat to open", screen -> screen != null);
            String picture = String.valueOf(
                    Inspection.take(stage.mcp(), stage.session()).facts().get("file"));
            stage.act(clickAt(NEWEST_CHAT_LINE[0], NEWEST_CHAT_LINE[1], picture));
        }
        stage.scene().awaitScreen("the game to ask before opening the link",
                screen -> screen != null && (screen.contains("link") || screen.contains("website")));
    }

    static String chatLink(String mc) {
        Map<String, Object> link = McVersion.takesTextAsData(mc)
                ? Map.of("click_event", Map.of("action", "open_url", "url", LINK))
                : Map.of("clickEvent", Map.of("action", "open_url", "value", LINK));
        Map<String, Object> text = new TreeMap<>(link);
        text.put("text", "vmcp-link ".repeat(3));
        return Json.write(text);
    }

    private Mcp.Reply clickEither(String label, String otherwise) {
        Mcp.Reply reply = stage.send(clickWidget(label));
        return reply.error() && reply.text().contains("no button or field with the label")
                ? stage.send(clickWidget(otherwise))
                : reply;
    }

    void controlTurnedOffStops() {
        stage.reset();
        String holder = Walker.holder();
        CompletableFuture<ClientControl.Response> walking = stage.walker().walking(holder);
        try {
            stage.config().control(false);
            ClientControl.Response answer;
            try {
                answer = walking.get(stage.scene().patience().answers().toMillis(), TimeUnit.MILLISECONDS);
            } catch (TimeoutException e) {
                throw new SmokeException("the walk went on after control was turned off");
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new SmokeException("interrupted waiting for the walk to stop");
            } catch (ExecutionException e) {
                throw new SmokeException("the walk failed: " + e.getCause());
            }
            require(ActAnswers.CONTROL_DISABLED.equals(ClientControl.code(answer.body())),
                    "after control was turned off the action answered " + answer.status() + " " + answer.body());
            stage.walker().standsStill("the player to stop after control was turned off");
        } finally {
            stage.control().release(holder);
            stage.config().apply(true, stage.scene().client(), stage.scene().patience());
        }
        stage.act(waitTicks(1));
    }

    void deleteStops() {
        stage.reset();
        String holder = Walker.holder();
        CompletableFuture<ClientControl.Response> walking = stage.walker().walking(holder);
        stage.control().release(holder);
        Walker.cancelled(walking, "after DELETE /v1/act");
        stage.walker().standsStill("the player to stop after DELETE /v1/act");
        ClientControl.Response again = stage.walker().act(holder, 0, List.of(Map.of("type", "wait", "ticks", 1)));
        require(ActAnswers.CANCELLED.equals(ClientControl.code(again.body())),
                "a holder that was ended acted again: " + again.status() + " " + again.body());
    }

    void cancelledCallStops() {
        stage.reset();
        double[] start = stage.walker().position();
        Mcp.Pending acting = stage.mcp().begin(ActCalls.TOOL,
                ActCalls.arguments(stage.session(), List.of(pressKey("key.forward", Walker.LONG_PRESS))));
        stage.walker().awaitWalkingFrom(start, "client_act to walk the player");
        acting.cancel();
        stage.walker().standsStill("the player to stop after the tool call was cancelled");
        stage.act(waitTicks(1));
    }

    void rightClick() {
        stage.reset();
        stage.server().run(List.of("setblock 0 150 2 minecraft:lever[face=floor]"));
        stage.server().awaitTicks(2);
        stage.act(useBlock(0, 150, 2));
        stage.reaches("block 0 150 2 minecraft:lever[powered=true]", "use_block did not flip the lever");
    }

    void scroll() {
        stage.reset();
        String player = "entity @a[name=" + stage.player() + ",nbt={SelectedItemSlot:";
        stage.control().input(List.of(Map.of("type", "press", "key", "key.keyboard.2", "ticks", 1)));
        stage.reaches(player + "1}]", "the second hotbar slot could not be selected");
        stage.control().input(List.of(Map.of("type", "press", "key", "key.keyboard.1", "ticks", 1)));
        stage.reaches(player + "0}]", "the first hotbar slot could not be selected");
        stage.act(ActCalls.scroll(-1));
        stage.reaches(player + "1}]", "scrolling down did not select the second hotbar slot");
    }

    void look() {
        stage.reset();
        stage.act(lookAt(10.5, 151.62, 0.5));
        stage.reaches("entity @a[name=" + stage.player() + ",y_rotation=-91..-89]",
                "look_at did not turn the player east on the server");
    }

    void failureLeavesNoKeyDown() {
        stage.reset();
        double[] start = stage.walker().position();
        ClientControl.Response answer = stage.walker().act(Walker.holder(), 0, List.of(
                ActStage.down("key.forward"), ActStage.down("key.sneak"), ActStage.down("key.attack"),
                Map.of("type", "wait", "ticks", HELD_TICKS),
                Map.of("type", "text", "text", "nowhere")));
        require(ActAnswers.INPUT_IGNORED.equals(ClientControl.code(answer.body())),
                "the request was meant to fail at its text step: " + answer.status() + " " + answer.body());
        stage.walker().standsStill("the player to stop, with the walk key released after the failure");
        stage.walker().requireMovedFrom(start, HELD_DISTANCE,
                "the player did not walk before the failing step, so no key is known to have been held");
        stage.server().run(List.of("tp " + stage.player() + " 0.5 150 0.5 0 0",
                "setblock 0 151 2 minecraft:air", "setblock 0 151 2 minecraft:dirt"));
        stage.server().awaitTicks(40);
        stage.reaches("block 0 151 2 minecraft:dirt", "the attack key stayed down: the block broke");
        plainClickStaysPlain("after a failed action");
    }

    void plainClickStaysPlain(String when) {
        stage.open("vmcpshop", SHOP);
        int mark = stage.log().mark();
        stage.act(clickSlot(BUY, "left"));
        String line = stage.log().await(mark, "click " + stage.player() + " slot=" + BUY,
                stage.scene().patience().answers());
        require(line.endsWith("type=LEFT"), when + " a plain click reached the server as: " + line);
    }
}
