package moe.vitamin.minecraft.mcp.client.game;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.platform.Window;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;
import moe.vitamin.minecraft.mcp.client.mixin.KeyRoutesAccessor;
import net.minecraft.SharedConstants;
import net.minecraft.client.Camera;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.KeyboardHandler;
import net.minecraft.client.Minecraft;
import net.minecraft.client.MouseHandler;
import net.minecraft.client.OptionInstance;
import net.minecraft.client.Options;
import net.minecraft.client.ToggleKeyMapping;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.core.component.DataComponentMap;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.entity.ai.attributes.AttributeMap;
import net.minecraft.world.entity.player.Abilities;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

final class FakeMinecraft implements AutoCloseable {

    static final String VERSION = System.getProperty("client.minecraft.version");

    final Minecraft game;
    final MouseHandler mouse;
    final KeyboardHandler keyboard;
    final OptionInstance<Boolean> touchscreen = OptionInstance.createBoolean("options.touchscreen", false);
    final KeyMapping attack = mapping("key.attack", "key.mouse.left");
    final KeyMapping use = mapping("key.use", "key.mouse.right");
    final KeyMapping pick = mapping("key.pickItem", "key.mouse.middle");
    final KeyMapping drop = mapping("key.drop", "key.keyboard.q");
    final KeyMapping offhand = mapping("key.swapOffhand", "key.keyboard.f");
    final KeyMapping inventory = mapping("key.inventory", "key.keyboard.e");
    final KeyMapping hotbar = mapping("key.hotbar.1", "key.keyboard.1");

    private final Object before;
    private final Map<InputConstants.Key, Object> routes;
    private final Map<String, KeyMapping> all;
    private final Map<String, KeyMapping> allBefore;

    FakeMinecraft(KeyMapping... others) throws ReflectiveOperationException {
        routes = Map.copyOf(KeyRoutesAccessor.vitaminmcp$routes());
        game = GameObjects.withoutConstructor(Minecraft.class);
        mouse = GameObjects.withoutConstructor(MouseHandler.class);
        GameObjects.set(mouse, "minecraft", game);
        GameObjects.set(game, "mouseHandler", mouse);
        keyboard = GameObjects.withoutConstructor(KeyboardHandler.class);
        GameObjects.set(game, "keyboardHandler", keyboard);
        Options options = GameObjects.withoutConstructor(Options.class);
        GameObjects.set(options, "keyAttack", attack);
        GameObjects.set(options, "keyUse", use);
        GameObjects.set(options, "keyPickItem", pick);
        GameObjects.set(options, "keyDrop", drop);
        GameObjects.set(options, "keySwapOffhand", offhand);
        GameObjects.set(options, "keyInventory", inventory);
        GameObjects.set(options, "keyHotbarSlots", new KeyMapping[] {hotbar});
        List<KeyMapping> keys = new ArrayList<>(List.of(attack, use, pick, drop, offhand, inventory, hotbar));
        keys.addAll(List.of(others));
        GameObjects.set(options, "keyMappings", keys.toArray(KeyMapping[]::new));
        GameObjects.set(options, "touchscreen", touchscreen);
        GameObjects.set(game, "options", options);
        KeyRoutesAccessor.vitaminmcp$routes().clear();
        keys.forEach(this::route);
        all = all();
        allBefore = Map.copyOf(all);
        all.clear();
        keys.forEach(key -> all.put(key.getName(), key));
        before = Minecraft.getInstance();
        instance().set(null, game);
    }

    static void load() throws ReflectiveOperationException {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        if (VERSION.equals("26.1.2")) {
            GameObjects.set(BuiltInRegistries.ITEM.wrapAsHolder(Items.DIAMOND), "components", DataComponentMap.EMPTY);
        }
    }

