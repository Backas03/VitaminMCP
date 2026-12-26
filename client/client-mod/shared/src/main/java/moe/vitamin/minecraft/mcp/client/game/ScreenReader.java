package moe.vitamin.minecraft.mcp.client.game;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.LongSupplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import moe.vitamin.minecraft.mcp.client.capture.PlainText;
import moe.vitamin.minecraft.mcp.client.mixin.ContainerScreenAccessor;
import moe.vitamin.minecraft.mcp.client.mixin.CreativeSlotAccessor;
import moe.vitamin.minecraft.mcp.client.mixin.DisconnectedScreenAccessor;
import moe.vitamin.minecraft.mcp.contract.client.ClientState;
import moe.vitamin.minecraft.mcp.contract.client.SlotArea;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.gui.screens.ConfirmLinkScreen;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.DeathScreen;
import net.minecraft.client.gui.screens.DisconnectedScreen;
import net.minecraft.client.gui.screens.LevelLoadingScreen;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.AnvilScreen;
import net.minecraft.client.gui.screens.inventory.BeaconScreen;
import net.minecraft.client.gui.screens.inventory.BlastFurnaceScreen;
import net.minecraft.client.gui.screens.inventory.BookEditScreen;
import net.minecraft.client.gui.screens.inventory.BookViewScreen;
import net.minecraft.client.gui.screens.inventory.BrewingStandScreen;
import net.minecraft.client.gui.screens.inventory.CartographyTableScreen;
import net.minecraft.client.gui.screens.inventory.CommandBlockEditScreen;
import net.minecraft.client.gui.screens.inventory.ContainerScreen;
import net.minecraft.client.gui.screens.inventory.CrafterScreen;
import net.minecraft.client.gui.screens.inventory.CraftingScreen;
import net.minecraft.client.gui.screens.inventory.CreativeModeInventoryScreen;
import net.minecraft.client.gui.screens.inventory.DispenserScreen;
import net.minecraft.client.gui.screens.inventory.EnchantmentScreen;
import net.minecraft.client.gui.screens.inventory.FurnaceScreen;
import net.minecraft.client.gui.screens.inventory.GrindstoneScreen;
import net.minecraft.client.gui.screens.inventory.HopperScreen;
import net.minecraft.client.gui.screens.inventory.HorseInventoryScreen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.gui.screens.inventory.LecternScreen;
import net.minecraft.client.gui.screens.inventory.LoomScreen;
import net.minecraft.client.gui.screens.inventory.MerchantScreen;
import net.minecraft.client.gui.screens.inventory.ShulkerBoxScreen;
import net.minecraft.client.gui.screens.inventory.SignEditScreen;
import net.minecraft.client.gui.screens.inventory.SmithingScreen;
import net.minecraft.client.gui.screens.inventory.SmokerScreen;
import net.minecraft.client.gui.screens.inventory.StonecutterScreen;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;

public final class ScreenReader {

    static final int SLOT_SIZE = 16;

    static final long TOOLTIP_NANOS = 200_000_000;

    private static final int LONGEST_REASON = 100_000;
    private static final String RENAMED = "class_";
    private static final Map<Class<?>, String> NAMES = Stream.of(
            named(AnvilScreen.class, "AnvilScreen"),
            named(BeaconScreen.class, "BeaconScreen"),
            named(BlastFurnaceScreen.class, "BlastFurnaceScreen"),
            named(BookEditScreen.class, "BookEditScreen"),
            named(BookViewScreen.class, "BookViewScreen"),
            named(BrewingStandScreen.class, "BrewingStandScreen"),
            named(CartographyTableScreen.class, "CartographyTableScreen"),
            named(ChatScreen.class, "ChatScreen"),
            named(CommandBlockEditScreen.class, "CommandBlockEditScreen"),
            named(ConfirmLinkScreen.class, "ConfirmLinkScreen"),
            named(ConfirmScreen.class, "ConfirmScreen"),
            named(ConnectScreen.class, "ConnectScreen"),
            named(ContainerScreen.class, "ContainerScreen"),
            named(CrafterScreen.class, "CrafterScreen"),
            named(CraftingScreen.class, "CraftingScreen"),
            named(CreativeModeInventoryScreen.class, "CreativeModeInventoryScreen"),
            named(DeathScreen.class, "DeathScreen"),
            named(DisconnectedScreen.class, "DisconnectedScreen"),
            named(DispenserScreen.class, "DispenserScreen"),
            named(EnchantmentScreen.class, "EnchantmentScreen"),
            named(FurnaceScreen.class, "FurnaceScreen"),
            named(GrindstoneScreen.class, "GrindstoneScreen"),
            named(HopperScreen.class, "HopperScreen"),
            named(HorseInventoryScreen.class, "HorseInventoryScreen"),
            named(InventoryScreen.class, "InventoryScreen"),
            named(LecternScreen.class, "LecternScreen"),
            named(LevelLoadingScreen.class, "LevelLoadingScreen"),
            named(LoomScreen.class, "LoomScreen"),
            named(MerchantScreen.class, "MerchantScreen"),
            named(PauseScreen.class, "PauseScreen"),
            named(Screen.class, "Screen"),
            named(ShulkerBoxScreen.class, "ShulkerBoxScreen"),
            named(SignEditScreen.class, "SignEditScreen"),
            named(SmithingScreen.class, "SmithingScreen"),
            named(SmokerScreen.class, "SmokerScreen"),
            named(StonecutterScreen.class, "StonecutterScreen"))
            .collect(Collectors.toUnmodifiableMap(Map.Entry::getKey, Map.Entry::getValue));

