package moe.vitamin.minecraft.mcp.client.game;

import com.mojang.blaze3d.platform.Window;
import java.net.URI;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import java.util.function.IntPredicate;
import java.util.function.LongSupplier;
import java.util.stream.IntStream;
import moe.vitamin.minecraft.mcp.client.capture.Conditions;
import moe.vitamin.minecraft.mcp.client.control.Refusal;
import moe.vitamin.minecraft.mcp.client.input.Hands;
import moe.vitamin.minecraft.mcp.client.input.Modifiers;
import moe.vitamin.minecraft.mcp.client.input.Scale;
import moe.vitamin.minecraft.mcp.client.input.TextField;
import moe.vitamin.minecraft.mcp.client.mixin.ClickLockAccessor;
import moe.vitamin.minecraft.mcp.client.mixin.ContainerScreenAccessor;
import moe.vitamin.minecraft.mcp.client.mixin.KeyboardHandlerInvoker;
import moe.vitamin.minecraft.mcp.contract.client.ActExpect;
import moe.vitamin.minecraft.mcp.contract.client.ActTarget;
import moe.vitamin.minecraft.mcp.contract.client.ClientError;
import moe.vitamin.minecraft.mcp.contract.client.ClientPhase;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.CreativeModeInventoryScreen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.phys.Vec3;
import org.lwjgl.glfw.GLFW;

public final class GameHands implements Hands {

    private static final String LEFT_CLICK = "key.mouse.left";
    private static final String RIGHT_CLICK = "key.mouse.right";
    private static final double CLOSE_ENOUGH = 1.0E-6;

    static final long LABEL_NANOS = 200_000_000;

    private final GameInput input = new GameInput();
    private final ToggleKeys toggles = new ToggleKeys();
    private final IntPredicate humanHolds;
    private final IntConsumer heldByHuman;
    private final LongSupplier nanos;
    private final Consumer<String> commands;

    private volatile boolean taken;
    private volatile String opening;
    private String owner;
    private String clipboard = "";
    private long frames;
    private double cursorX;
    private double cursorY;
    private Screen aimedOn;
    private Pointing.Widget widget;
    private long labelNanos;
    private String puttingDown;
    private ClientLevel world;
    private BlockPos watched;
    private boolean brokeWatched;

    public GameHands(
            IntPredicate humanHolds, IntConsumer heldByHuman, LongSupplier nanos, Consumer<String> commands) {
        this.humanHolds = humanHolds;
        this.heldByHuman = heldByHuman;
        this.nanos = nanos;
        this.commands = commands;
    }

    public static boolean heldInWindow(int button) {
        return GLFW.glfwGetMouseButton(GameWindow.handle(), button) == GLFW.GLFW_PRESS;
    }

    public static boolean anyHeldInWindow() {
        return IntStream.rangeClosed(0, GLFW.GLFW_MOUSE_BUTTON_LAST).anyMatch(GameHands::heldInWindow);
    }

    public void frameDrawn() {
        frames++;
    }

    public void blockBroken(BlockPos position) {
        brokeWatched |= position.equals(watched);
    }

    public boolean taken() {
        return taken;
    }

    public boolean dispatching() {
        return input.dispatching();
    }

    public boolean holds(int keyCode) {
        return input.holds(keyCode);
    }

    public String clipboard() {
        return clipboard;
    }

    public void copy(String text) {
        clipboard = text;
    }

    public boolean refusesToOpen(URI address) {
        if (!taken) {
            return false;
        }
        opening = "file".equalsIgnoreCase(address.getScheme()) ? "a file or folder" : "a link";
        return true;
    }

    @Override
    public boolean ready() {
        LocalPlayer player = Minecraft.getInstance().player;
        return player != null && JoinedWorld.loaded(player);
    }

    @Override
    public void take(String holder) {
        Minecraft minecraft = Minecraft.getInstance();
        opening = null;
        labelNanos = 0;
        taken = true;
        ((KeyboardHandlerInvoker) minecraft.keyboardHandler).vitaminmcp$crashKeyHeldSince(-1);
        if (!holder.equals(owner)) {
            owner = holder;
            clipboard = "";
        }
        toggles.save(minecraft.options.keyMappings);
        KeyMapping.releaseAll();
        for (int button = GLFW.GLFW_MOUSE_BUTTON_1; button <= GLFW.GLFW_MOUSE_BUTTON_LAST; button++) {
            if (humanHolds.test(button)) {
                heldByHuman.accept(button);
                input.button(button, false, 0);
            }
        }
        if (minecraft.screen == null && minecraft.player != null && !minecraft.mouseHandler.isMouseGrabbed()) {
            minecraft.mouseHandler.grabMouse();
        }
    }

