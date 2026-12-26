package moe.vitamin.minecraft.mcp.smoke;

import static moe.vitamin.minecraft.mcp.smoke.ActCalls.clickAt;
import static moe.vitamin.minecraft.mcp.smoke.ActCalls.clickSlot;
import static moe.vitamin.minecraft.mcp.smoke.ActCalls.command;
import static moe.vitamin.minecraft.mcp.smoke.ActCalls.waitTicks;
import static moe.vitamin.minecraft.mcp.smoke.Checks.require;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import javax.imageio.ImageIO;

final class ActHumanChecks {

    private static final int[] NORMAL = {1280, 720};
    private static final int[] SHORT = {640, 160};
    private static final int[] NARROW = {640, 480};
    private static final int[] LARGE = {1600, 900};
    private static final int[] RECIPE_BUTTON = {174, 160};
    private static final int RELEASE_TICKS = 40;

    private final ActStage stage;
    private final ActChecks checks;
    private final Hands hands;
    private final int shortestLockout;

    ActHumanChecks(ActStage stage, ActChecks checks, Hands hands, int shortestLockout) {
        this.stage = stage;
        this.checks = checks;
        this.hands = hands;
        this.shortestLockout = shortestLockout;
    }

    void slotOffTheScreen() {
        stage.open("vmcpshop", ActChecks.SHOP);
        resized(SHORT, () -> {
            MenuPicture.Area first = stage.slot(0);
            require(first.centerY() < 0, "slot 0 was meant to be above the screen, it is at y=" + first.y());
            ActAnswers.refused(stage.send(clickSlot(0, "left")),
                    ActAnswers.TARGET_MISMATCH, ActAnswers.OFF_SCREEN);
        });
    }

    void slotUnderTheRecipeBook() {
        stage.open("vmcpbench", null);
        resized(NARROW, () -> {
            pressRecipeButton();
            try {
                ActAnswers.refused(stage.send(clickSlot(1, "left")),
                        ActAnswers.TARGET_MISMATCH, ActAnswers.UNDER_THE_BOOK);
            } finally {
                pressRecipeButton();
            }
        });
    }

    private void pressRecipeButton() {
        stage.control().input(List.of(
                Map.of("type", "move", "x", RECIPE_BUTTON[0], "y", RECIPE_BUTTON[1]),
                Map.of("type", "press", "key", "key.mouse.left", "ticks", 1),
                Map.of("type", "wait", "ticks", 2)));
    }

    void downscaledPicture() {
        stage.open("vmcpshop", ActChecks.SHOP);
        resized(LARGE, () -> {
            Inspector inspector = new Inspector(stage.mcp(), stage.session());
            Inspection shot = Await.until("an annotated picture of a settled game",
                    stage.scene().patience().answers(), () -> {
                        Inspection taken = inspector.annotated();
                        return Boolean.TRUE.equals(taken.facts().get("settled")) ? taken : null;
                    });
            BufferedImage sent = read(shot);
            require(sent.getWidth() == Inspection.LONGEST_SIDE,
                    "the image sent was meant to be downscaled to " + Inspection.LONGEST_SIDE + ", it is "
                            + sent.getWidth() + " wide");
            double scale = (double) sent.getWidth() / LARGE[0];
            List<MenuPicture.Area> areas = stage.slots().stream().map(MenuPicture.Area::of)
                    .map(area -> scaled(area, scale)).toList();
            Scene.requireNone("the numbers drawn on the downscaled picture are not those of the slots",
                    MenuPicture.numbers(sent, areas));
            MenuPicture.Area buy = areas.stream().filter(area -> area.slot() == ActChecks.BUY).findFirst()
                    .orElseThrow(() -> new SmokeException("the state has no slot " + ActChecks.BUY));
            int mark = stage.log().mark();
            stage.act(clickAt(buy.centerX(), buy.centerY(), String.valueOf(shot.facts().get("file"))));
            stage.log().await(mark, "click " + stage.player() + " slot=" + ActChecks.BUY + " type=LEFT",
                    stage.scene().patience().answers());
        });
    }

    static MenuPicture.Area scaled(MenuPicture.Area area, double scale) {
        int x = (int) Math.floor(area.x() * scale);
        int y = (int) Math.floor(area.y() * scale);
        return new MenuPicture.Area(area.slot(), x, y,
                (int) Math.floor((area.x() + area.width()) * scale) - x,
                (int) Math.floor((area.y() + area.height()) * scale) - y);
    }