    private ScreenReader() {
    }

    private static Map.Entry<Class<?>, String> named(Class<? extends Screen> screen, String name) {
        return Map.entry(screen, name);
    }

    static String type(Class<?> screen) {
        for (Class<?> type = screen; type != null; type = type.getSuperclass()) {
            String name = NAMES.getOrDefault(type, type.getSimpleName());
            if (!name.isEmpty() && !name.startsWith(RENAMED)) {
                return name;
            }
        }
        return screen.getName();
    }

    static String line(Component text) {
        return PlainText.line(UnfoldedText.read(text, PlainText.LONGEST_READ));
    }

    static String line(Component text, boolean[] cut) {
        cut[0] |= !UnfoldedText.fits(text);
        return line(text);
    }

    public static String title(Screen screen) {
        return screen == null ? null : UnfoldedText.read(screen.getTitle(), PlainText.LONGEST_READ);
    }

    public static Integer hoveredSlot(Screen screen) {
        if (screen instanceof AbstractContainerScreen<?> container) {
            int number = number(container.getMenu(), ((ContainerScreenAccessor) container).vitaminmcp$hoveredSlot());
            return number < 0 ? null : number;
        }
        return null;
    }

    private static int number(AbstractContainerMenu menu, Slot slot) {
        return menu.slots.indexOf(slot);
    }

    private static int inventoryIndex(Slot slot) {
        return slot instanceof CreativeSlotAccessor creative
                ? creative.vitaminmcp$target().getContainerSlot()
                : slot.getContainerSlot();
    }

    public static List<SlotArea> slots(Screen screen) {
        return slots(screen, Minecraft.getInstance().getWindow().getGuiScale());
    }

    static List<SlotArea> slots(Screen screen, double scale) {
        return visibleSlots(screen, scale, slot -> null).stream().map(ClientState.Slot::area).toList();
    }

    public static String disconnect(Screen screen) {
        return screen instanceof DisconnectedScreenAccessor disconnected
                ? UnfoldedText.read(disconnected.vitaminmcp$details().reason(), LONGEST_REASON)
                : null;
    }

    static ClientState.Screen read(Minecraft minecraft, boolean hudTruncated) {
        return minecraft.screen == null ? null : read(minecraft.screen, minecraft.getWindow().getGuiScale(),
                stack -> stack.getTooltipLines(
                        Item.TooltipContext.of(minecraft.level), minecraft.player, TooltipFlag.NORMAL),
                hudTruncated);
    }

    static ClientState.Screen read(
            Screen screen, double scale, Function<ItemStack, List<Component>> tooltips, boolean hudTruncated) {
        return read(screen, scale, tooltips, hudTruncated, System::nanoTime);
    }

    static ClientState.Screen read(
            Screen screen, double scale, Function<ItemStack, List<Component>> tooltips, boolean hudTruncated,
            LongSupplier nanos) {
        boolean[] cut = {hudTruncated};
        long started = nanos.getAsLong();
        BooleanSupplier late = () -> nanos.getAsLong() - started > TOOLTIP_NANOS;
        List<ClientState.Slot> slots =
                visibleSlots(screen, scale, slot -> item(slot.getItem(), tooltips, late, cut));
        return new ClientState.Screen(
                type(screen.getClass()),
                line(screen.getTitle(), cut),
                screen instanceof AbstractContainerScreen<?>,
                slots.stream().limit(ClientState.MOST_SLOTS).toList(),
                cut[0] || slots.size() > ClientState.MOST_SLOTS);
    }

    private static List<ClientState.Slot> visibleSlots(
            Screen screen, double scale, Function<Slot, ClientState.Item> items) {
        List<ClientState.Slot> found = new ArrayList<>();
        if (screen instanceof AbstractContainerScreen<?> container) {
            ContainerScreenAccessor corner = (ContainerScreenAccessor) container;
            for (Slot slot : container.getMenu().slots) {
                int x = corner.vitaminmcp$left() + slot.x;
                int y = corner.vitaminmcp$top() + slot.y;
                boolean onScreen = x + SLOT_SIZE > 0 && y + SLOT_SIZE > 0 && x < screen.width && y < screen.height;
                if (slot.isActive() && onScreen) {
                    found.add(new ClientState.Slot(
                            number(container.getMenu(), slot),
                            slot.container instanceof Inventory ? ClientState.Slot.PLAYER : ClientState.Slot.MENU,
                            inventoryIndex(slot),
                            pixels(x, scale),
                            pixels(y, scale),
                            pixels(SLOT_SIZE, scale),
                            pixels(SLOT_SIZE, scale),
                            items.apply(slot)));
                }
            }
        }
        return found;
    }

    private static int pixels(int length, double scale) {
        return (int) Math.round(length * scale);
    }

    private static ClientState.Item item(
            ItemStack stack, Function<ItemStack, List<Component>> tooltips, BooleanSupplier late, boolean[] cut) {
        if (stack.isEmpty()) {
            return null;
        }
        boolean unread = late.getAsBoolean();
        List<Component> tooltip = unread ? List.of() : tooltips.apply(stack);
        cut[0] |= unread || tooltip.size() > ClientState.MOST_TOOLTIP_LINES;
        return new ClientState.Item(
                BuiltInRegistries.ITEM.getKey(stack.getItem()).toString(),
                stack.getCount(),
                line(stack.getHoverName(), cut),
                tooltip.stream()
                        .limit(ClientState.MOST_TOOLTIP_LINES)
                        .map(line -> line(line, cut))
                        .toList());
    }
}