    @Override
    public void giveBack() {
        Minecraft minecraft = Minecraft.getInstance();
        taken = false;
        minecraft.mouseHandler.setIgnoreFirstMove();
        if (minecraft.screen == null) {
            KeyMapping.setAll();
        }
        toggles.restore(minecraft.options.keyMappings);
    }

    @Override
    public void requireKnown(String name) {
        if (action(name) == null && !GameInput.knows(name)) {
            throw Refusal.badRequest("There is no key or action \"" + name
                    + "\". Use names such as key.keyboard.e, key.mouse.left or key.attack.");
        }
    }

    @Override
    public String key(String name) {
        KeyMapping action = action(name);
        if (action == null) {
            return name;
        }
        if (action.isUnbound()) {
            return null;
        }
        if (!GameInput.knows(action.saveString())) {
            throw ignored(name + " is bound to a key that this mod cannot press. Ask the person at the game to bind "
                    + "it to another one.");
        }
        return action.saveString();
    }

    private static KeyMapping action(String name) {
        for (KeyMapping mapping : Minecraft.getInstance().options.keyMappings) {
            if (mapping.getName().equals(name)) {
                return mapping;
            }
        }
        return null;
    }

    @Override
    public String modifier(String name) {
        return name.equals("control") ? GameRules.controlKey() : Modifiers.keyFor(name);
    }

    @Override
    public void key(String key, boolean down, int modifiers) {
        input.key(key, down, modifiers);
    }

    @Override
    public void type(int codePoint, int modifiers) {
        input.character(codePoint, modifiers);
    }

    @Override
    public void scroll(double amount) {
        input.scroll(amount);
    }

    @Override
    public void command(String command) {
        commands.accept(command);
    }

    @Override
    public void requireInput() {
        if (Minecraft.getInstance().getOverlay() != null) {
            throw ignored("The game is loading resources and takes no input until that is done. "
                    + "Wait for settled, then try again.");
        }
    }

    @Override
    public void requireNothingOpened() {
        if (opening != null) {
            throw ignored("The game tried to open " + opening + " outside the game, and nothing may do that while "
                    + "these steps run. It was not opened.");
        }
    }

    @Override
    public void requirePress(String name, String key, ActExpect expect) {
        Minecraft minecraft = Minecraft.getInstance();
        world = minecraft.level;
        if (GameInput.mouse(key)) {
            aimedOn = minecraft.screen;
            puttingDown = putsDown(minecraft.screen, key) ? key : null;
        }
        if (minecraft.screen != null || minecraft.player == null) {
            return;
        }
        List<KeyMapping> routes = KeyRoutes.of(key);
        KeyMapping action = action(name);
        if (action != null && !routes.contains(action)) {
            throw shared(name, routes.isEmpty() ? "another action"
                    : String.join(" and ", routes.stream().map(KeyMapping::getName).toList()));
        }
        if (routes.contains(minecraft.options.keyAttack)) {
            requireAttack(minecraft, expect);
        }
        if (routes.contains(minecraft.options.keyUse)) {
            if (minecraft.gameMode.isDestroying()) {
                throw ignored("The player is still breaking a block, and the game ignores a use until one tick after "
                        + "the attack is released. Wait 1 tick first.");
            }
            requireFreeHands(minecraft.player);
        }
    }

    private static boolean putsDown(Screen screen, String key) {
        return (key.equals(LEFT_CLICK) || key.equals(RIGHT_CLICK))
                && screen instanceof AbstractContainerScreen<?> container
                && !container.getMenu().getCarried().isEmpty()
                && Pointing.over(container, guiX(), guiY()) == null;
    }

    @Override
    public void requireRelease(String key) {
        if (!key.equals(puttingDown)) {
            return;
        }
        puttingDown = null;
        requireInput();
        Screen screen = Minecraft.getInstance().screen;
        if (screen != aimedOn) {
            throw Crosshair.mismatch((screen == null ? "The screen closed"
                    : "The screen \"" + Pointing.title(screen) + "\" opened")
                    + " before the item on the cursor was put down.");
        }
        if (container().getMenu().getCarried().isEmpty()) {
            throw Crosshair.mismatch("The item left the cursor before it was put down. This click was not sent and may "
                    + "be made again.");
        }
    }

