package moe.vitamin.minecraft.mcp.client.game;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.common.net.InetAddresses;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.SocketTimeoutException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import moe.vitamin.minecraft.mcp.client.ClientControl;
import moe.vitamin.minecraft.mcp.client.ClientMod;
import moe.vitamin.minecraft.mcp.client.GameVersion;
import moe.vitamin.minecraft.mcp.client.launch.FakeTool;
import moe.vitamin.minecraft.mcp.client.launch.LaunchedGame;
import moe.vitamin.minecraft.mcp.contract.client.LifelineLine;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.options.OptionsScreen;
import net.minecraft.client.multiplayer.ClientCommonPacketListenerImpl;
import net.minecraft.client.multiplayer.ClientConfigurationPacketListenerImpl;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.resolver.AddressCheck;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.client.multiplayer.resolver.ServerAddressResolver;
import net.minecraft.client.multiplayer.resolver.ServerNameResolver;
import net.minecraft.client.multiplayer.resolver.ServerRedirectHandler;
import net.minecraft.client.quickplay.QuickPlay;
import net.minecraft.client.resources.server.DownloadedPackSource;
import net.minecraft.client.resources.server.PackDownloader;
import net.minecraft.client.resources.server.PackLoadFeedback;
import net.minecraft.client.resources.server.PackReloadConfig;
import net.minecraft.client.resources.server.ServerPackManager;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.common.ClientboundResourcePackPushPacket;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LoggerContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class LaunchedJoinTest {

    private static final InetSocketAddress SERVER =
            new InetSocketAddress(InetAddresses.forString("127.0.0.1"), FakeTool.SERVER_PORT);

    @TempDir
    Path folder;

    private FakeMinecraft fake;

    @BeforeAll
    static void loadTheGame() throws ReflectiveOperationException {
        FakeMinecraft.load();
    }

    @BeforeEach
    void fakeTheGame() throws ReflectiveOperationException {
        fake = new FakeMinecraft();
    }

    @AfterEach
    void putBack() throws ReflectiveOperationException {
        fake.close();
        ((LoggerContext) LogManager.getContext(false)).getConfiguration().getRootLogger()
                .removeAppender("VitaminMCP-client");
    }

    @Test
    void namesTheRealServerAndLeavesThePackToThePlayer() {
        ServerData data = ServerJoin.data(SERVER);
        assertEquals("127.0.0.1:" + FakeTool.SERVER_PORT, data.ip);
        assertEquals(ServerData.ServerPackStatus.PROMPT, data.getResourcePackStatus());
    }

    @Test
    void quickPlayAsksTheToolInsteadOfDialingThePlaceholder() throws Exception {
        try (FakeTool tool = new FakeTool(folder)) {
            tool.launch();
            Path saved = Files.createDirectory(folder.resolve("game"));
            GameObjects.set(fake.game, "gameDirectory", saved.toFile());
            quickPlay("00000000-0000-0000-0000-000000000000.vitaminmcp.invalid:1");
            assertEquals(new LifelineLine.Joining(), tool.read());
            assertEquals(List.of(), List.of(saved.toFile().list()));
        }
    }

    @Test
    void leavesTheQuickPlayOfThePersonToTheGame() throws Exception {
        Path saved = Files.createDirectory(folder.resolve("game"));
        GameObjects.set(fake.game, "gameDirectory", saved.toFile());
        fake.show(ConnectScreen.class, "Connecting");
        quickPlay("192.0.2.7:25566");
        assertEquals(List.of("servers.dat"), List.of(saved.toFile().list()));
    }

    private void quickPlay(String address) throws ReflectiveOperationException {
        Method join = QuickPlay.class.getDeclaredMethod("joinMultiplayerWorld", Minecraft.class, String.class);
        join.setAccessible(true);
        join.invoke(null, fake.game, address);
    }

    @Test
    void asksNoNameServerAboutTheServerOfTheTicket() throws Exception {
        List<String> asked = new ArrayList<>();
        ServerNameResolver names = names(asked);
        ServerAddress ours = ServerAddress.parseString("127.0.0.1:" + FakeTool.SERVER_PORT);
        assertEquals(Optional.empty(), names.resolveAddress(ours));
        assertEquals(1, asked.size());
        try (FakeTool tool = new FakeTool(folder)) {
            tool.launch();
            InetSocketAddress dialed = names.resolveAddress(ours).orElseThrow().asInetSocketAddress();
            assertEquals("localhost/127.0.0.1", dialed.getAddress().toString());
            assertEquals(SERVER, dialed);
            assertEquals(ours.toString(), ServerAddress.parseString(ServerJoin.data(dialed).ip).toString());
            assertDoesNotThrow(() -> LaunchedGame.dialing(dialed));
            assertEquals(1, asked.size());
            for (String other : List.of("127.0.0.1:25565", "192.0.2.7:" + FakeTool.SERVER_PORT)) {
                assertEquals(Optional.empty(), names.resolveAddress(ServerAddress.parseString(other)));
            }
            assertEquals(3, asked.size());
        }
    }

    private static ServerNameResolver names(List<String> asked) throws ReflectiveOperationException {
        Constructor<ServerNameResolver> constructor = ServerNameResolver.class.getDeclaredConstructor(
                ServerAddressResolver.class, ServerRedirectHandler.class, AddressCheck.class);
        constructor.setAccessible(true);
        ServerAddressResolver addresses = address -> Optional.empty();
        ServerRedirectHandler redirects = address -> {
            asked.add(address.toString());
            return Optional.empty();
        };
        Object everything = Proxy.newProxyInstance(AddressCheck.class.getClassLoader(),
                new Class<?>[] {AddressCheck.class}, (self, method, arguments) -> true);
        Thread thread = Thread.currentThread();
        ClassLoader loader = thread.getContextClassLoader();
        thread.setContextClassLoader(ClassLoader.getPlatformClassLoader());
        try {
            return constructor.newInstance(addresses, redirects, everything);
        } finally {
            thread.setContextClassLoader(loader);
        }
    }

    @Test
    void theTitleScreenAsksTheToolOnceAndTheGameEndsWithTheLine() throws Exception {
        try (FakeTool tool = new FakeTool(folder)) {
            tool.launch();
            new ClientMod().onInitializeClient();
            assertInstanceOf(LifelineLine.Instance.class, tool.read());
            fake.show(OptionsScreen.class, "Options");
            ClientControl.active().tick();
            fake.show(TitleScreen.class, "Title");
            ClientControl.active().tick();
            ClientControl.active().tick();
            assertEquals(new LifelineLine.Joining(), tool.read());

            GameObjects.set(fake.game, "running", true);
            tool.hangUp();
            assertEquals("kill", tool.nextEnd());
            assertFalse(fake.game.isRunning());
        }
    }

    @Test
    void aGameThatStillLoadsEndsWithoutWaitingForItsLoop() throws Exception {
        try (FakeTool tool = new FakeTool(folder)) {
            tool.launch();
            new ClientMod().onInitializeClient();
            GameObjects.set(fake.game, "running", true);
            tool.hangUp();
            assertEquals("stop", tool.nextEnd());
            assertTrue(fake.game.isRunning());
        }
    }

    @Test
    void aGameOfThePersonAsksNobody() throws Exception {
        new ClientMod().onInitializeClient();
        fake.show(TitleScreen.class, "Title");
        GameObjects.set(fake.game, "running", true);
        ClientControl.active().tick();
        assertTrue(fake.game.isRunning());
    }

    @Test
    void opensNoConnectionToAnotherServer() throws Exception {
        try (FakeTool tool = new FakeTool(folder);
                ServerSocket other = new ServerSocket(0, 1, InetAddresses.forString("127.0.0.1"))) {
            tool.launch();
            assertNotEquals(FakeTool.SERVER_PORT, other.getLocalPort());
            Connection connection = new Connection(PacketFlow.CLIENTBOUND);
            Exception refused = assertThrows(Exception.class,
                    () -> Dial.open((InetSocketAddress) other.getLocalSocketAddress(), connection));
            assertTrue(refused.getCause().getMessage().contains("this is another one"), refused.toString());
            assertEquals(null, ((DialedConnection) connection).vitaminmcp$dialed());
            other.setSoTimeout(100);
            assertThrows(SocketTimeoutException.class, other::accept);
        }
    }

    @Test
    void takesAPackOfTheServerWithoutAskingAndWithoutWritingItDown() throws Exception {
        try (FakeTool tool = new FakeTool(folder)) {
            tool.launch();
            Offer offer = new Offer(SERVER);
            offer.push();
            assertEquals(ServerPackManager.PackPromptStatus.ALLOWED, offer.answer());
            assertEquals(1, offer.asked.size());
            assertEquals(ServerData.ServerPackStatus.PROMPT, offer.server.getResourcePackStatus());
        }
    }

    @Test
    void asksThePersonAboutThePackOfAnyOtherConnection() throws Exception {
        for (boolean launched : new boolean[] {true, false}) {
            try (FakeTool tool = new FakeTool(Files.createDirectory(folder.resolve("" + launched)))) {
                if (launched) {
                    tool.launch();
                }
                Offer offer = new Offer(launched ? null : SERVER);
                assertThrows(Throwable.class, offer::push);
                assertEquals(ServerPackManager.PackPromptStatus.PENDING, offer.answer());
                assertEquals(List.of(), offer.asked);
            }
        }
    }

    private final class Offer {
        private final List<Object> asked = new ArrayList<>();
        private final ServerData server = ServerJoin.data(SERVER);
        private final ClientCommonPacketListenerImpl listener =
                GameObjects.withoutConstructor(ClientConfigurationPacketListenerImpl.class);
        private final ServerPackManager manager = new ServerPackManager(
                proxy(PackDownloader.class), proxy(PackLoadFeedback.class), proxy(PackReloadConfig.class),
                () -> { }, ServerPackManager.PackPromptStatus.PENDING);

        private Offer(InetSocketAddress dialed) throws ReflectiveOperationException {
            Connection connection = new Connection(PacketFlow.CLIENTBOUND);
            if (dialed != null) {
                ((DialedConnection) connection).vitaminmcp$dial(dialed);
            }
            GameObjects.set(listener, "connection", connection);
            GameObjects.set(listener, "serverData", server);
            GameObjects.set(listener, "minecraft", fake.game);
            GameObjects.set(fake.game, "gameThread", Thread.currentThread());
            if (GameVersion.atLeast("1.21.11")) {
                Object processor = Class.forName("net.minecraft.network.PacketProcessor")
                        .getConstructor(Thread.class).newInstance(Thread.currentThread());
                GameObjects.set(fake.game, "packetProcessor", processor);
            }
            DownloadedPackSource packs = GameObjects.withoutConstructor(DownloadedPackSource.class);
            GameObjects.set(packs, "manager", manager);
            GameObjects.set(fake.game, "downloadedPackSource", packs);
        }

        private void push() {
            listener.handleResourcePackPush(new ClientboundResourcePackPushPacket(
                    new UUID(0, 1), "http://127.0.0.1:8080/pack.zip", "", true, Optional.empty()));
        }

        private Object answer() throws ReflectiveOperationException {
            Field status = ServerPackManager.class.getDeclaredField("packPromptStatus");
            status.setAccessible(true);
            Field packs = ServerPackManager.class.getDeclaredField("packs");
            packs.setAccessible(true);
            asked.clear();
            asked.addAll((List<?>) packs.get(manager));
            return status.get(manager);
        }

        private static <T> T proxy(Class<T> type) {
            return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type},
                    (self, method, arguments) -> null));
        }
    }
}