    private static BufferedImage read(Inspection shot) {
        require(shot.reply().images().size() == 1, "expected one image, got " + shot.reply().images().size());
        try {
            BufferedImage image = ImageIO.read(
                    new ByteArrayInputStream(shot.reply().images().getFirst().data()));
            require(image != null, "the image sent is not an image");
            return image;
        } catch (IOException e) {
            throw new SmokeException("unreadable image: " + e);
        }
    }

    private void resized(int[] size, Runnable body) {
        resize(size);
        try {
            body.run();
        } finally {
            resize(NORMAL);
        }
    }

    private void resize(int[] size) {
        hands.resizeGame(size[0], size[1]);
        Await.until("the game to draw at " + size[0] + "x" + size[1], stage.scene().patience().answers(), () -> {
            BufferedImage picture = stage.picture();
            return picture.getWidth() == size[0] && picture.getHeight() == size[1] ? true : null;
        });
    }

    void heldShift() {
        stage.open("vmcpshop", ActChecks.SHOP);
        hands.focusGame();
        hands.down("shift");
        boolean released = false;
        try {
            String shifted = humanClick(ActChecks.KEPT.get(0));
            require(shifted.endsWith("type=SHIFT_LEFT"),
                    "the Shift the human holds never reached the game, their click arrived as: " + shifted);
            int mark = stage.log().mark();
            stage.act(clickSlot(ActChecks.BUY, "left"));
            requirePlain(clicked(mark, ActChecks.BUY), "with a human holding Shift a plain click arrived as: ");
            letGoOfShiftDuringAnAction();
            released = true;
        } finally {
            if (!released) {
                hands.up("shift");
            }
        }
        requirePlain(humanClick(ActChecks.KEPT.get(0)),
                "the Shift a human let go of during an action was still down after it: ");
        checks.plainClickStaysPlain("after the human let go of Shift");
    }

    private void letGoOfShiftDuringAnAction() {
        int mark = stage.log().mark();
        Mcp.Pending acting = stage.mcp().begin(ActCalls.TOOL, ActCalls.arguments(stage.session(), List.of(
                clickSlot(ActChecks.KEPT.get(1), "left"), waitTicks(RELEASE_TICKS),
                clickSlot(ActChecks.KEPT.get(2), "left"))));
        requirePlain(clicked(mark, ActChecks.KEPT.get(1)),
                "with a human holding Shift the action's first click arrived as: ");
        hands.up("shift");
        require(!acting.done(), "the action ended before the human let go of Shift");
        Mcp.Reply reply = acting.await();
        require(!reply.error(), "client_act failed while a human let go of Shift: " + reply.text());
        requirePlain(clicked(mark, ActChecks.KEPT.get(2)),
                "after the human let go of Shift the action's click arrived as: ");
    }

    private String humanClick(int slot) {
        MenuPicture.Area area = stage.slot(slot);
        int mark = stage.log().mark();
        hands.click(area.centerX(), area.centerY());
        String line = clicked(mark, slot);
        stage.server().awaitTicks(10);
        return line;
    }

    private String clicked(int mark, int slot) {
        return stage.log().await(mark, "click " + stage.player() + " slot=" + slot + " ",
                stage.scene().patience().answers());
    }

    private static void requirePlain(String line, String otherwise) {
        require(line.endsWith("type=LEFT"), otherwise + line);
    }

    void heldWalkKey() {
        walkWhileActing(false);
        walkWhileActing(true);
    }

    private void walkWhileActing(boolean letGoDuring) {
        stage.reset();
        hands.focusGame();
        hands.tap("1");
        stage.reaches(selected(0), "the first hotbar slot could not be selected");
        double[] start = stage.walker().position();
        hands.down("w");
        boolean released = false;
        try {
            stage.walker().awaitWalkingFrom(start, "the human's W to walk the player before the action");
            Mcp.Pending acting = stage.mcp().begin(ActCalls.TOOL,
                    ActCalls.arguments(stage.session(), List.of(waitTicks(600))));
            stage.walker().standsStill("the human's W to be ignored while the tool acts");
            require(!acting.done(), "the action ended before the player was seen standing still");
            if (letGoDuring) {
                released = true;
                hands.up("w");
                stage.walker().standsStill("the player to stand still after W was let go during the action");
                require(!acting.done(), "the action ended before the human let go of W");
            }
            acting.cancel();
            awaitHumanKeys();
            if (!letGoDuring) {
                released = true;
                hands.up("w");
            }
            stage.walker().standsStill(letGoDuring
                    ? "the W a human let go of during an action not to come back after it"
                    : "the player to stop once the human let go of W");
        } finally {
            if (!released) {
                hands.up("w");
            }
        }
    }

    private void awaitHumanKeys() {
        Await.until("the cancelled action to end and take the human's keys again",
                stage.scene().patience().answers(), () -> {
                    hands.tap("2");
                    return stage.server().reaches(selected(1), Duration.ofMillis(200)) ? true : null;
                });
    }