    private static void requireAttack(Minecraft minecraft, ActExpect expect) {
        requireFreeHands(minecraft.player);
        if (((ClickLockAccessor) minecraft).vitaminmcp$missTime() > 0) {
            throw ignored("The game ignores attacks right now, after a swing at nothing or a screen that just closed. "
                    + "Wait 1 tick with the attack released first.");
        }
        if (!minecraft.mouseHandler.isMouseGrabbed()) {
            throw ignored("The game does not hold the mouse, so it ignores attacks.");
        }
        CrosshairPick.now();
        String refused = GameRules.attackRefusedByItem(minecraft, expect);
        if (refused != null) {
            throw ignored(refused);
        }
    }

    private static void requireFreeHands(LocalPlayer player) {
        if (player.isUsingItem()) {
            throw ignored("The player is still using an item, and the game ignores attacks and uses until it is done.");
        }
        if (player.isHandsBusy()) {
            throw ignored("The player is rowing a boat, and the game ignores attacks and uses while it does.");
        }
    }

    @Override
    public void requireTarget(ActExpect expect, String looked) {
        Screen screen = Minecraft.getInstance().screen;
        if (expect.screen() != null || expect.screenOpen() != null) {
            requireScreen(expect, screen);
            return;
        }
        String wanted = expect.block() != null ? "block " + expect.block()
                : "entity " + (looked == null ? expect.entity() : looked);
        if (screen != null) {
            throw Crosshair.mismatch("Expected " + wanted + ", but the screen \"" + Pointing.title(screen)
                    + "\" is open and takes the input.");
        }
        if (ActExpect.LOOKED.equals(expect.entity()) && looked == null) {
            throw Refusal.badRequest("expect.entity " + ActExpect.LOOKED + " needs a look_entity step before it.");
        }
        if (Minecraft.getInstance().level == null || Minecraft.getInstance().player == null) {
            throw Crosshair.mismatch("Expected " + wanted + ", but the player is not in a world.");
        }
        Crosshair.require(expect, ActExpect.LOOKED.equals(expect.entity()) ? looked : expect.entity());
    }

    private static void requireScreen(ActExpect expect, Screen screen) {
        String now = screen == null ? "no screen is open" : "the screen \"" + Pointing.title(screen) + "\" is open";
        if (Boolean.FALSE.equals(expect.screenOpen())) {
            if (screen != null) {
                throw Crosshair.mismatch("Expected no screen, but " + now + ".");
            }
            return;
        }
        boolean open = Conditions.screenOpen(
                ScreenReader.title(screen),
                GameWindow.loadingTerrain(screen), ClientPhase.PLAY, expect.screen()).waitingFor().isEmpty();
        if (!open) {
            throw Crosshair.mismatch("Expected " + (expect.screen() == null ? "a screen"
                    : "a screen with \"" + expect.screen() + "\" in its title") + ", but " + now + ".");
        }
    }

    @Override
    public ActTarget pointed() {
        Screen screen = Minecraft.getInstance().screen;
        return screen == null ? Crosshair.now() : Pointing.at(screen, guiX(), guiY());
    }

    @Override
    public ActTarget crosshair() {
        return Crosshair.now();
    }

    @Override
    public long framesDrawn() {
        return frames;
    }

    @Override
    public Object screen() {
        return Minecraft.getInstance().screen;
    }

    @Override
    public String screenTitle() {
        Screen screen = Minecraft.getInstance().screen;
        return screen == null ? null : Pointing.title(screen);
    }

    @Override
    public void move(double x, double y, Integer width, Integer height) {
        Minecraft minecraft = Minecraft.getInstance();
        Window window = minecraft.getWindow();
        requireScreen("Without a screen the game turns a mouse move into a turn of the player's head. "
                + "Use look, look_block or look_entity.");
        if (width != null && (width != window.getWidth() || height != window.getHeight())) {
            throw Crosshair.mismatch("The coordinates come from a picture of " + width + "x" + height
                    + ", but the game draws " + window.getWidth() + "x" + window.getHeight()
                    + " now. Take a new screenshot.");
        }
        point(Scale.convert(x, window.getWidth(), window.getScreenWidth()),
                Scale.convert(y, window.getHeight(), window.getScreenHeight()));
    }

    private Screen requireScreen(String otherwise) {
        Screen screen = Minecraft.getInstance().screen;
        if (screen == null) {
            throw Crosshair.mismatch("No screen is open. " + otherwise);
        }
        return screen;
    }

    private void pointGui(double x, double y) {
        Window window = Minecraft.getInstance().getWindow();
        point(Scale.convert(x, window.getGuiScaledWidth(), window.getScreenWidth()),
                Scale.convert(y, window.getGuiScaledHeight(), window.getScreenHeight()));
    }

