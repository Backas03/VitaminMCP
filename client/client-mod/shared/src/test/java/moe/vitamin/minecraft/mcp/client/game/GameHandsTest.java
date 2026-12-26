package moe.vitamin.minecraft.mcp.client.game;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import moe.vitamin.minecraft.mcp.client.control.Refusal;
import moe.vitamin.minecraft.mcp.client.mixin.ContainerScreenAccessor;
import moe.vitamin.minecraft.mcp.contract.client.ActExpect;
import moe.vitamin.minecraft.mcp.contract.client.ActTarget;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.ContainerScreen;
import net.minecraft.client.gui.screens.recipebook.OverlayRecipeComponent;
import net.minecraft.client.gui.screens.recipebook.RecipeBookPage;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.inventory.Slot;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class GameHandsTest {

    private static final String LEFT = "key.mouse.left";

    private final GameHands hands = new GameHands(button -> { });
    private FakeMinecraft fake;

    @BeforeAll
    static void loadTheGame() {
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
        for (String unknown : List.of("key.jumpp", "key.keyboard.nope", "attack", "scancode.300",
                "key.keyboard.unknown")) {
            assertEquals("bad_request", refusal(() -> hands.key(unknown)).code(), unknown);
        }
        assertEquals("key.keyboard.left.shift", hands.modifier("shift"));
        assertTrue(hands.modifier("control").matches("key\\.keyboard\\.left\\.(control|win)"));
    }

    @Test
    void refusesAnActionWhoseKeyLeadsToAnother() throws ReflectiveOperationException {
        fake.play();
        KeyMapping thief = FakeMinecraft.mapping("key.spyglass", "key.keyboard.q");
        fake.route(thief);
        assertEquals("input_ignored",
                refusal(() -> hands.requirePress("key.drop", "key.keyboard.q", null)).code());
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
        if (!FakeMinecraft.VERSION.equals("26.1.2")) {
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
                "net.minecraft.client.gui.screens.recipebook." + (FakeMinecraft.VERSION.equals("1.21.1")
                        ? "RecipeBookComponent" : "FurnaceRecipeBookComponent")));
        GameObjects.set(book, "recipeBookPage", page);
        ContainerScreen screen = fake.show(ContainerScreen.class, menu, book);
        GameObjects.set(screen, "hoveredSlot", menu.slots.get(0));
        hands.pointAtSlot(0);
        assertDoesNotThrow(() -> hands.requireSlot(0, LEFT, LEFT));
        GameObjects.set(book, "visible", true);
        assertTrue(slot(0, LEFT, LEFT).getMessage().contains("recipe book"));
        GameObjects.set(screen, "leftPos", 340);
        hands.pointAtSlot(0);
        assertDoesNotThrow(() -> hands.requireSlot(0, LEFT, LEFT));
        GameObjects.set(choices, "isVisible", true);
        assertTrue(slot(0, LEFT, LEFT).getMessage().contains("recipe book"));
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

        fake.show(PauseScreen.class, "Menu", button("Over", 300, 100, true), button("Under", 300, 100, true));
        assertTrue(refusal(() -> hands.pointAtWidget("Under", null)).getMessage().contains("covered by \"Over\""));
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