    private String selected(int slot) {
        return "entity @a[name=" + stage.player() + ",nbt={SelectedItemSlot:" + slot + "}]";
    }

    void escapeStopsAndLocksOut() {
        stage.reset();
        hands.focusGame();
        CompletableFuture<ClientControl.Response> walking = stage.walker().walking(Walker.holder());
        hands.tap("Escape");
        long pressed = System.nanoTime();
        Walker.cancelled(walking, "after the human pressed Esc");
        stage.walker().standsStill("the player to stop after Esc");
        require(stage.scene().screen() == null,
                "the Esc that stopped the tool also reached the game: " + stage.scene().screen());
        ClientControl.Response fresh = another();
        require(ActAnswers.CANCELLED.equals(ClientControl.code(fresh.body())),
                "right after Esc a new holder was not refused: " + fresh.status() + " " + fresh.body());
        int seconds = ActAnswers.secondsLeft(fresh.body());
        require(seconds >= shortestLockout,
                "right after Esc the lockout was meant to be at least " + shortestLockout + " seconds, it is "
                        + seconds);
        Mcp.Reply reply = stage.send(waitTicks(1));
        ActAnswers.refused(reply, ActAnswers.CANCELLED, ActAnswers.PERSON);
        ActAnswers.secondsLeft(reply.text());
        Await.until("an action to be allowed again after Esc",
                Duration.ofSeconds(seconds).plus(stage.scene().patience().answers()), () -> {
                    ClientControl.Response answer = another();
                    if (answer.status() == 200) {
                        return true;
                    }
                    require(ActAnswers.CANCELLED.equals(ClientControl.code(answer.body())),
                            "while waiting out the Esc the mod answered " + answer.status() + " " + answer.body());
                    return null;
                });
        long waited = Duration.ofNanos(System.nanoTime() - pressed).toSeconds();
        require(waited >= seconds - 5, "the refusal named " + seconds + " seconds but an action worked after "
                + waited);
        stage.act(waitTicks(1));
    }

    private ClientControl.Response another() {
        return stage.walker().act(Walker.holder(), 0, List.of(Map.of("type", "wait", "ticks", 1)));
    }

    boolean cursorStaysWithoutFocus(Desktop desktop) {
        stage.reset();
        stage.server().run(List.of("setblock 0 151 2 minecraft:dirt"));
        stage.act(command("vmcpshop"));
        stage.scene().awaitScreen("the shop to open", screen -> screen != null);
        java.awt.Point start = desktop.pointer();
        java.awt.Point elsewhere = new java.awt.Point(start.x + 40, start.y + 40);
        boolean movable = moves(desktop, elsewhere);
        desktop.movePointer(start);
        desktop.cover();
        try {
            Await.until("the cover to hide the game", stage.scene().patience().answers(),
                    () -> desktop.covered() ? true : null);
            desktop.takeFocus();
            Await.until("the game to lose focus", stage.scene().patience().answers(),
                    () -> Boolean.TRUE.equals(stage.control().state().get("focused")) ? null : true);
            java.awt.Point before = desktop.pointer();
            Mcp.Pending acting = stage.mcp().begin(ActCalls.TOOL, ActCalls.arguments(stage.session(),
                    List.of(clickSlot(ActChecks.BUY, "left"), ActCalls.closeMenu(),
                            ActCalls.breakBlock(0, 151, 2, 200))));
            Await.until("the action without focus to finish", stage.scene().patience().loads(), () -> {
                requirePointer(before, desktop.pointer(), "while the tool acted without focus");
                return acting.done() ? true : null;
            });
            Mcp.Reply reply = acting.await();
            require(!reply.error(), "closing a chest and breaking a block without focus failed: " + reply.text());
            requirePointer(before, desktop.pointer(), "after the tool acted without focus");
            stage.reaches("block 0 151 2 minecraft:air", "the block was not broken without focus");
            require(!movable || moves(desktop, new java.awt.Point(before.x + 40, before.y + 40)),
                    "the cursor is trapped: it could be moved before the action and cannot be after it");
            return movable;
        } finally {
            desktop.close();
            desktop.movePointer(start);
        }
    }

    private boolean moves(Desktop desktop, java.awt.Point to) {
        desktop.movePointer(to);
        return to.equals(desktop.pointer());
    }

    private static void requirePointer(java.awt.Point expected, java.awt.Point actual, String when) {
        require(expected.equals(actual), "the real cursor moved " + when + ": from " + expected.x + ","
                + expected.y + " to " + actual.x + "," + actual.y);
    }
}
