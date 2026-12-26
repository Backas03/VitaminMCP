package moe.vitamin.minecraft.mcp.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.platform.Window;
import io.netty.channel.ChannelFuture;
import java.lang.reflect.Method;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.TimeUnit;
import moe.vitamin.minecraft.mcp.client.game.DialedConnection;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.KeyboardHandler;
import net.minecraft.client.Minecraft;
import net.minecraft.client.MouseHandler;
import net.minecraft.client.ResourceLoadStateTracker;
import net.minecraft.client.ToggleKeyMapping;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.components.BossHealthOverlay;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.MultiLineEditBox;
import net.minecraft.client.gui.components.MultilineTextField;
import net.minecraft.client.gui.font.FontManager;
import net.minecraft.client.gui.font.FontSet;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.DisconnectedScreen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.AbstractSignEditScreen;
import net.minecraft.client.gui.screens.inventory.BookEditScreen;
import net.minecraft.client.gui.screens.inventory.CreativeModeInventoryScreen;
import net.minecraft.client.gui.screens.recipebook.RecipeBookComponent;
import net.minecraft.client.gui.screens.recipebook.RecipeBookPage;
import net.minecraft.client.multiplayer.ClientCommonPacketListenerImpl;
import net.minecraft.client.multiplayer.ClientConfigurationPacketListenerImpl;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.client.multiplayer.prediction.BlockStatePredictionHandler;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.resources.model.ModelManager;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.PacketFlow;
import org.junit.jupiter.api.Test;

class MixinsApplyTest {

    private static final String PREFIX = "vitaminmcp$";

    @Test
    void everyInjectionLandsInTheRealClasses() throws ClassNotFoundException {
        Set<String> found = new TreeSet<>();
        Class<?> itemModels = GameVersion.atLeast("1.21.3") && !GameVersion.atLeast("1.21.4")
                ? Class.forName("net.minecraft.client.renderer.ItemModelShaper") : ModelManager.class;
        for (Class<?> target : List.of(Minecraft.class, InputConstants.class, MouseHandler.class, Window.class,
                Connection.class, ConnectScreen.class, ClientPacketListener.class, GameRenderer.class,
                MultiPlayerGameMode.class,
                ResourceLoadStateTracker.class, ClientCommonPacketListenerImpl.class, FontManager.class, FontSet.class,
                Font.class, itemModels, KeyboardHandler.class,
                Class.forName(GameVersion.atLeast("1.21.11")
                        ? "net.minecraft.util.Util$OS" : "net.minecraft.Util$OS"))) {
            for (Method method : target.getDeclaredMethods()) {
                String name = method.getName();
                if (name.startsWith("handler$") && name.contains(PREFIX)) {
                    found.add(name.substring(name.indexOf(PREFIX) + PREFIX.length()));
                }
            }
        }
        Set<String> expected = new TreeSet<>(Set.of("blockBroken", "connecting", "copyOwn", "dropForeignButton",
                "dropForeignFiles", "dropForeignKey", "dropForeignMove", "dropForeignScroll", "dropForeignText",
                "keepTheLook", "leaveTheCursorOfOthers", "pasteOwn", "fontLookedUp", "fontsReplaced",
                "frameDrawn", "frameFinished", "frameStarted", "glyphDrawn", "heldByControl", "markTitle",
                "opened", "openNothingOutside",
                "packPopped", "packPushed", "packReported", "reloadFailed", "reloadStarted", "rememberDialed",
                "staysActive", "takeOwnPong", "tick"));
        if (GameVersion.atLeast("1.21.3")) {
            expected.addAll(Set.of("itemModelAsked", "modelsReplaced"));
        }
        if (GameVersion.atLeast("26.1")) {
            expected.add("dropForeignPreedit");
        }
        assertEquals(expected, found);
    }

