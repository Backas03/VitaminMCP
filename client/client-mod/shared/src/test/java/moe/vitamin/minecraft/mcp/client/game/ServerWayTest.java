package moe.vitamin.minecraft.mcp.client.game;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.common.net.InetAddresses;
import io.netty.channel.DefaultChannelPromise;
import io.netty.channel.embedded.EmbeddedChannel;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.client.multiplayer.resolver.ServerNameResolver;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.PacketFlow;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class ServerWayTest {

    private static final InetSocketAddress FOUND = new InetSocketAddress(InetAddresses.forString("192.0.2.7"), 25577);

    private FakeMinecraft fake;

    @BeforeAll
    static void loadTheGame() throws ReflectiveOperationException {
        FakeMinecraft.load();
    }

    @BeforeEach
    void start() throws ReflectiveOperationException {
        fake = new FakeMinecraft();
    }

    @AfterEach
    void stop() throws ReflectiveOperationException {
        fake.close();
    }

    @Test
    void dialsTheAddressThatWasCheckedUnderTheTypedName() throws ReflectiveOperationException {
        ServerAddress typed = ServerAddress.parseString("play.example.com:25570");
        ServerWay way = new ServerWay(null, typed, new ServerData("Mine", "play.example.com:25570",
                ServerData.Type.OTHER));
        List<String> asked = new ArrayList<>();
        ServerNameResolver names = LaunchedJoinTest.names(asked);
        fake.show(ConnectScreen.class, "Connecting");
        way.connect(FOUND);

        ServerAddress again = pinned();
        assertNotSame(typed, again);
        assertEquals("play.example.com", again.getHost());
        assertEquals(25570, again.getPort());
        assertEquals(FOUND, names.resolveAddress(again).orElseThrow().asInetSocketAddress());
        assertEquals(List.of(), asked);

        assertEquals(Optional.empty(), names.resolveAddress(typed));
        assertEquals(Optional.empty(), names.resolveAddress(ServerAddress.parseString("play.example.com:25570")));
        assertEquals(2, asked.size());
    }

    @Test
    void looksTheNameUpAfreshAfterAnAttemptOfItsOwn() throws ReflectiveOperationException {
        LaunchedJoinTest.names(new ArrayList<>());
        fake.show(ConnectScreen.class, "Connecting");
        new ServerWay(null, ServerAddress.parseString("127.0.0.1:25570"), null).connect(FOUND);
        ServerAddress pinned = pinned();
        assertEquals(FOUND, ServerWay.known(pinned).orElseThrow());
        assertEquals(new InetSocketAddress(InetAddresses.forString("127.0.0.1"), 25570),
                new ServerWay(null, pinned, null).lookUp());
    }

    private static ServerAddress pinned() throws ReflectiveOperationException {
        Field last = ServerWay.class.getDeclaredField("known");
        last.setAccessible(true);
        Object known = last.get(null);
        Method accessor = known.getClass().getDeclaredMethod("asked");
        accessor.setAccessible(true);
        return (ServerAddress) accessor.invoke(known);
    }

    @Test
    void closesWhatIsStillConnecting() throws ReflectiveOperationException {
        ConnectScreen screen = GameObjects.withoutConstructor(ConnectScreen.class);
        ServerWay way = new ServerWay(screen, ServerAddress.parseString("localhost"), null);
        way.close();
        assertEquals(true, aborted(screen));

        ConnectScreen connecting = GameObjects.withoutConstructor(ConnectScreen.class);
        EmbeddedChannel channel = new EmbeddedChannel();
        DefaultChannelPromise opening = new DefaultChannelPromise(channel);
        Connection connection = new Connection(PacketFlow.CLIENTBOUND);
        GameObjects.set(connection, "channel", channel);
        GameObjects.set(connecting, "channelFuture", opening);
        GameObjects.set(connecting, "connection", connection);
        assertTrue(connection.isConnected());
        new ServerWay(connecting, ServerAddress.parseString("localhost"), null).close();
        assertEquals(true, aborted(connecting));
        assertTrue(opening.isCancelled());
        assertFalse(connection.isConnected());
    }

    private static Object aborted(ConnectScreen screen) throws ReflectiveOperationException {
        Field aborted = ConnectScreen.class.getDeclaredField("aborted");
        aborted.setAccessible(true);
        return aborted.get(screen);
    }
}
