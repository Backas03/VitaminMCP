package moe.vitamin.minecraft.mcp.client.game;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.common.net.InetAddresses;
import io.netty.channel.ChannelFuture;
import io.netty.channel.embedded.EmbeddedChannel;
import io.netty.handler.codec.DecoderException;
import io.netty.handler.timeout.ReadTimeoutException;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import moe.vitamin.minecraft.mcp.client.game.Rejoin.Cause;
import net.minecraft.client.multiplayer.ClientHandshakePacketListenerImpl;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.Connection;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.common.ClientboundDisconnectPacket;
import net.minecraft.network.protocol.login.ClientboundLoginDisconnectPacket;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

class EndedConnectionTest {

    private final Connection connection = new Connection(PacketFlow.CLIENTBOUND);
    private final EmbeddedChannel channel = new EmbeddedChannel(connection);

    @BeforeAll
    static void loadTheGame() throws ReflectiveOperationException {
        FakeMinecraft.load();
    }

    @Test
    void aServerThatClosesTheConnectionIsALoss() {
        assertTrue(connection.isConnected());
        assertNull(cause(connection));
        channel.close();
        assertEquals(Cause.LOST, cause(connection));
    }

    @Test
    void aTimeoutAndAFailedNetworkAreALoss() {
        for (Throwable failure : List.of(ReadTimeoutException.INSTANCE, new IOException("Connection reset by peer"),
                new SocketException("Connection reset"))) {
            Connection failed = new Connection(PacketFlow.CLIENTBOUND);
            new EmbeddedChannel(failed).pipeline().fireExceptionCaught(failure);
            assertFalse(failed.isConnected(), failure.toString());
            assertEquals(Cause.LOST, cause(failed), failure.toString());
        }
    }

    @Test
    void aFailureOfTheGameIsNoLoss() {
        for (Throwable failure : List.of(new DecoderException(new IOException("Packet was larger than I expected")),
                new IllegalStateException("no such packet"))) {
            Connection failed = new Connection(PacketFlow.CLIENTBOUND);
            new EmbeddedChannel(failed).pipeline().fireExceptionCaught(failure);
            assertFalse(failed.isConnected(), failure.toString());
            assertEquals(Cause.LEFT, cause(failed), failure.toString());
        }
    }

    @Test
    void aDisconnectOfTheGameIsNoLossWhateverItSays() {
        for (String key : List.of("multiplayer.requiredTexturePrompt.disconnect",
                "multiplayer.disconnect.code_of_conduct", "multiplayer.status.quitting", "disconnect.quitting",
                "disconnect.packetError", "disconnect.endOfStream", "disconnect.timeout")) {
            Connection left = new Connection(PacketFlow.CLIENTBOUND);
            new EmbeddedChannel(left);
            left.disconnect(Component.translatable(key));
            assertFalse(left.isConnected(), key);
            assertEquals(Cause.LEFT, cause(left), key);
        }
    }

    @Test
    void theFirstCauseStays() throws ReflectiveOperationException {
        ClientPacketListener playing = GameObjects.withoutConstructor(ClientPacketListener.class);
        GameObjects.set(playing, "connection", connection);
        playing.handleDisconnect(new ClientboundDisconnectPacket(Component.literal("Server closed")));
        assertFalse(connection.isConnected());
        connection.disconnect(Component.translatable("multiplayer.status.quitting"));
        assertEquals(Cause.KICKED, cause(connection));
    }

    @Test
    void aMessageWhileLoggingInComesFromTheServerToo() throws ReflectiveOperationException {
        ClientHandshakePacketListenerImpl joining =
                GameObjects.withoutConstructor(ClientHandshakePacketListenerImpl.class);
        GameObjects.set(joining, "connection", connection);
        joining.handleDisconnect(new ClientboundLoginDisconnectPacket(Component.literal("Starting")));
        assertFalse(connection.isConnected());
        assertEquals(Cause.KICKED, cause(connection));
    }

    @Test
    void aRealServerThatStopsWithoutAMessageIsALoss() throws Exception {
        for (boolean abruptly : new boolean[] {false, true}) {
            try (ServerSocket server = new ServerSocket(0, 1, InetAddresses.forString("127.0.0.1"))) {
                Connection joined = new Connection(PacketFlow.CLIENTBOUND);
                ChannelFuture opening = Dial.open((InetSocketAddress) server.getLocalSocketAddress(), joined);
                assertTrue(opening.await(10, TimeUnit.SECONDS));
                Socket player = server.accept();
                if (abruptly) {
                    player.setSoLinger(true, 0);
                }
                player.close();
                assertTimeoutPreemptively(Duration.ofSeconds(10), () -> {
                    while (cause(joined) == null) {
                        Thread.sleep(5);
                    }
                });
                assertEquals(Cause.LOST, cause(joined));
                assertTrue(opening.channel().closeFuture().await(10, TimeUnit.SECONDS));
                assertEquals(Cause.LOST, cause(joined));
            }
        }
    }

    @Test
    void nothingElseInTheGameClosesAConnection() throws IOException {
        List<String> closing = new ArrayList<>();
        try (InputStream compiled = Connection.class.getResourceAsStream("Connection.class")) {
            new ClassReader(compiled).accept(new ClassVisitor(Opcodes.ASM9) {
                @Override
                public MethodVisitor visitMethod(int access, String name, String type, String generic, String[] fails) {
                    return new MethodVisitor(Opcodes.ASM9) {
                        @Override
                        public void visitMethodInsn(int code, String owner, String called, String type, boolean own) {
                            if (owner.startsWith("io/netty/channel/")
                                    && List.of("close", "disconnect", "deregister").contains(called)) {
                                closing.add(name);
                            }
                        }
                    };
                }
            }, 0);
        }
        assertEquals(List.of("disconnect"), closing);
    }

    private static Cause cause(Connection connection) {
        return ((EndedConnection) connection).vitaminmcp$cause();
    }
}
