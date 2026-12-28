package moe.vitamin.minecraft.mcp.client.game;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.common.net.InetAddresses;
import com.google.gson.JsonParser;
import com.mojang.authlib.GameProfile;
import io.netty.channel.embedded.EmbeddedChannel;
import io.netty.handler.timeout.ReadTimeoutException;
import java.lang.reflect.Field;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import moe.vitamin.minecraft.mcp.client.ClientControl;
import moe.vitamin.minecraft.mcp.client.ClientMod;
import moe.vitamin.minecraft.mcp.client.access.ModConfig;
import moe.vitamin.minecraft.mcp.client.access.Place;
import moe.vitamin.minecraft.mcp.client.access.ServerAccess;
import moe.vitamin.minecraft.mcp.client.control.Refusal;
import moe.vitamin.minecraft.mcp.client.input.InputRunner;
import moe.vitamin.minecraft.mcp.contract.client.ClientHandshake;
import moe.vitamin.minecraft.mcp.contract.client.ClientHello;
import moe.vitamin.minecraft.mcp.contract.client.ClientPhase;
import moe.vitamin.minecraft.mcp.contract.client.ClientWire;
import moe.vitamin.minecraft.mcp.contract.client.RejoinRequest;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.DisconnectedScreen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.multiplayer.ClientHandshakePacketListenerImpl;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.network.Connection;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.common.ClientboundDisconnectPacket;
import net.minecraft.network.protocol.login.ClientboundLoginDisconnectPacket;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LoggerContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class LostConnectionTest {

    private static final InetSocketAddress SERVER = new InetSocketAddress(InetAddresses.forString("127.0.0.1"), 25577);
    private static final Path CONFIG = FabricLoader.getInstance().getConfigDir().resolve(ModConfig.FILE_NAME);
    private static final String HOLDER = "f3c1c7de-2d0f-4c0e-8f3a-1b1f7d0f9a20";
    private static final String OTHER = "aaaaaaaa-2d0f-4c0e-8f3a-1b1f7d0f9a20";
    private static final int ESCAPE = 256;

    @TempDir
    Path folder;

    private String kept;
    private FakeMinecraft fake;
    private ClientControl control;
    private ClientHandshake handshake;
    private Connection connection;
    private EmbeddedChannel channel;
    private ClientPacketListener listener;

    @BeforeAll
    static void loadTheGame() throws ReflectiveOperationException {
        FakeMinecraft.load();
        LaunchedJoinTest.names(new ArrayList<>());
    }

    @BeforeEach
    void playOnAServer() throws Exception {
        kept = Files.exists(CONFIG) ? Files.readString(CONFIG) : null;
        Files.createDirectories(CONFIG.getParent());
        Files.writeString(CONFIG, "allowed-servers=127.0.0.1\ncontrol=true\n");
        fake = new FakeMinecraft();
        List<ClientHandshake> before = ClientHandshake.readAll();
        new ClientMod().onInitializeClient();
        List<ClientHandshake> added = new ArrayList<>(ClientHandshake.readAll());
        added.removeAll(before);
        handshake = added.getFirst();
        control = ClientControl.active();

        control.connecting(null, ServerAddress.parseString("127.0.0.1:25577"),
                new ServerData("Mine", "127.0.0.1:25577", ServerData.Type.OTHER));
        reachTheServer();
        enterTheWorld();
        standOn(ClientPhase.PLAY);
        control.tick();
    }

    private void reachTheServer() throws ReflectiveOperationException {
        connection = new Connection(PacketFlow.CLIENTBOUND);
        ((DialedConnection) connection).vitaminmcp$dial(SERVER);
        channel = new EmbeddedChannel(connection);
        GameObjects.set(connection, "address", SERVER);
        control.opened(connection);
    }

    private void enterTheWorld() throws ReflectiveOperationException {
        listener = GameObjects.withoutConstructor(ClientPacketListener.class);
        GameObjects.set(listener, "connection", connection);
        GameObjects.set(listener, "localGameProfile", new GameProfile(new UUID(0, 1), "Player"));
        GameObjects.set(connection, "packetListener", listener);
        fake.play();
    }

    @AfterEach
    void putBack() throws Exception {
        fake.close();
        ((LoggerContext) LogManager.getContext(false)).getConfiguration().getRootLogger()
                .removeAppender("VitaminMCP-client");
        if (kept == null) {
            Files.deleteIfExists(CONFIG);
        } else {
            Files.writeString(CONFIG, kept);
        }
    }

    @Test
    void aMessageOfTheServerNeedsARestart() throws Exception {
        assertError("bad_request", rejoin(HOLDER, 2, 0));
        listener.handleDisconnect(new ClientboundDisconnectPacket(Component.literal("Server closed")));
        assertFalse(connection.isConnected());
        loseTheWorld();
        assertError("not_restarted", rejoin(HOLDER, 2, 600_000));
        assertError("not_paired", rejoin(HOLDER, 1, 0));
        Files.writeString(CONFIG, "allowed-servers=127.0.0.1\n");
        assertError("control_disabled", rejoin(HOLDER, 2, 600_000));
    }

    @Test
    void aLostConnectionNeedsNone() throws Exception {
        channel.close();
        loseTheWorld();
        CompletableFuture<HttpResponse<String>> asked = rejoin(HOLDER, 2, 600_000);
        untilHeld(asked);
        assertTrue(control.dropsKey(ESCAPE, 1));
        assertError("cancelled", asked);
        assertError("cancelled", rejoin(OTHER, 2, 600_000));
    }

    @Test
    void aTimeoutNeedsNone() throws Exception {
        channel.pipeline().fireExceptionCaught(ReadTimeoutException.INSTANCE);
        loseTheWorld();
        Files.writeString(CONFIG, "allowed-servers=192.0.2.7\ncontrol=true\n");
        assertError("server_not_allowed", rejoin(HOLDER, 2, 600_000));
    }

    @Test
    void thePersonWhoDeclinesWhatTheServerAsksForHasLeft() throws Exception {
        for (String key : List.of("multiplayer.requiredTexturePrompt.disconnect",
                "multiplayer.disconnect.code_of_conduct", "multiplayer.status.quitting")) {
            putBack();
            playOnAServer();
            connection.disconnect(Component.translatable(key));
            assertFalse(connection.isConnected());
            loseTheWorld();
            assertError("cancelled", rejoin(HOLDER, 2, 0));
        }
    }

    @Test
    void theGameThatLeavesWithoutClosingItsConnectionHasLeft() throws Exception {
        assertTrue(connection.isConnected());
        loseTheWorld();
        assertError("cancelled", rejoin(HOLDER, 2, 0));
    }

    @Test
    void escOnTheDisconnectScreenIsLeavingAlsoBeforeAnythingIsAsked() throws Exception {
        channel.close();
        loseTheWorld();
        assertFalse(control.dropsKey(ESCAPE, 1));
        control.tick();
        assertError("cancelled", rejoin(HOLDER, 2, 600_000));
    }

    @Test
    void escWhilePlayingChangesNothingAboutALaterLoss() throws Exception {
        assertFalse(control.dropsKey(ESCAPE, 1));
        channel.close();
        loseTheWorld();
        Files.writeString(CONFIG, "allowed-servers=192.0.2.7\ncontrol=true\n");
        assertError("server_not_allowed", rejoin(HOLDER, 2, 600_000));
    }

    @Test
    void aServerThatIsNoLongerAllowedIsNotJoined() throws Exception {
        channel.close();
        loseTheWorld();
        Files.writeString(CONFIG, "allowed-servers=192.0.2.7\ncontrol=true\n");
        assertError("server_not_allowed", rejoin(HOLDER, 2, 600_000));
    }

    @Test
    void thePersonWinsWhoWentToTheTitleScreen() throws Exception {
        channel.close();
        loseTheWorld();
        fake.show(TitleScreen.class, "Title");
        control.tick();
        assertError("cancelled", rejoin(HOLDER, 2, 600_000));
    }

    @Test
    void escAlsoStopsAConnectionThatOutlivedItsAnswer() throws Exception {
        Rejoin rejoin = (Rejoin) hidden("rejoin");
        List<String> did = new CopyOnWriteArrayList<>();
        standOn(ClientPhase.DISCONNECTED);
        Place lost = (Place) hidden("place");
        rejoin.seen(lost, Place.ScreenKind.DISCONNECTED, false,
                new Rejoin.Trip(new Road(rejoin, did), true, Rejoin.Cause.LOST));
        CompletableFuture<Rejoin.End> end = rejoin.begin(
                new RejoinRequest(HOLDER, 0, 2, "127.0.0.1:25577", 0, 1_000), System.nanoTime(), lost,
                (InputRunner) hidden("input"));
        assertTimeoutPreemptively(Duration.ofSeconds(20), () -> {
            while (!end.isDone()) {
                rejoin.tick(lost);
                Thread.sleep(5);
            }
        });
        assertFalse(end.join().joined());
        assertEquals(List.of("connect"), did);
        GameObjects.set(hidden(hidden("input"), "lease"), "lastEnd",
                System.nanoTime() - Duration.ofMinutes(10).toNanos());
        Object keys = hidden(hidden("hands"), "input");
        GameObjects.set(keys, "dispatching", true);
        assertFalse(control.dropsKey(ESCAPE, 1));
        assertEquals(List.of("connect"), did);
        GameObjects.set(keys, "dispatching", false);
        assertFalse(control.dropsKey(ESCAPE, 1));
        assertEquals(List.of("connect", "abort"), did);
    }

    @Test
    void theNewWorldIsShownWhenARejoinIsAnswered() throws Exception {
        CompletableFuture<String> shown = joinAgain();
        reachTheServer();
        control.tick();
        assertFalse(shown.isDone());
        enterTheWorld();
        fake.game.screen = null;
        control.tick();
        assertEquals("joined, then play 4", shown.getNow(null));
    }

    @Test
    void theDisconnectScreenIsShownWhenARejoinThatWasTurnedAwayIsAnswered() throws Exception {
        CompletableFuture<String> shown = joinAgain();
        reachTheServer();
        control.tick();
        assertFalse(shown.isDone());
        ClientHandshakePacketListenerImpl joining =
                GameObjects.withoutConstructor(ClientHandshakePacketListenerImpl.class);
        GameObjects.set(joining, "connection", connection);
        joining.handleDisconnect(new ClientboundLoginDisconnectPacket(Component.literal("Starting")));
        fake.show(DisconnectedScreen.class, "Failed to connect to the server");
        control.tick();
        assertEquals("not joined, then disconnected 3", shown.getNow(null));
    }

    @Test
    void theNewStateIsShownWhenARejoinIsStopped() throws Exception {
        CompletableFuture<String> shown = joinAgain();
        Files.writeString(CONFIG, "allowed-servers=127.0.0.1\n");
        control.hello();
        control.tick();
        assertEquals("control_disabled, then connecting 3", shown.getNow(null));
    }

    private CompletableFuture<String> joinAgain() throws Exception {
        Rejoin rejoin = (Rejoin) hidden("rejoin");
        ServerLink link = (ServerLink) hidden("link");
        List<String> did = new CopyOnWriteArrayList<>();
        channel.close();
        fake.game.level = null;
        fake.game.player = null;
        fake.show(DisconnectedScreen.class, "Connection Lost");
        Place lost = link.look();
        rejoin.seen(lost, Place.ScreenKind.DISCONNECTED, false,
                new Rejoin.Trip(new Road(rejoin, did), true, Rejoin.Cause.LOST));
        CompletableFuture<String> shown = rejoin.begin(
                new RejoinRequest(HOLDER, 0, 2, "127.0.0.1:25577", 0, 60_000), System.nanoTime(), lost,
                (InputRunner) hidden("input")).handle((end, failure) -> {
                    ClientHello hello = control.hello();
                    String answer = failure instanceof Refusal refusal ? refusal.code()
                            : end.joined() ? "joined" : "not joined";
                    return answer + ", then " + hello.phase() + " " + hello.visit();
                });
        long until = System.nanoTime() + Duration.ofSeconds(20).toNanos();
        while (did.isEmpty() && System.nanoTime() - until < 0) {
            control.tick();
            Thread.sleep(5);
        }
        assertEquals(List.of("connect"), did);
        link.connecting(new ServerWay(null, ServerAddress.parseString("127.0.0.1:25577"), null));
        fake.show(ConnectScreen.class, "Connecting");
        assertFalse(shown.isDone());
        return shown;
    }

    private record Road(Rejoin rejoin, List<String> did) implements Rejoin.Way {

        @Override
        public InetSocketAddress lookUp() {
            return SERVER;
        }

        @Override
        public void connect(InetSocketAddress server) {
            did.add("connect");
            rejoin.connecting(this);
        }

        @Override
        public void abort() {
            did.add("abort");
        }
    }

    private Object hidden(String name) throws ReflectiveOperationException {
        return hidden(control, name);
    }

    private static Object hidden(Object owner, String name) throws ReflectiveOperationException {
        Field field = owner.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field.get(owner);
    }

    private void loseTheWorld() throws Exception {
        fake.game.level = null;
        fake.game.player = null;
        fake.show(DisconnectedScreen.class, "Connection Lost");
        standOn(ClientPhase.DISCONNECTED);
        control.tick();
    }

    private void standOn(ClientPhase phase) throws Exception {
        Path list = Files.writeString(folder.resolve("list"), "allowed-servers=127.0.0.1\n");
        GameObjects.set(control, "place", new Place(phase, 2, "127.0.0.1:25577",
                new ServerAccess(list, name -> List.of(), Runnable::run).enter(SERVER, SERVER), null));
    }

    private CompletableFuture<HttpResponse<String>> rejoin(String holder, long visit, long uptimeMillis) {
        String body = "{\"holder\":\"" + holder + "\",\"visit\":" + visit
                + ",\"address\":\"127.0.0.1:25577\",\"serverUptimeMillis\":" + uptimeMillis + "}";
        return HttpClient.newHttpClient().sendAsync(
                HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + handshake.port() + ClientWire.REJOIN))
                        .header("Authorization", "Bearer " + handshake.token())
                        .POST(HttpRequest.BodyPublishers.ofString(body)).build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private void untilHeld(CompletableFuture<?> asked) throws ReflectiveOperationException {
        InputRunner input = (InputRunner) hidden("input");
        assertTimeoutPreemptively(Duration.ofSeconds(20), () -> {
            while (!input.held()) {
                assertFalse(asked.isDone());
                Thread.onSpinWait();
            }
        });
    }

    private void assertError(String code, CompletableFuture<HttpResponse<String>> asked) throws Exception {
        long until = System.nanoTime() + Duration.ofSeconds(20).toNanos();
        while (!asked.isDone() && System.nanoTime() - until < 0) {
            control.tick();
            Thread.sleep(5);
        }
        String body = asked.getNow(null).body();
        assertEquals(code, JsonParser.parseString(body).getAsJsonObject().get("error").getAsString(), body);
    }
}
