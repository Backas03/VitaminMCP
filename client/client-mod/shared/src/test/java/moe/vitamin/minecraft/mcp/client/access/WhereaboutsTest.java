package moe.vitamin.minecraft.mcp.client.access;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.common.net.InetAddresses;
import java.net.InetSocketAddress;
import java.nio.file.Path;
import java.util.List;
import moe.vitamin.minecraft.mcp.client.access.Place.ScreenKind;
import moe.vitamin.minecraft.mcp.contract.client.ClientHello;
import moe.vitamin.minecraft.mcp.contract.client.ClientPhase;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class WhereaboutsTest {

    private static final InetSocketAddress HERE = server("127.0.0.1", 25565);
    private static final InetSocketAddress ELSEWHERE = server("192.0.2.7", 25565);
    private static final ClientHello.Player PLAYER =
            new ClientHello.Player("Backas", "c5ef3347-4593-3f39-8bb1-2eaa40dd986e");

    @TempDir
    Path game;

    private Whereabouts<FakeWire> whereabouts;

    @BeforeEach
    void startGame() {
        whereabouts = new Whereabouts<>(new ServerAccess(
                game.resolve(ModConfig.FILE_NAME), name -> List.of(), Runnable::run));
    }

    @Test
    void followsAPlayerOntoAServerAndOffItAgain() {
        assertRefused(ClientPhase.TITLE, look(ScreenKind.MENU, false));
        whereabouts.connecting("localhost", 25565);
        assertRefused(ClientPhase.CONNECTING, look(ScreenKind.CONNECTING, false));

        FakeWire wire = join(HERE, HERE);
        wire.phase = ClientPhase.CONFIGURATION;
        assertOn("localhost", "127.0.0.1:25565", ClientPhase.CONFIGURATION, look(ScreenKind.OTHER, false));
        wire.phase = ClientPhase.PLAY;
        assertOn("localhost", "127.0.0.1:25565", ClientPhase.PLAY, look(ScreenKind.OTHER, true));
        assertTrue(whereabouts.onAllowedServer());
        assertSame(wire, whereabouts.wire());

        wire.open = false;
        assertOn("localhost", "127.0.0.1:25565", ClientPhase.DISCONNECTED, look(ScreenKind.DISCONNECTED, false));
        assertFalse(whereabouts.onAllowedServer());
        assertRefused(ClientPhase.TITLE, look(ScreenKind.MENU, false));
        assertNull(whereabouts.wire());
    }

    @Test
    void leavesTheOldServerBehindWhenItHandsThePlayerOver() {
        whereabouts.connecting("localhost", 25565);
        FakeWire first = join(HERE, HERE);
        assertTrue(look(ScreenKind.OTHER, true).allowed());

        first.open = false;
        whereabouts.connecting("play.example.com", 25566);
        assertFalse(whereabouts.onAllowedServer());
        assertRefused(ClientPhase.CONNECTING, look(ScreenKind.CONNECTING, false));
        join(ELSEWHERE, ELSEWHERE);
        Place away = look(ScreenKind.OTHER, true);
        assertEquals(ClientPhase.PLAY, away.phase());
        assertFalse(away.allowed());
        assertEquals(ClientHello.Server.notAllowed(), away.server());
        assertNull(away.player());
        assertFalse(whereabouts.onAllowedServer());

        whereabouts.connecting("127.0.0.1", 25566);
        InetSocketAddress second = server("127.0.0.1", 25566);
        join(second, second);
        assertOn("127.0.0.1:25566", "127.0.0.1:25566", ClientPhase.PLAY, look(ScreenKind.OTHER, true));
    }

    @Test
    void refusesASingleplayerWorldOpenedAfterLeavingLocalhost() {
        whereabouts.connecting("localhost", 25565);
        FakeWire server = join(HERE, HERE);
        assertTrue(look(ScreenKind.OTHER, true).allowed());
        server.open = false;
        assertRefused(ClientPhase.SINGLEPLAYER, whereabouts.look(ScreenKind.OTHER, false, true));
        assertRefused(ClientPhase.SINGLEPLAYER, whereabouts.look(ScreenKind.OTHER, true, true));

        whereabouts.opened(FakeWire.inMemory());
        assertRefused(ClientPhase.SINGLEPLAYER, whereabouts.look(ScreenKind.OTHER, true, true));
        assertRefused(ClientPhase.SINGLEPLAYER, whereabouts.look(ScreenKind.OTHER, true, false));
        assertFalse(whereabouts.onAllowedServer());
    }

    @Test
    void refusesAServerThatAProxyMakesLookLocal() {
        for (InetSocketAddress dialed : new InetSocketAddress[] {ELSEWHERE, server("127.0.0.1", 25566), null}) {
            whereabouts.connecting("localhost", 25565);
            join(dialed, HERE);
            Place place = look(ScreenKind.OTHER, true);
            assertFalse(place.allowed());
            assertEquals(Visit.Access.RELAYED, place.visit().access());
            assertEquals(ClientHello.Server.notAllowed(), place.server());
            assertNull(place.player());
            assertFalse(whereabouts.onAllowedServer());
        }
    }

    @Test
    void doesNotNameTheLastServerWhenTheNextOneCannotBeReached() {
        whereabouts.connecting("localhost", 25565);
        join(HERE, HERE).open = false;
        assertTrue(look(ScreenKind.DISCONNECTED, false).allowed());
        whereabouts.connecting("localhost", 25566);
        assertRefused(ClientPhase.DISCONNECTED, look(ScreenKind.DISCONNECTED, false));
    }

    @Test
    void saysOnlyWhereAConnectionTheGameMadeByItselfLeads() {
        whereabouts.connecting("localhost", 25565);
        join(HERE, HERE);
        join(HERE, HERE);
        assertEquals(new ClientHello.Server(null, "127.0.0.1:25565", true), look(ScreenKind.OTHER, true).server());
    }

    @Test
    void staysOnTheServerUntilItsKickHasBeenRead() {
        assertEquals(new Stay(0, null, true), whereabouts.stay());
        whereabouts.connecting("localhost", 25565);
        assertFalse(whereabouts.stay().allowed());
        FakeWire wire = join(HERE, HERE);
        assertFalse(whereabouts.stay().visible());
        look(ScreenKind.OTHER, true);
        assertTrue(whereabouts.stay().allowed());
        assertEquals(2, whereabouts.stay().number());

        wire.open = false;
        assertFalse(whereabouts.onAllowedServer());
        assertTrue(whereabouts.stay().allowed());
        look(ScreenKind.DISCONNECTED, false);
        assertTrue(whereabouts.stay().allowed());
        look(ScreenKind.MENU, false);
        assertFalse(whereabouts.stay().allowed());

        join(HERE, HERE);
        look(ScreenKind.OTHER, true);
        whereabouts.connecting("play.example.com", 25565);
        assertFalse(whereabouts.stay().allowed());
        join(ELSEWHERE, ELSEWHERE);
        look(ScreenKind.OTHER, true);
        assertFalse(whereabouts.stay().visible());
    }

    @Test
    void showsNothingOfASingleplayerWorldElsewhere() {
        FakeWire world = FakeWire.inMemory();
        whereabouts.opened(world);
        look(ScreenKind.OTHER, true);
        assertFalse(whereabouts.stay().visible());
        world.open = false;
        look(ScreenKind.MENU, false);
        assertTrue(whereabouts.stay().visible());
    }

    @Test
    void numbersEveryVisitToAServer() {
        assertVisit(0, ClientPhase.TITLE, look(ScreenKind.MENU, false));
        whereabouts.connecting("localhost", 25565);
        assertVisit(1, ClientPhase.CONNECTING, look(ScreenKind.CONNECTING, false));
        FakeWire wire = new FakeWire(HERE, HERE);
        wire.phase = ClientPhase.CONFIGURATION;
        whereabouts.opened(wire);
        assertVisit(1, ClientPhase.CONFIGURATION, look(ScreenKind.OTHER, false));
        wire.phase = ClientPhase.PLAY;
        assertVisit(2, ClientPhase.PLAY, look(ScreenKind.OTHER, true));

        assertVisit(2, ClientPhase.PLAY, look(ScreenKind.OTHER, false));
        assertVisit(2, ClientPhase.PLAY, look(ScreenKind.OTHER, true));
        assertVisit(2, ClientPhase.TITLE, look(ScreenKind.MENU, true));

        wire.open = false;
        assertVisit(2, ClientPhase.DISCONNECTED, look(ScreenKind.DISCONNECTED, false));
        assertVisit(2, ClientPhase.TITLE, look(ScreenKind.MENU, false));
        whereabouts.connecting("localhost", 25565);
        assertVisit(3, ClientPhase.DISCONNECTED, look(ScreenKind.DISCONNECTED, false));
    }

    @Test
    void numbersAMoveBehindAProxyAndTheWayBack() {
        whereabouts.connecting("localhost", 25565);
        FakeWire proxy = join(HERE, HERE);
        assertVisit(2, ClientPhase.PLAY, look(ScreenKind.OTHER, true));
        for (long visit = 3; visit < 6; visit++) {
            proxy.phase = ClientPhase.CONFIGURATION;
            assertVisit(visit - 1, ClientPhase.CONFIGURATION, look(ScreenKind.CONNECTING, false));
            proxy.phase = ClientPhase.PLAY;
            proxy.play = new Object();
            assertVisit(visit, ClientPhase.PLAY, look(ScreenKind.OTHER, true));
            assertVisit(visit, ClientPhase.PLAY, look(ScreenKind.OTHER, true));
        }
        proxy.play = new Object();
        assertVisit(6, ClientPhase.PLAY, look(ScreenKind.OTHER, true));
    }

    @Test
    void numbersAMoveBehindAProxyWhileThePlayerIsStillJoining() {
        whereabouts.configurationStarted();
        whereabouts.connecting("localhost", 25565);
        FakeWire wire = join(HERE, HERE);
        wire.phase = ClientPhase.CONFIGURATION;
        assertVisit(1, ClientPhase.CONFIGURATION, look(ScreenKind.OTHER, false));
        whereabouts.configurationStarted();
        assertVisit(1, ClientPhase.CONFIGURATION, look(ScreenKind.OTHER, false));
        whereabouts.configurationStarted();
        assertVisit(2, ClientPhase.CONFIGURATION, look(ScreenKind.OTHER, false));

        wire.phase = ClientPhase.PLAY;
        assertVisit(3, ClientPhase.PLAY, look(ScreenKind.OTHER, true));
        wire.phase = ClientPhase.CONFIGURATION;
        whereabouts.configurationStarted();
        assertVisit(3, ClientPhase.CONFIGURATION, look(ScreenKind.OTHER, true));
    }

    @Test
    void numbersAConnectionTheGameMadeWithoutTheConnectScreen() {
        whereabouts.opened(FakeWire.inMemory());
        assertVisit(2, ClientPhase.SINGLEPLAYER, whereabouts.look(ScreenKind.OTHER, true, true));
    }

    private static void assertVisit(long number, ClientPhase phase, Place place) {
        assertEquals(number, place.visitNumber());
        assertEquals(phase, place.phase());
    }

    private FakeWire join(InetSocketAddress dialed, InetSocketAddress remote) {
        FakeWire wire = new FakeWire(dialed, remote);
        wire.profile = PLAYER;
        whereabouts.opened(wire);
        return wire;
    }

    private Place look(ScreenKind screen, boolean inWorld) {
        return whereabouts.look(screen, inWorld, false);
    }

    private static void assertOn(String typed, String connected, ClientPhase phase, Place place) {
        assertEquals(phase, place.phase());
        assertEquals(new ClientHello.Server(typed, connected, true), place.server());
        assertEquals(PLAYER, place.player());
    }

    private static void assertRefused(ClientPhase phase, Place place) {
        assertEquals(phase, place.phase());
        assertFalse(place.allowed());
        assertNull(place.server());
        assertNull(place.player());
    }

    private static InetSocketAddress server(String address, int port) {
        return new InetSocketAddress(InetAddresses.forString(address), port);
    }
}
