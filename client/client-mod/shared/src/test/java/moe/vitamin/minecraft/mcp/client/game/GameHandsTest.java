package moe.vitamin.minecraft.mcp.client.game;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.mojang.blaze3d.platform.InputConstants;
import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.net.URI;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import moe.vitamin.minecraft.mcp.client.GameVersion;
import moe.vitamin.minecraft.mcp.client.capture.PlainText;
import moe.vitamin.minecraft.mcp.client.control.Refusal;
import moe.vitamin.minecraft.mcp.client.mixin.ContainerScreenAccessor;
import moe.vitamin.minecraft.mcp.contract.client.ActExpect;
import moe.vitamin.minecraft.mcp.contract.client.ActTarget;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.KeyboardHandler;
import net.minecraft.client.ToggleKeyMapping;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.FocusableTextWidget;
import net.minecraft.client.gui.components.MultiLineEditBox;
import net.minecraft.client.gui.components.StringWidget;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.screens.LoadingOverlay;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.ContainerScreen;
import net.minecraft.client.gui.screens.inventory.CreativeModeInventoryScreen;
import net.minecraft.client.gui.screens.recipebook.OverlayRecipeComponent;
import net.minecraft.client.gui.screens.recipebook.RecipeBookPage;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentContents;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class GameHandsTest {

    private static final String LEFT = "key.mouse.left";

    private final List<Integer> letGo = new ArrayList<>();
    private final List<String> sent = new ArrayList<>();
    private final AtomicLong nanos = new AtomicLong();
    private final GameHands hands = new GameHands(button -> false, letGo::add, nanos::get, sent::add);
    private FakeMinecraft fake;

    @BeforeAll
    static void loadTheGame() throws ReflectiveOperationException {
        FakeMinecraft.load();
    }

    @BeforeEach
    void start() throws ReflectiveOperationException {
        fake = new FakeMinecraft(
                FakeMinecraft.mapping("key.unbound", "key.keyboard.unknown"),
                FakeMinecraft.mapping("key.scancode", "scancode.300"));
        fake.window(1280, 720, 1920, 1080, 640, 360);
    }

    @AfterEach
    void stop() throws ReflectiveOperationException {
        fake.close();
    }

    @Test
    void findsTheKeyBehindAnAction() {
        assertEquals(LEFT, hands.key("key.attack"));
        assertEquals("key.keyboard.q", hands.key("key.drop"));
        assertEquals("key.keyboard.enter", hands.key("key.keyboard.enter"));
        assertNull(hands.key("key.unbound"));
        assertEquals("input_ignored", refusal(() -> hands.key("key.scancode")).code());
        for (String known : List.of("key.scancode", "key.unbound", "key.drop", "key.mouse.left")) {
            assertDoesNotThrow(() -> hands.requireKnown(known), known);
        }
        for (String unknown : List.of("key.jumpp", "key.keyboard.nope", "attack", "scancode.300",
                "key.keyboard.unknown")) {
            assertEquals("bad_request", refusal(() -> hands.requireKnown(unknown)).code(), unknown);
        }
        assertEquals("key.keyboard.left.shift", hands.modifier("shift"));
        assertTrue(hands.modifier("control").matches("key\\.keyboard\\.left\\.(control|win)"));
    }

    @Test
    void sendsACommandWithoutTheScreenThatIsOpen() throws ReflectiveOperationException {
        fake.play();
        fake.show(PauseScreen.class, "Menu");
        hands.command("server survival");
        assertEquals(List.of("server survival"), sent);
    }

    @Test
    void refusesAnActionWhoseKeyLeadsToAnother() throws ReflectiveOperationException {
        fake.play();
        KeyMapping thief = FakeMinecraft.mapping("key.spyglass", "key.keyboard.q");
        fake.route(thief);
        Refusal shared = refusal(() -> hands.requirePress("key.drop", "key.keyboard.q", null));
        assertEquals("input_ignored", shared.code());
        assertTrue(shared.getMessage().startsWith("key.drop shares its key with key.spyglass,"), shared.getMessage());
        assertDoesNotThrow(() -> hands.requirePress("key.keyboard.q", "key.keyboard.q", null));
        fake.show(PauseScreen.class, "Menu");
        assertDoesNotThrow(() -> hands.requirePress("key.drop", "key.keyboard.q", null));
    }

    @Test
    void refusesAttacksTheGameWouldIgnore() throws ReflectiveOperationException {
        LocalPlayer player = fake.play();
        GameObjects.set(fake.mouse, "mouseGrabbed", true);
        GameObjects.set(fake.game, "missTime", 1);
        assertEquals("input_ignored", attack().code());
        assertEquals("input_ignored", refusal(() -> hands.requirePress(LEFT, LEFT, null)).code());
        GameObjects.set(fake.game, "missTime", 0);
        GameObjects.set(fake.mouse, "mouseGrabbed", false);
        assertTrue(attack().getMessage().contains("does not hold the mouse"));
        GameObjects.set(fake.mouse, "mouseGrabbed", true);
        GameObjects.set(player, "startedUsingItem", true);
        assertTrue(attack().getMessage().contains("using an item"));
        GameObjects.set(player, "startedUsingItem", false);
        GameObjects.set(player, "handsBusy", true);
        assertTrue(attack().getMessage().contains("rowing"));
        GameObjects.set(player, "handsBusy", false);
        if (!GameVersion.atLeast("1.21.11")) {
            assertDoesNotThrow(() -> hands.requirePress("key.attack", LEFT, null));
        }
    }

    @Test
    void refusesUsesTheGameWouldIgnore() throws ReflectiveOperationException {
        LocalPlayer player = fake.play();
        assertDoesNotThrow(this::use);
        GameObjects.set(fake.game.gameMode, "isDestroying", true);
        assertTrue(refusal(this::use).getMessage().contains("breaking a block"));
        GameObjects.set(fake.game.gameMode, "isDestroying", false);
        GameObjects.set(player, "handsBusy", true);
        assertEquals("input_ignored", refusal(this::use).code());
    }

    private void use() {
        hands.requirePress("key.use", "key.mouse.right", null);
    }

    private Refusal attack() {
        return refusal(() -> hands.requirePress("key.attack", LEFT, null));
    }

    @Test
    void movesTheCursorToAPixelOfThePicture() throws ReflectiveOperationException {
        assertEquals("target_mismatch", refusal(() -> hands.move(1, 1, 1920, 1080)).code());
        fake.show(PauseScreen.class, "Menu");
        assertTrue(refusal(() -> hands.move(1, 1, 1280, 720)).getMessage().contains("1920x1080"));
        hands.move(960, 540.75, 1920, 1080);
        assertEquals(640, fake.mouse.xpos());
        assertEquals(360.5, fake.mouse.ypos());
        assertDoesNotThrow(hands::requireMoved);
        assertFalse(hands.dispatching());
        GameObjects.set(fake.mouse, "xpos", 12.0);
        assertEquals("target_mismatch", refusal(hands::requireMoved).code());
        hands.move(960, 540.75, 1920, 1080);
        fake.show(PauseScreen.class, "Another");
        assertTrue(refusal(hands::requireMoved).getMessage().contains("Another"));
    }

    @Test
    void clicksOnlyTheSlotTheGamePointsAt() throws ReflectiveOperationException {
        fake.play();
        FakeMinecraft.Menu menu = new FakeMinecraft.Menu();
        SimpleContainer shop = new SimpleContainer(3);
        menu.add(new Slot(shop, 0, 8, 18));
        menu.add(new Slot(shop, 1, 26, 18));
        menu.add(new Slot(shop, 2, -2000, 18));
        ContainerScreen screen = fake.show(ContainerScreen.class, menu);
        assertTrue(refusal(() -> hands.pointAtSlot(3)).getMessage().contains("has 3"));
        assertEquals("target_mismatch", refusal(() -> hands.pointAtSlot(2)).code());

        hands.pointAtSlot(1);
        assertEquals((232 + 26 + 8) * 2, fake.mouse.xpos());
        assertEquals((97 + 18 + 8) * 2, fake.mouse.ypos());
        assertTrue(slot(1, LEFT, LEFT).getMessage().contains("no slot"));
        GameObjects.set(screen, "hoveredSlot", menu.slots.get(0));
        assertTrue(slot(1, LEFT, LEFT).getMessage().contains("slot 0"));
        GameObjects.set(screen, "hoveredSlot", menu.slots.get(1));
        assertDoesNotThrow(() -> hands.requireSlot(1, LEFT, LEFT));
        assertDoesNotThrow(() -> hands.requireSlot(1, "key.hotbar.1", "key.keyboard.1"));
        assertDoesNotThrow(() -> hands.requireSlot(1, "key.swapOffhand", "key.keyboard.f"));
        assertEquals("input_ignored", slot(1, "key.drop", "key.keyboard.q").code());
        assertEquals("input_ignored", slot(1, "key.drop", LEFT).code());
        assertEquals("input_ignored", slot(1, "key.mouse.4", "key.mouse.4").code());
        assertEquals("input_ignored", slot(1, "key.hotbar.1", "key.keyboard.e").code());
        assertEquals(new ActTarget(null, null, null, null, 1, null), hands.pointed());

        ((ContainerScreenAccessor) screen).vitaminmcp$forgetClick(menu.slots.get(1));
        assertFalse(hands.clickedJustNow(1, LEFT));
        assertNull(((ContainerScreenAccessor) screen).vitaminmcp$lastClickSlot());
        assertEquals("target_mismatch", refusal(() -> hands.requireSlotClicked(1, LEFT)).code());
        ((ContainerScreenAccessor) screen).vitaminmcp$forgetClick(menu.slots.get(1));
        assertDoesNotThrow(() -> hands.requireSlotClicked(1, LEFT));

        fake.show(ContainerScreen.class, menu, button("Close", 250, 110, true));
        GameObjects.set(fake.game.screen, "hoveredSlot", menu.slots.get(1));
        hands.pointAtSlot(1);
        assertTrue(slot(1, LEFT, LEFT).getMessage().contains("covered by \"Close\""));
        assertEquals("Close", hands.pointed().widget());
    }

    @Test
    void refusesASlotWhoseClickTheRecipeBookTakes() throws ReflectiveOperationException {
        fake.play();
        FakeMinecraft.Menu menu = new FakeMinecraft.Menu();
        menu.add(new Slot(new SimpleContainer(1), 0, 26, 18));
        RecipeBookPage page = GameObjects.withoutConstructor(RecipeBookPage.class);
        OverlayRecipeComponent choices = GameObjects.withoutConstructor(OverlayRecipeComponent.class);
        GameObjects.set(page, "overlay", choices);
        GuiEventListener book = (GuiEventListener) GameObjects.withoutConstructor(Class.forName(
                "net.minecraft.client.gui.screens.recipebook." + (GameVersion.atLeast("1.21.3")
                        ? "FurnaceRecipeBookComponent" : "RecipeBookComponent")));
        GameObjects.set(book, "recipeBookPage", page);
        ContainerScreen screen = fake.show(ContainerScreen.class, menu, book);
        GameObjects.set(screen, "hoveredSlot", menu.slots.get(0));
        hands.pointAtSlot(0);
        assertDoesNotThrow(() -> hands.requireSlot(0, LEFT, LEFT));
        GameObjects.set(book, "visible", true);
        assertTrue(slot(0, LEFT, LEFT).getMessage().contains("recipe book"));
        GameObjects.set(screen, "hoveredSlot", null);
        assertEquals("Slot 0 is covered by the recipe book, which takes the click first.",
                slot(0, LEFT, LEFT).getMessage());
        assertTrue(slot(0, "key.drop", "key.keyboard.q").getMessage().contains("recipe book"));
        GameObjects.set(screen, "hoveredSlot", menu.slots.get(0));
        GameObjects.set(screen, "leftPos", 340);
        hands.pointAtSlot(0);
        assertDoesNotThrow(() -> hands.requireSlot(0, LEFT, LEFT));
        GameObjects.set(choices, "isVisible", true);
        assertTrue(slot(0, LEFT, LEFT).getMessage().contains("recipe book"));
    }

    @Test
    void anItemOnTheCursorLeavesOnlyThePlainClicks() throws ReflectiveOperationException {
        LocalPlayer player = fake.play();
        player.getAbilities().instabuild = true;
        FakeMinecraft.Menu menu = new FakeMinecraft.Menu();
        SimpleContainer shop = new SimpleContainer(1);
        shop.setItem(0, new ItemStack(Items.DIAMOND));
        menu.add(new Slot(shop, 0, 26, 18));
        ContainerScreen screen = fake.show(ContainerScreen.class, menu);
        GameObjects.set(screen, "hoveredSlot", menu.slots.get(0));
        hands.pointAtSlot(0);
        String[][] others = {{"key.drop", "key.keyboard.q"}, {"key.hotbar.1", "key.keyboard.1"},
            {"key.swapOffhand", "key.keyboard.f"}, {"key.mouse.middle", "key.mouse.middle"}};
        for (String[] other : others) {
            assertDoesNotThrow(() -> hands.requireSlot(0, other[0], other[1]), other[0]);
        }
        menu.setCarried(new ItemStack(Items.DIAMOND));
        for (String[] other : others) {
            assertTrue(slot(0, other[0], other[1]).getMessage().contains("cursor holds an item"), other[0]);
        }
        assertDoesNotThrow(() -> hands.requireSlot(0, "key.mouse.right", "key.mouse.right"));

        GameObjects.set(fake.pick, "key", InputConstants.getKey("key.keyboard.p"));
        assertTrue(slot(0, "key.pickItem", "key.keyboard.p").getMessage().contains("cursor holds an item"));
        menu.setCarried(ItemStack.EMPTY);
        assertDoesNotThrow(() -> hands.requireSlot(0, "key.pickItem", "key.keyboard.p"));
    }

    @Test
    void onlyTheCreativeInventoryDropsWhileTheCursorHoldsAnItem() throws ReflectiveOperationException {
        LocalPlayer player = fake.play();
        player.getAbilities().instabuild = true;
        FakeMinecraft.Menu menu = new FakeMinecraft.Menu();
        SimpleContainer items = new SimpleContainer(1);
        items.setItem(0, new ItemStack(Items.DIAMOND));
        menu.add(new Slot(items, 0, 26, 18));
        menu.setCarried(new ItemStack(Items.DIAMOND));
        CreativeModeInventoryScreen screen = fake.show(CreativeModeInventoryScreen.class, menu);
        GameObjects.set(screen, "searchBox", widget(EditBox.class, "", 300));
        GameObjects.set(screen, "hoveredSlot", menu.slots.get(0));
        hands.pointAtSlot(0);
        assertDoesNotThrow(() -> hands.requireSlot(0, "key.drop", "key.keyboard.q"));
        for (String[] other : new String[][] {{"key.hotbar.1", "key.keyboard.1"},
            {"key.swapOffhand", "key.keyboard.f"}, {"key.mouse.middle", "key.mouse.middle"}}) {
            assertTrue(slot(0, other[0], other[1]).getMessage().contains("cursor holds an item"), other[0]);
        }
        GameObjects.set(fake.pick, "key", InputConstants.getKey("key.keyboard.q"));
        for (ItemStack carried : List.of(new ItemStack(Items.DIAMOND), ItemStack.EMPTY)) {
            menu.setCarried(carried);
            Refusal shared = slot(0, "key.drop", "key.keyboard.q");
            assertEquals("input_ignored", shared.code());
            assertTrue(shared.getMessage().startsWith("key.drop shares its key with key.pickItem,"),
                    shared.getMessage());
        }
        assertDoesNotThrow(() -> hands.requireSlot(0, "key.pickItem", "key.keyboard.q"));
    }

    @Test
    void putsAnItemDownOnlyOnTheScreenItAimedAt() throws ReflectiveOperationException {
        fake.play();
        FakeMinecraft.Menu menu = new FakeMinecraft.Menu();
        menu.add(new Slot(new SimpleContainer(1), 0, 26, 18));
        ContainerScreen screen = fake.show(ContainerScreen.class, menu);
        GameObjects.set(screen, "hoveredSlot", menu.slots.get(0));
        hands.pointAtSlot(0);
        hands.requireSlot(0, LEFT, LEFT);
        fake.game.screen = null;
        assertDoesNotThrow(() -> hands.requireRelease(LEFT));

        fake.game.screen = screen;
        menu.setCarried(new ItemStack(Items.DIAMOND));
        for (Runnable press : List.<Runnable>of(() -> hands.requireSlot(0, LEFT, LEFT),
                () -> hands.requirePress(LEFT, LEFT, null))) {
            press.run();
            assertDoesNotThrow(() -> hands.requireRelease("key.mouse.right"));
            assertDoesNotThrow(() -> hands.requireRelease(LEFT));

            press.run();
            GameObjects.set(fake.game, "overlay", GameObjects.withoutConstructor(LoadingOverlay.class));
            assertEquals("input_ignored", refusal(() -> hands.requireRelease(LEFT)).code());
            GameObjects.set(fake.game, "overlay", null);

            press.run();
            menu.setCarried(ItemStack.EMPTY);
            assertEquals("The item left the cursor before it was put down. This click was not sent and may be made "
                    + "again.", refusal(() -> hands.requireRelease(LEFT)).getMessage());
            menu.setCarried(new ItemStack(Items.DIAMOND));

            press.run();
            fake.game.screen = null;
            assertEquals("target_mismatch", refusal(() -> hands.requireRelease(LEFT)).code());
            fake.game.screen = screen;
            press.run();
            fake.show(PauseScreen.class, "Another");
            assertTrue(refusal(() -> hands.requireRelease(LEFT)).getMessage().contains("Another"));
            fake.game.screen = screen;
        }
    }

    @Test
    void aPressOnAButtonPutsNothingDown() throws ReflectiveOperationException {
        fake.play();
        FakeMinecraft.Menu menu = new FakeMinecraft.Menu();
        menu.setCarried(new ItemStack(Items.DIAMOND));
        fake.show(ContainerScreen.class, menu, button("Close", 0, 0, true));
        hands.move(30, 30, 1920, 1080);
        hands.requirePress(LEFT, LEFT, null);
        fake.game.screen = null;
        assertDoesNotThrow(() -> hands.requireRelease(LEFT));
    }

    @Test
    void refusesAClickOnOneSlotInTouchscreenMode() throws ReflectiveOperationException {
        fake.play();
        FakeMinecraft.Menu menu = new FakeMinecraft.Menu();
        menu.add(new Slot(new SimpleContainer(1), 0, 26, 18));
        ContainerScreen screen = fake.show(ContainerScreen.class, menu);
        GameObjects.set(screen, "hoveredSlot", menu.slots.get(0));
        hands.pointAtSlot(0);
        fake.touchscreen.set(true);
        assertTrue(slot(0, LEFT, LEFT).getMessage().contains("Touchscreen"));
        assertDoesNotThrow(() -> hands.requireSlot(0, "key.hotbar.1", "key.keyboard.1"));
        GameObjects.set(fake.hotbar, "key", InputConstants.getKey("key.mouse.4"));
        assertDoesNotThrow(() -> hands.requireSlot(0, "key.mouse.4", "key.mouse.4"));
    }

    @Test
    void takesEveryKeyAndGivesTogglesBack() throws ReflectiveOperationException {
        ToggleKeyMapping sneak = FakeMinecraft.toggle("key.sneak", "key.keyboard.left.shift", () -> true);
        try (FakeMinecraft toggling = new FakeMinecraft(sneak)) {
            toggling.show(PauseScreen.class, "Menu");
            GameObjects.set(toggling.keyboard, "debugCrashKeyTime", 5L);
            sneak.setDown(true);
            toggling.drop.setDown(true);
            hands.copy("theirs");
            assertFalse(hands.taken());

            hands.take("a");
            assertTrue(hands.taken());
            assertFalse(sneak.isDown());
            assertFalse(toggling.drop.isDown());
            assertEquals("", hands.clipboard());
            assertEquals(-1L, crashKeyTime(toggling));
            assertEquals(List.of(), letGo);

            hands.copy("kept");
            sneak.setDown(true);
            hands.giveBack();
            assertFalse(hands.taken());
            assertEquals(!GameVersion.atLeast("1.21.11"), sneak.isDown());
            hands.take("a");
            assertEquals("kept", hands.clipboard());
            hands.giveBack();
        }
    }

    private static Object crashKeyTime(FakeMinecraft fake) throws ReflectiveOperationException {
        Field time = KeyboardHandler.class.getDeclaredField("debugCrashKeyTime");
        time.setAccessible(true);
        return time.get(fake.keyboard);
    }

    @Test
    void letsGoOfTheButtonsThePersonHolds() throws ReflectiveOperationException {
        fake.show(PauseScreen.class, "Menu");
        if (GameVersion.atLeast("1.21.3")) {
            GameObjects.set(fake.game, "framerateLimitTracker", GameObjects.withoutConstructor(
                    Class.forName("com.mojang.blaze3d.platform.FramerateLimitTracker")));
        }
        GameHands grabbing = new GameHands(button -> button == 1, letGo::add, nanos::get, sent::add);
        grabbing.take("a");
        assertEquals(List.of(1), letGo);
        assertFalse(grabbing.dispatching());
    }

    @Test
    void opensNothingOutsideTheGameWhileItHoldsTheKeys() {
        URI link = URI.create("https://secret.example.com/a");
        assertFalse(hands.refusesToOpen(link));
        fake.game.screen = null;
        hands.take("a");
        assertDoesNotThrow(hands::requireNothingOpened);
        assertTrue(hands.refusesToOpen(link));
        Refusal refusal = refusal(hands::requireNothingOpened);
        assertEquals("input_ignored", refusal.code());
        assertTrue(refusal.getMessage().contains("a link"), refusal.getMessage());
        assertFalse(refusal.getMessage().contains("secret"), refusal.getMessage());
        assertTrue(hands.refusesToOpen(Path.of("private.txt").toUri()));
        assertTrue(refusal(hands::requireNothingOpened).getMessage().contains("a file or folder"));
        hands.take("a");
        assertDoesNotThrow(hands::requireNothingOpened);
    }

    @Test
    void noticesWhenTheGameBreaksTheWatchedBlock() {
        hands.blockBroken(new BlockPos(1, 2, 3));
        hands.watch("1 2 3");
        assertFalse(hands.brokeWatched());
        hands.blockBroken(new BlockPos(1, 2, 4));
        assertFalse(hands.brokeWatched());
        hands.blockBroken(new BlockPos(1, 2, 3));
        hands.blockBroken(new BlockPos(1, 2, 4));
        assertTrue(hands.brokeWatched());
        hands.watch("1 2 3");
        assertFalse(hands.brokeWatched());
    }

    @Test
    void expectsTheBlockAndTheFaceTheCrosshairIsOn() throws ReflectiveOperationException {
        LocalPlayer player = fake.play();
        GameObjects.set(player, "position", new Vec3(1.5, 0, 0));
        GameObjects.set(player, "eyeHeight", 1.62F);
        fake.game.hitResult = new BlockHitResult(Vec3.ZERO, Direction.UP, new BlockPos(1, 2, 3), false);
        assertDoesNotThrow(() -> hands.requireTarget(ActExpect.ofBlock("1 2 3", null), null));
        assertDoesNotThrow(() -> hands.requireTarget(ActExpect.ofBlock("1 2 3", "up"), null));
        assertTrue(block("1 2 3", "north").getMessage().contains("the crosshair is on its up face"));
        assertTrue(block("1 2 2", null).getMessage().contains("the crosshair is on block 1 2 3"));
        assertTrue(block("1 1 9", null).getMessage().contains("it is 9.0 blocks away and the reach is 4.5"));
        assertEquals(new ActTarget("1 2 3", "up", null, null, null, null), hands.pointed());
    }

    private Refusal block(String position, String face) {
        Refusal refusal = refusal(() -> hands.requireTarget(ActExpect.ofBlock(position, face), null));
        assertEquals("target_mismatch", refusal.code());
        return refusal;
    }

    private Refusal slot(int number, String name, String key) {
        return refusal(() -> hands.requireSlot(number, name, key));
    }

    @Test
    void clicksAWidgetByItsLabel() throws ReflectiveOperationException {
        assertEquals("target_mismatch", refusal(() -> hands.pointAtWidget("OK", null)).code());
        fake.show(PauseScreen.class, "Menu", button("OK", 10, 10, true), button("OK", 10, 40, true),
                button("Off", 10, 70, false), button("Far", 10, 700, true), button("Under", 300, 100, true),
                button("Hidden", 10, 100, true));
        ((Button) fake.game.screen.children().getLast()).visible = false;
        assertTrue(refusal(() -> hands.pointAtWidget("OK", null)).getMessage().contains("shows 2 "));
        assertEquals("target_mismatch", refusal(() -> hands.pointAtWidget("OK", 2)).code());
        assertTrue(refusal(() -> hands.pointAtWidget("Off", null)).getMessage().contains("not active"));
        assertTrue(refusal(() -> hands.pointAtWidget("Far", null)).getMessage().contains("outside the window"));
        for (String missing : List.of("ok", "O", "Hidden")) {
            assertTrue(refusal(() -> hands.pointAtWidget(missing, null)).getMessage().contains("no button"), missing);
        }
        hands.pointAtWidget("OK", 1);
        assertEquals((10 + 50) * 2, fake.mouse.xpos());
        assertEquals((40 + 10) * 2, fake.mouse.ypos());
        assertDoesNotThrow(() -> hands.requireWidget("OK"));
        assertEquals("OK", hands.pointed().widget());
        ((Button) fake.game.screen.children().get(1)).active = false;
        assertEquals("target_mismatch", refusal(() -> hands.requireWidget("OK")).code());

        fake.show(PauseScreen.class, "Shop", widget(StringWidget.class, "Shop", 100), button("Shop", 10, 10, true));
        hands.pointAtWidget("Shop", null);
        assertEquals((10 + 10) * 2, fake.mouse.ypos());
        assertEquals("target_mismatch", refusal(() -> hands.pointAtWidget("Shop", 1)).code());

        fake.show(PauseScreen.class, "Menu", button("Over", 300, 100, true), button("Under", 300, 100, true));
        assertTrue(refusal(() -> hands.pointAtWidget("Under", null)).getMessage().contains("covered by \"Over\""));
    }

    @Test
    void looksForLabelsOnlyForAShortTimeInOneRequest() throws ReflectiveOperationException {
        Button last = button("Last", 200, 10, true);
        fake.show(PauseScreen.class, "Menu", slowButton(), slowButton(), slowButton(), slowButton(), last);
        String late = refusal(() -> hands.pointAtWidget("Last", null)).getMessage();
        assertTrue(late.startsWith("Finding labels took too long in this request"), late);
        assertEquals(0, fake.mouse.xpos());

        fake.show(PauseScreen.class, "Menu", slowButton(), last);
        for (String request : List.of("first", "second")) {
            hands.take(request);
            hands.pointAtWidget("Last", null);
            assertEquals((200 + 50) * 2, fake.mouse.xpos());
            assertTrue(refusal(() -> {
                for (int more = 0; more < 4; more++) {
                    hands.pointAtWidget("Last", null);
                }
            }).getMessage().startsWith("Finding labels took too long in this request"));
        }
    }

    private Button slowButton() throws ReflectiveOperationException {
        ComponentContents contents = Component.literal("Slow").getContents();
        Button button = button("Slow", 10, 40, true);
        GameObjects.set(AbstractWidget.class, button, "message", MutableComponent.create((ComponentContents) Proxy.newProxyInstance(
                GameHandsTest.class.getClassLoader(), new Class<?>[] {ComponentContents.class},
                (self, method, arguments) -> {
                    if (method.getName().equals("visit")) {
                        nanos.addAndGet(60_000_000);
                    }
                    return method.invoke(contents, arguments);
                })));
        return button;
    }

    @Test
    void clicksAFieldByTheLabelTheGameWritesAboveIt() throws ReflectiveOperationException {
        fake.show(PauseScreen.class, "Dialog",
                widget(StringWidget.class, "Name", 10), widget(EditBox.class, "Name", 30),
                widget(StringWidget.class, "Story", 60), widget(MultiLineEditBox.class, "", 80),
                widget(MultiLineEditBox.class, "", 110), widget(StringWidget.class, "Only text", 140));
        hands.pointAtWidget("Name", null);
        assertEquals((30 + 10) * 2, fake.mouse.ypos());
        hands.pointAtWidget("Story", null);
        assertEquals((80 + 10) * 2, fake.mouse.ypos());
        assertDoesNotThrow(() -> hands.requireWidget("Story"));
        assertTrue(refusal(() -> hands.pointAtWidget("Only text", null)).getMessage().contains("no button"));

        fake.show(PauseScreen.class, "Dialog",
                widget(FocusableTextWidget.class, "Tell us", 10), widget(MultiLineEditBox.class, "", 30));
        assertTrue(refusal(() -> hands.pointAtWidget("Tell us", null)).getMessage().contains("no button"));
    }

    @Test
    void comparesALabelWithoutReadingALongerOneToItsEnd() throws ReflectiveOperationException {
        String label = "a".repeat(300);
        Component longer = Component.literal("a".repeat(PlainText.LONGEST_READ)).append("b").append(neverRead());
        fake.show(PauseScreen.class, "Menu", widget(EditBox.class, label + "a", 10),
                widget(EditBox.class, longer, 40), widget(MultiLineEditBox.class, longer, 70));
        assertTrue(refusal(() -> hands.pointAtWidget(label, null)).getMessage().contains("no button"));

        fake.show(PauseScreen.class, "Menu", widget(EditBox.class, label + "a", 10),
                widget(EditBox.class, label, 40), widget(MultiLineEditBox.class, longer, 70));
        hands.pointAtWidget(label, null);
        assertEquals((40 + 10) * 2, fake.mouse.ypos());
    }

    private static Component neverRead() {
        return MutableComponent.create((ComponentContents) Proxy.newProxyInstance(
                GameHandsTest.class.getClassLoader(), new Class<?>[] {ComponentContents.class},
                (contents, method, arguments) -> {
                    throw new AssertionError("The label was read to its end.");
                }));
    }

    private static <T extends AbstractWidget> T widget(Class<T> type, String label, int y)
            throws ReflectiveOperationException {
        return widget(type, Component.literal(label), y);
    }

    private static <T extends AbstractWidget> T widget(Class<T> type, Component label, int y)
            throws ReflectiveOperationException {
        T widget = GameObjects.withoutConstructor(type);
        GameObjects.set(AbstractWidget.class, widget, "message", label);
        GameObjects.set(AbstractWidget.class, widget, "width", 100);
        GameObjects.set(AbstractWidget.class, widget, "height", 20);
        if (GameVersion.atLeast("26.1") && type == MultiLineEditBox.class) {
            GameObjects.set(widget, "scrollbarSettings",
                    type.getMethod("defaultSettings", int.class).invoke(null, 4));
        }
        widget.setX(10);
        widget.setY(y);
        widget.visible = true;
        widget.active = true;
        return widget;
    }

    private static Button button(String label, int x, int y, boolean active) {
        Button button = Button.builder(Component.literal(label), pressed -> { }).bounds(x, y, 100, 20).build();
        button.active = active;
        return button;
    }

    @Test
    void expectsAScreenByTheRulesOfWait() throws ReflectiveOperationException {
        assertDoesNotThrow(() -> hands.requireTarget(ActExpect.ofScreenOpen(false), null));
        assertTrue(refusal(() -> hands.requireTarget(ActExpect.ofScreen("Shop"), null))
                .getMessage().contains("no screen is open"));
        assertEquals("target_mismatch",
                refusal(() -> hands.requireTarget(ActExpect.ofScreenOpen(true), null)).code());
        Screen shop = fake.show(PauseScreen.class, "Item Shop");
        assertDoesNotThrow(() -> hands.requireTarget(ActExpect.ofScreen("Shop"), null));
        assertDoesNotThrow(() -> hands.requireTarget(ActExpect.ofScreenOpen(true), null));
        for (ActExpect expect : List.of(ActExpect.ofScreen("Bank"), ActExpect.ofScreenOpen(false),
                ActExpect.ofBlock("1 2 3", null), ActExpect.lookedEntity())) {
            Refusal refusal = refusal(() -> hands.requireTarget(expect, "an-entity"));
            assertEquals("target_mismatch", refusal.code());
            assertTrue(refusal.getMessage().contains("Item Shop"), refusal.getMessage());
        }
        assertEquals("Item Shop", hands.screenTitle());
        assertEquals(shop, hands.screen());
    }

    @Test
    void aSlotNeedsAContainer() throws ReflectiveOperationException {
        assertEquals("target_mismatch", refusal(() -> hands.pointAtSlot(0)).code());
        fake.show(PauseScreen.class, "Menu");
        assertTrue(refusal(() -> hands.pointAtSlot(0)).getMessage().contains("has no slots"));
    }

    private static Refusal refusal(Runnable refused) {
        return assertThrows(Refusal.class, refused::run);
    }
}
