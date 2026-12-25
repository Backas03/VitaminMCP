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
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.TimeUnit;
import moe.vitamin.minecraft.mcp.client.game.DialedConnection;
import net.minecraft.client.KeyboardHandler;
import net.minecraft.client.Minecraft;
import net.minecraft.client.MouseHandler;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.multiplayer.ClientConfigurationPacketListenerImpl;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.PacketFlow;
import org.junit.jupiter.api.Test;

class MixinsApplyTest {

    private static final String PREFIX = "vitaminmcp$";

    @Test
    void everyInjectionLandsInTheRealClasses() {
        Set<String> found = new TreeSet<>();
        for (Class<?> target : List.of(Minecraft.class, InputConstants.class, MouseHandler.class, Window.class,
                Connection.class, ConnectScreen.class, ClientPacketListener.class)) {
            for (Method method : target.getDeclaredMethods()) {
                String name = method.getName();
                if (name.startsWith("handler$") && name.contains(PREFIX)) {
                    found.add(name.substring(name.indexOf(PREFIX) + PREFIX.length()));
                }
            }
        }
        assertEquals(new TreeSet<>(Set.of("connecting", "dropForeignMove", "frameFinished", "frameStarted",
                "heldByControl", "markTitle", "opened", "rememberDialed", "staysActive", "takeOwnPong", "tick")), found);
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
    void theHiddenPartsOfTheGameCanBeRead() {
        assertTrue(implementsInvoker(NativeImage.class, "NativeImageInvoker"));
        assertTrue(implementsInvoker(ClientLevel.class, "LightQueueAccessor"));
        assertTrue(implementsInvoker(ClientConfigurationPacketListenerImpl.class, "ConfigurationProfileAccessor"));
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