    void window(int width, int height, int framebufferWidth, int framebufferHeight, int guiWidth, int guiHeight)
            throws ReflectiveOperationException {
        Window window = GameObjects.withoutConstructor(Window.class);
        GameObjects.set(window, "width", width);
        GameObjects.set(window, "height", height);
        GameObjects.set(window, "framebufferWidth", framebufferWidth);
        GameObjects.set(window, "framebufferHeight", framebufferHeight);
        GameObjects.set(window, "guiScaledWidth", guiWidth);
        GameObjects.set(window, "guiScaledHeight", guiHeight);
        GameObjects.set(game, "window", window);
    }

    LocalPlayer play() throws ReflectiveOperationException {
        LocalPlayer player = GameObjects.withoutConstructor(LocalPlayer.class);
        GameObjects.set(player, "abilities", new Abilities());
        GameObjects.set(player, "attributes", new AttributeMap(Player.createAttributes().build()));
        GameObjects.set(game, "player", player);
        GameObjects.set(game, "level", GameObjects.withoutConstructor(ClientLevel.class));
        GameObjects.set(game, "gameMode", GameObjects.withoutConstructor(MultiPlayerGameMode.class));
        GameRenderer renderer = GameObjects.withoutConstructor(GameRenderer.class);
        GameObjects.set(renderer, "minecraft", game);
        GameObjects.set(renderer, "mainCamera", GameObjects.withoutConstructor(Camera.class));
        GameObjects.set(game, "gameRenderer", renderer);
        return player;
    }

    void route(KeyMapping mapping) {
        KeyRoutesAccessor.vitaminmcp$routes().put(InputConstants.getKey(mapping.saveString()),
                VERSION.equals("26.1.2") ? List.of(mapping) : mapping);
    }

    static KeyMapping mapping(String name, String key) {
        return named(KeyMapping.class, name, key);
    }

    static ToggleKeyMapping toggle(String name, String key, BooleanSupplier toggles)
            throws ReflectiveOperationException {
        ToggleKeyMapping mapping = named(ToggleKeyMapping.class, name, key);
        GameObjects.set(mapping, "needsToggle", toggles);
        if (VERSION.equals("26.1.2")) {
            GameObjects.set(mapping, "shouldRestore", true);
        }
        return mapping;
    }

    private static <T extends KeyMapping> T named(Class<T> type, String name, String key) {
        try {
            T mapping = GameObjects.withoutConstructor(type);
            GameObjects.set(mapping, "name", name);
            GameObjects.set(mapping, "key", InputConstants.getKey(key));
            return mapping;
        } catch (ReflectiveOperationException broken) {
            throw new AssertionError(broken);
        }
    }

    <T extends Screen> T show(Class<T> type, String title, GuiEventListener... children)
            throws ReflectiveOperationException {
        T screen = GameObjects.withoutConstructor(type);
        GameObjects.set(Screen.class, screen, "title", Component.literal(title));
        GameObjects.set(screen, "children", new ArrayList<>(List.of(children)));
        screen.width = 640;
        screen.height = 360;
        game.screen = screen;
        return screen;
    }

    <T extends AbstractContainerScreen<?>> T show(Class<T> type, Menu menu, GuiEventListener... children)
            throws ReflectiveOperationException {
        T screen = show(type, "Shop", children);
        GameObjects.set(screen, "menu", menu);
        GameObjects.set(screen, "leftPos", 232);
        GameObjects.set(screen, "topPos", 97);
        return screen;
    }

    @Override
    public void close() throws ReflectiveOperationException {
        instance().set(null, before);
        KeyRoutesAccessor.vitaminmcp$routes().clear();
        KeyRoutesAccessor.vitaminmcp$routes().putAll(routes);
        all.clear();
        all.putAll(allBefore);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, KeyMapping> all() throws ReflectiveOperationException {
        Field all = KeyMapping.class.getDeclaredField("ALL");
        all.setAccessible(true);
        return (Map<String, KeyMapping>) all.get(null);
    }

    private static Field instance() throws ReflectiveOperationException {
        Field instance = Minecraft.class.getDeclaredField("instance");
        instance.setAccessible(true);
        return instance;
    }

    static final class Menu extends AbstractContainerMenu {

        Menu() {
            super(null, 0);
        }

        void add(Slot slot) {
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
}