    private void point(double x, double y) {
        cursorX = x;
        cursorY = y;
        aimedOn = Minecraft.getInstance().screen;
        input.cursor(x, y);
    }

    private static double guiX() {
        Minecraft minecraft = Minecraft.getInstance();
        return Scale.convert(minecraft.mouseHandler.xpos(),
                minecraft.getWindow().getScreenWidth(), minecraft.getWindow().getGuiScaledWidth());
    }

    private static double guiY() {
        Minecraft minecraft = Minecraft.getInstance();
        return Scale.convert(minecraft.mouseHandler.ypos(),
                minecraft.getWindow().getScreenHeight(), minecraft.getWindow().getGuiScaledHeight());
    }

    @Override
    public void requireMoved() {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.screen != aimedOn) {
            throw Crosshair.mismatch(minecraft.screen == null
                    ? "The screen closed while the cursor moved."
                    : "The screen \"" + Pointing.title(minecraft.screen) + "\" opened while the cursor moved.");
        }
        if (Math.abs(minecraft.mouseHandler.xpos() - cursorX) > CLOSE_ENOUGH
                || Math.abs(minecraft.mouseHandler.ypos() - cursorY) > CLOSE_ENOUGH) {
            throw Crosshair.mismatch("The cursor did not stay where it was moved to.");
        }
    }

    private static AbstractContainerScreen<?> container() {
        Screen screen = Minecraft.getInstance().screen;
        if (screen instanceof AbstractContainerScreen<?> container) {
            return container;
        }
        throw Crosshair.mismatch(screen == null ? "No screen is open, so there are no slots."
                : "The screen \"" + Pointing.title(screen) + "\" has no slots.");
    }

    private static Slot slot(AbstractContainerScreen<?> container, int number) {
        List<Slot> slots = container.getMenu().slots;
        if (number >= slots.size()) {
            throw Crosshair.mismatch("There is no slot " + number + ". The screen \"" + Pointing.title(container)
                    + "\" has " + slots.size() + ", counted from 0.");
        }
        return slots.get(number);
    }

    @Override
    public void pointAtSlot(int number) {
        AbstractContainerScreen<?> container = container();
        Slot slot = slot(container, number);
        ContainerScreenAccessor corner = (ContainerScreenAccessor) container;
        double x = corner.vitaminmcp$left() + slot.x + ScreenReader.SLOT_SIZE / 2.0;
        double y = corner.vitaminmcp$top() + slot.y + ScreenReader.SLOT_SIZE / 2.0;
        if (!slot.isActive() || x < 0 || y < 0 || x >= container.width || y >= container.height) {
            throw Crosshair.mismatch("Slot " + number + " is not shown on the screen \"" + Pointing.title(container)
                    + "\" now.");
        }
        pointGui(x, y);
    }

    @Override
    public void requireSlot(int number, String name, String key) {
        requireMoved();
        AbstractContainerScreen<?> container = container();
        Slot slot = slot(container, number);
        Integer hovered = ScreenReader.hoveredSlot(container);
        boolean pointed = hovered != null && hovered == number;
        String over = Pointing.over(container, guiX(), guiY());
        if (over != null && (!pointed || GameInput.mouse(key))) {
            throw Crosshair.mismatch(
                    "Slot " + number + " is covered by " + over + ", which takes the click first.");
        }
        if (!pointed) {
            throw Crosshair.mismatch("The cursor is on slot " + number + ", but the game points at "
                    + (hovered == null ? "no slot" : "slot " + hovered) + " there.");
        }
        Minecraft minecraft = Minecraft.getInstance();
        boolean carrying = !container.getMenu().getCarried().isEmpty();
        boolean clones = bound(minecraft.options.keyPickItem, key) && minecraft.player.hasInfiniteMaterials();
        boolean drops = bound(minecraft.options.keyDrop, key);
        boolean swaps = bound(minecraft.options.keySwapOffhand, key)
                || List.of(minecraft.options.keyHotbarSlots).stream().anyMatch(hotbar -> bound(hotbar, key));
        if (GameInput.mouse(key)) {
            boolean plain = key.equals(LEFT_CLICK) || key.equals(RIGHT_CLICK);
            if (plain ? !name.equals(key) : !swaps && !clones) {
                throw ignored("The game does nothing with " + key + " on a slot"
                        + (name.equals(key) ? "." : " for " + name + ". Ask the person at the game to bind it "
                                + "to a keyboard key."));
            }
            if (!swaps && minecraft.options.touchscreen().get()) {
                throw ignored("Touchscreen mode is on in the game's mouse settings, and the game then ignores a click "
                        + "that stays on one slot. Ask the person at the game to turn it off.");
            }
            puttingDown = plain && carrying ? key : null;
        } else if (TextFields.receiving(container) != null) {
            throw ignored("A text field takes the keys now, so " + name + " would not reach the slot.");
        } else if (bound(minecraft.options.keyInventory, key)) {
            throw ignored(name + " shares its key with the inventory key, which closes the screen instead.");
        } else if (name.equals(minecraft.options.keyDrop.getName()) && bound(minecraft.options.keyPickItem, key)) {
            throw shared(name, minecraft.options.keyPickItem.getName());
        } else if (drops && !slot.hasItem()) {
            throw ignored("Slot " + number + " is empty, so there is nothing to drop.");
        }
        if (carrying && (swaps || clones || drops && !(container instanceof CreativeModeInventoryScreen))) {
            throw ignored("The cursor holds an item, and until it is put down the game ignores " + name
                    + " on a slot.");
        }
    }

    private static Refusal shared(String name, String other) {
        return ignored(name + " shares its key with " + other + ", and the game gives the key to that one. "
                + "Ask the person at the game to change one of them in the controls.");
    }

    private static boolean bound(KeyMapping mapping, String key) {
        return mapping.saveString().equals(key);
    }

    @Override
    public boolean clickedJustNow(String key) {
        return input.justClicked(key);
    }

    @Override
    public boolean clickedJustNow(int number, String key) {
        AbstractContainerScreen<?> container = container();
        boolean again = GameInput.mouse(key) && input.justClicked(key)
                && ((ContainerScreenAccessor) container).vitaminmcp$lastClickSlot() == slot(container, number);
        if (!again && GameInput.mouse(key)) {
            ((ContainerScreenAccessor) container).vitaminmcp$forgetClick(null);
        }
        return again;
    }

    @Override
    public void requireSlotClicked(int number, String key) {
        if (GameInput.mouse(key) && Minecraft.getInstance().screen == aimedOn
                && ((ContainerScreenAccessor) aimedOn).vitaminmcp$lastClickSlot() != slot(container(), number)) {
            throw Crosshair.mismatch("Something else on the screen \"" + Pointing.title(aimedOn)
                    + "\" took the click on slot " + number + ".");
        }
    }

    @Override
    public void pointAtWidget(String label, Integer index) {
        Screen screen = requireScreen("There is nothing with a label to click.");
        long started = nanos.getAsLong() - labelNanos;
        try {
            widget = Pointing.widget(screen, label, index, () -> nanos.getAsLong() - started > LABEL_NANOS);
        } finally {
            labelNanos = nanos.getAsLong() - started;
        }
        pointGui(widget.x(), widget.y());
    }

    @Override
    public void requireWidget(String label) {
        requireMoved();
        Pointing.requireClickable(Minecraft.getInstance().screen, widget, label, guiX(), guiY());
    }

    @Override
    public TextField textField() {
        return TextFields.receiving(Minecraft.getInstance().screen);
    }

    @Override
    public Object blockKind(String block) {
        if (Minecraft.getInstance().level != world) {
            throw Crosshair.mismatch("The player left the world that block " + block + " is in.");
        }
        return Worlds.state(Crosshair.position(block)).getBlock();
    }

    @Override
    public void watch(String block) {
        watched = Crosshair.position(block);
        brokeWatched = false;
    }

    @Override
    public boolean brokeWatched() {
        return brokeWatched;
    }

    @Override
    public boolean confirmed(String block) {
        return Worlds.confirmed(Crosshair.position(block));
    }

    @Override
    public void look(double x, double y, double z) {
        Aim.at(new Vec3(x, y, z));
    }

    @Override
    public void lookAtBlock(String block, String face) {
        Aim.atBlock(block, face);
    }

    @Override
    public String lookAtEntity(double x, double y, double z, double radius, String entityType) {
        return Aim.atEntity(new Vec3(x, y, z), radius, entityType);
    }

    @Override
    public boolean lookSent() {
        return Aim.sent();
    }

    @Override
    public float yaw() {
        return Mth.wrapDegrees(Minecraft.getInstance().player.getYRot());
    }

    @Override
    public float pitch() {
        return Minecraft.getInstance().player.getXRot();
    }

    private static Refusal ignored(String message) {
        return new Refusal(ClientError.INPUT_IGNORED, message);
    }
}
