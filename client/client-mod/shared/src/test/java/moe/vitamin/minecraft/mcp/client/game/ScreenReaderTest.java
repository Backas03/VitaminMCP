package moe.vitamin.minecraft.mcp.client.game;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Constructor;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Function;
import java.util.stream.IntStream;
import moe.vitamin.minecraft.mcp.client.GameVersion;
import moe.vitamin.minecraft.mcp.client.capture.PlainText;
import moe.vitamin.minecraft.mcp.contract.client.ClientState;
import moe.vitamin.minecraft.mcp.contract.client.SlotArea;
import net.minecraft.SharedConstants;
import net.minecraft.client.gui.screens.ConfirmLinkScreen;
import net.minecraft.client.gui.screens.DisconnectedScreen;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.ContainerScreen;
import net.minecraft.client.gui.screens.inventory.CreativeModeInventoryScreen;
import net.minecraft.core.component.DataComponentMap;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.DisconnectionDetails;
import net.minecraft.network.chat.Component;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.Container;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class ScreenReaderTest {

    private static final Function<ItemStack, List<Component>> NO_TOOLTIP = stack -> List.of();

    @BeforeAll
    static void loadTheGame() throws ReflectiveOperationException {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        if (GameVersion.atLeast("26.1")) {
            GameObjects.set(BuiltInRegistries.ITEM.wrapAsHolder(Items.DIAMOND), "components", DataComponentMap.EMPTY);
        }
    }

    @Test
    void namesAScreenAsTheGameDoes() {
        assertEquals("ContainerScreen", ScreenReader.type(ContainerScreen.class));
        assertEquals("ConfirmLinkScreen", ScreenReader.type(ConfirmLinkScreen.class));
        assertEquals("ShopScreen", ScreenReader.type(ShopScreen.class));
        assertEquals("ContainerScreen", ScreenReader.type(class_476.class));
    }

    @Test
    void givesTheAreaOfEverySlotThatIsDrawnInPicturePixels() throws ReflectiveOperationException {
        Menu menu = new Menu();
        Container shop = new SimpleContainer(9);
        Inventory player = GameObjects.withoutConstructor(Inventory.class);
        menu.add(new Slot(shop, 4, 8, 18));
        menu.add(new Slot(shop, 5, 26, 18) {
            @Override
            public boolean isActive() {
                return false;
            }
        });
        menu.add(new Slot(shop, 6, -2000, 18));
        menu.add(new Slot(player, 30, 8, 84) {
            @Override
            public ItemStack getItem() {
                return ItemStack.EMPTY;
            }
        });
        Screen screen = container(menu);

        ClientState.Screen seen = ScreenReader.read(screen, 2, NO_TOOLTIP, false);
        assertEquals("ContainerScreen", seen.type());
        assertEquals("Shop", seen.title());
        assertTrue(seen.container());
        assertFalse(seen.truncated());
        assertEquals(List.of(
                new ClientState.Slot(0, "menu", 4, 192, 74, 32, 32, null),
                new ClientState.Slot(3, "player", 30, 192, 206, 32, 32, null)), seen.slots());
        assertEquals(List.of(new SlotArea(0, 192, 74, 32, 32), new SlotArea(3, 192, 206, 32, 32)),
                ScreenReader.slots(screen, 2));

        assertNull(ScreenReader.hoveredSlot(screen));
        GameObjects.set(screen, "hoveredSlot", menu.slots.get(3));
        assertEquals(3, ScreenReader.hoveredSlot(screen));
    }

    @Test
    void readsTheItemInASlotAndCutsALongTooltip() throws ReflectiveOperationException {
        ItemStack buy = new ItemStack(Items.DIAMOND, 3);
        buy.set(DataComponents.CUSTOM_NAME, Component.literal("\u00a7bBuy \ue001"));
        Container shop = new SimpleContainer(buy);
        Menu menu = new Menu();
        menu.add(new Slot(shop, 0, 8, 18));
        List<Component> lines = new ArrayList<>(List.of(Component.literal("\u00a77100 coins")));
        while (lines.size() < ClientState.MOST_TOOLTIP_LINES) {
            lines.add(Component.empty());
        }

        ClientState.Screen seen = ScreenReader.read(container(menu), 2, stack -> lines, false);
        ClientState.Item item = seen.slots().getFirst().item();
        assertEquals("minecraft:diamond", item.id());
        assertEquals(3, item.count());
        assertEquals("Buy \ue001", item.name());
        assertEquals("100 coins", item.tooltip().getFirst());
        assertEquals(ClientState.MOST_TOOLTIP_LINES, item.tooltip().size());
        assertFalse(seen.truncated());

        lines.add(Component.literal("cut"));
        ClientState.Screen cut = ScreenReader.read(container(menu), 2, stack -> lines, false);
        assertEquals(item, cut.slots().getFirst().item());
        assertTrue(cut.truncated());
    }

    @Test
    void readsOnlyTheStartOfALongText() throws ReflectiveOperationException {
        String shown = "a".repeat(200);
        readEveryTextBeing(GameObjects.longText(), shown, false,
                "a".repeat(PlainText.LONGEST_READ), "a".repeat(100_000));
    }

    @Test
    void doesNotReadATextThatGrowsWithoutEnd() throws ReflectiveOperationException {
        readEveryTextBeing(GameObjects.endlessText(), "", true, ContainerScreen.class.getName(), "");
    }

    private static void readEveryTextBeing(
            Component text, String shown, boolean truncated, String described, String reason)
            throws ReflectiveOperationException {
        ItemStack buy = new ItemStack(Items.DIAMOND);
        buy.set(DataComponents.CUSTOM_NAME, text);
        Menu menu = new Menu();
        menu.add(new Slot(new SimpleContainer(buy), 0, 8, 18));
        Screen shop = container(menu);
        GameObjects.set(shop, "title", text);
        Screen kicked = GameObjects.withoutConstructor(DisconnectedScreen.class);
        GameObjects.set(kicked, "details", new DisconnectionDetails(text));
        assertTimeoutPreemptively(Duration.ofSeconds(20), () -> {
            ClientState.Screen seen = ScreenReader.read(shop, 1, stack -> List.of(text), false);
            assertEquals(truncated, seen.truncated());
            assertEquals(shown, seen.title());
            assertEquals(shown, seen.slots().getFirst().item().name());
            assertEquals(List.of(shown), seen.slots().getFirst().item().tooltip());
            assertEquals(described, GameWindow.describe(shop));
            assertEquals(reason, ScreenReader.disconnect(kicked));
        });
    }

    @Test
    void leavesOutTheTooltipsThatWouldTakeTooLong() throws ReflectiveOperationException {
        Container shop = new SimpleContainer(new ItemStack(Items.DIAMOND));
        Menu menu = new Menu();
        IntStream.range(0, 3).forEach(i -> menu.add(new Slot(shop, 0, 8, 18)));
        Screen screen = container(menu);
        AtomicLong nanos = new AtomicLong();
        long half = ScreenReader.TOOLTIP_NANOS / 2;

        ClientState.Screen all = ScreenReader.read(screen, 1, slowly(nanos, half), false, nanos::get);
        assertEquals(List.of(1, 1, 1), tooltipSizes(all));
        assertFalse(all.truncated());

        ClientState.Screen cut = ScreenReader.read(screen, 1, slowly(nanos, half + 1), false, nanos::get);
        assertEquals(List.of(1, 1, 0), tooltipSizes(cut));
        assertEquals("minecraft:diamond", cut.slots().getLast().item().id());
        assertTrue(cut.truncated());
    }

    private static Function<ItemStack, List<Component>> slowly(AtomicLong nanos, long each) {
        return stack -> {
            nanos.addAndGet(each);
            return List.of(Component.literal("Diamond"));
        };
    }

    private static List<Integer> tooltipSizes(ClientState.Screen screen) {
        return screen.slots().stream().map(slot -> slot.item().tooltip().size()).toList();
    }

    @Test
    void numbersTheSlotsOfTheCreativeInventoryThatTheGameLeavesAtZero() throws ReflectiveOperationException {
        Inventory player = GameObjects.withoutConstructor(Inventory.class);
        Constructor<?> wrapper = Class.forName(CreativeModeInventoryScreen.class.getName() + "$SlotWrapper")
                .getDeclaredConstructor(Slot.class, int.class, int.class, int.class);
        wrapper.setAccessible(true);
        Menu menu = new Menu();
        for (int i = 0; i < 3; i++) {
            Slot target = new Slot(player, 8 - i, 0, 0) {
                @Override
                public ItemStack getItem() {
                    return ItemStack.EMPTY;
                }
            };
            menu.slots.add((Slot) wrapper.newInstance(target, 36 + i, 8 + 18 * i, 18));
        }
        assertEquals(0, menu.slots.get(2).index);
        Screen screen = container(menu);
        GameObjects.set(screen, "hoveredSlot", menu.slots.get(2));

        List<ClientState.Slot> seen = ScreenReader.read(screen, 1, NO_TOOLTIP, false).slots();
        assertEquals(List.of(0, 1, 2), seen.stream().map(ClientState.Slot::slot).toList());
        assertEquals(List.of(8, 7, 6), seen.stream().map(ClientState.Slot::index).toList());
        assertEquals(List.of(0, 1, 2), ScreenReader.slots(screen, 1).stream().map(SlotArea::slot).toList());
        assertEquals(2, ScreenReader.hoveredSlot(screen));
        GameObjects.set(screen, "hoveredSlot", new Slot(player, 0, 0, 0));
        assertNull(ScreenReader.hoveredSlot(screen));
    }

    @Test
    void cutsAScreenWithTooManySlots() throws ReflectiveOperationException {
        Container shop = new SimpleContainer(1);
        Menu menu = new Menu();
        IntStream.range(0, ClientState.MOST_SLOTS).forEach(i -> menu.add(new Slot(shop, 0, 8, 18)));
        assertFalse(ScreenReader.read(container(menu), 1, NO_TOOLTIP, false).truncated());
        assertTrue(ScreenReader.read(container(menu), 1, NO_TOOLTIP, true).truncated());
        menu.add(new Slot(shop, 0, 8, 18));
        ClientState.Screen cut = ScreenReader.read(container(menu), 1, NO_TOOLTIP, false);
        assertEquals(ClientState.MOST_SLOTS, cut.slots().size());
        assertTrue(cut.truncated());
        assertEquals(ClientState.MOST_SLOTS + 1, ScreenReader.slots(container(menu), 1).size());
    }

    @Test
    void aScreenWithoutSlotsHasNone() throws ReflectiveOperationException {
        Screen pause = GameObjects.withoutConstructor(PauseScreen.class);
        GameObjects.set(pause, "title", Component.literal("\u00a7lGame Menu\n"));
        assertEquals(new ClientState.Screen("PauseScreen", "Game Menu", false, List.of(), false),
                ScreenReader.read(pause, 2, NO_TOOLTIP, false));
        assertNull(ScreenReader.hoveredSlot(pause));
        assertNull(ScreenReader.hoveredSlot(null));
        assertEquals(List.of(), ScreenReader.slots(null, 2));
    }

    @Test
    void tellsWhyTheServerDisconnectedOnlyOnTheScreenThatSaysSo() throws ReflectiveOperationException {
        Screen kicked = GameObjects.withoutConstructor(DisconnectedScreen.class);
        GameObjects.set(kicked, "details",
                new DisconnectionDetails(Component.literal("You were kicked\nfor testing")));
        assertEquals("You were kicked\nfor testing", ScreenReader.disconnect(kicked));
        assertNull(ScreenReader.disconnect(GameObjects.withoutConstructor(PauseScreen.class)));
        assertNull(ScreenReader.disconnect(null));
    }

    private static Screen container(Menu menu) throws ReflectiveOperationException {
        Screen screen = GameObjects.withoutConstructor(ContainerScreen.class);
        GameObjects.set(screen, "title", Component.literal("Shop"));
        GameObjects.set(screen, "menu", menu);
        GameObjects.set(screen, "leftPos", 88);
        GameObjects.set(screen, "topPos", 19);
        screen.width = 427;
        screen.height = 240;
        return screen;
    }

    private static final class Menu extends AbstractContainerMenu {

        private Menu() {
            super(null, 0);
        }

        private void add(Slot slot) {
            addSlot(slot);
        }

        @Override
        public ItemStack quickMoveStack(Player player, int slot) {
            return ItemStack.EMPTY;
        }

        @Override
        public boolean stillValid(Player player) {
            return true;
        }
    }

    private abstract static class ShopScreen extends ContainerScreen {

        private ShopScreen(Inventory inventory) {
            super(null, inventory, null);
        }
    }

    private abstract static class class_476 extends ContainerScreen {

        private class_476(Inventory inventory) {
            super(null, inventory, null);
        }
    }
}