    @Test
    void aConnectionRemembersTheAddressItDialed() throws Exception {
        assertNull(((DialedConnection) new Connection(PacketFlow.CLIENTBOUND)).vitaminmcp$dialed());
        try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getByAddress(new byte[] {127, 0, 0, 1}))) {
            InetSocketAddress address = (InetSocketAddress) server.getLocalSocketAddress();
            Connection connection = new Connection(PacketFlow.CLIENTBOUND);
            ChannelFuture opening = dial(address, connection);
            try {
                assertSame(address, ((DialedConnection) connection).vitaminmcp$dialed());
                assertTrue(opening.await(10, TimeUnit.SECONDS));
                assertEquals(address, opening.channel().remoteAddress());
            } finally {
                opening.channel().close().await(10, TimeUnit.SECONDS);
            }
        }
    }

    @Test
    void theInputHandlersCanBeCalled() {
        assertTrue(implementsInvoker(KeyboardHandler.class, "KeyboardHandlerInvoker"));
        assertTrue(implementsInvoker(MouseHandler.class, "MouseHandlerInvoker"));
    }

    @Test
    void theHiddenPartsOfTheGameCanBeRead() throws ClassNotFoundException {
        assertTrue(implementsInvoker(NativeImage.class, "NativeImageInvoker"));
        assertTrue(implementsInvoker(ClientLevel.class, "LightQueueAccessor"));
        assertTrue(implementsInvoker(ClientConfigurationPacketListenerImpl.class, "ConfigurationProfileAccessor"));
        assertTrue(implementsInvoker(AbstractContainerScreen.class, "ContainerScreenAccessor"));
        assertTrue(implementsInvoker(
                Class.forName(CreativeModeInventoryScreen.class.getName() + "$SlotWrapper"), "CreativeSlotAccessor"));
        assertTrue(implementsInvoker(DisconnectedScreen.class, "DisconnectedScreenAccessor"));
        assertTrue(implementsInvoker(BossHealthOverlay.class, "BossBarsAccessor"));
        assertTrue(implementsInvoker(Gui.class, "HudAccessor"));
    }

    @Test
    void whatControllingNeedsCanBeRead() {
        for (Map.Entry<Class<?>, String> hidden : Map.<Class<?>, String>ofEntries(
                Map.entry(KeyMapping.class, "KeyRoutesAccessor"),
                Map.entry(ToggleKeyMapping.class, "ToggleKeyAccessor"),
                Map.entry(Minecraft.class, "ClickLockAccessor"),
                Map.entry(ClientLevel.class, "PredictionsAccessor"),
                Map.entry(BlockStatePredictionHandler.class, "PredictedBlocksAccessor"),
                Map.entry(LocalPlayer.class, "SentLookAccessor"),
                Map.entry(EditBox.class, "EditBoxAccessor"),
                Map.entry(MultiLineEditBox.class, "MultiLineEditBoxAccessor"),
                Map.entry(MultilineTextField.class, "MultilineTextFieldAccessor"),
                Map.entry(AbstractSignEditScreen.class, "SignEditAccessor"),
                Map.entry(RecipeBookComponent.class, "RecipeSearchAccessor"),
                Map.entry(RecipeBookPage.class, "RecipeChoicesAccessor"),
                Map.entry(CreativeModeInventoryScreen.class, "CreativeSearchAccessor")).entrySet()) {
            assertTrue(implementsInvoker(hidden.getKey(), hidden.getValue()), hidden.getValue());
        }
        assertEquals(!GameVersion.atLeast("1.21.6"),
                implementsInvoker(BookEditScreen.class, "BookEditAccessor"));
        assertEquals(GameVersion.atLeast("26.1"),
                implementsInvoker(Minecraft.class, "PickInvoker"));
    }

    private static ChannelFuture dial(InetSocketAddress address, Connection connection)
            throws ReflectiveOperationException {
        for (Method method : Connection.class.getMethods()) {
            if (method.getName().equals("connect") && method.getReturnType() == ChannelFuture.class) {
                Class<?> transport = method.getParameterTypes()[1];
                Object plain = transport == boolean.class ? false
                        : transport.getMethod("remote", boolean.class).invoke(null, false);
                return (ChannelFuture) method.invoke(null, address, plain, connection);
            }
        }
        throw new AssertionError("Connection has no connect method");
    }

    private static boolean implementsInvoker(Class<?> target, String invoker) {
        for (Class<?> type : target.getInterfaces()) {
            if (type.getSimpleName().equals(invoker)) {
                return true;
            }
        }
        return false;
    }
}
