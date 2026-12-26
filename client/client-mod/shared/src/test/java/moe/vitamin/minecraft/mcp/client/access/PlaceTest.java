package moe.vitamin.minecraft.mcp.client.access;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;

import com.google.common.net.InetAddresses;
import java.net.InetSocketAddress;
import java.util.List;
import moe.vitamin.minecraft.mcp.client.access.Place.Link;
import moe.vitamin.minecraft.mcp.client.access.Place.ScreenKind;
import moe.vitamin.minecraft.mcp.client.access.Visit.Access;
import moe.vitamin.minecraft.mcp.contract.client.ClientHello;
import moe.vitamin.minecraft.mcp.contract.client.ClientPhase;
import org.junit.jupiter.api.Test;

class PlaceTest {

    private static final long VISIT = 3;
    private static final ClientHello.Player PLAYER =
            new ClientHello.Player("Backas", "c5ef3347-4593-3f39-8bb1-2eaa40dd986e");
    private static final InetSocketAddress ADDRESS = new InetSocketAddress(InetAddresses.forString("127.0.0.1"), 25565);
    private static final Visit ALLOWED = visit(Access.ALLOWED);
    private static final ClientHello.Server SERVER = new ClientHello.Server("localhost", "127.0.0.1:25565", true);

    @Test
    void namesTheServerAndThePlayerOnlyWhereTheContractDoes() {
        for (ClientPhase phase : List.of(ClientPhase.CONFIGURATION, ClientPhase.PLAY)) {
            Place place = Place.of(ScreenKind.OTHER, phase == ClientPhase.PLAY, false, VISIT, allowed(true, phase));
            assertEquals(phase, place.phase());
            assertEquals(SERVER, place.server());
            assertEquals(PLAYER, place.player());
        }
        Place login = Place.of(ScreenKind.CONNECTING, false, false, VISIT, allowed(true, ClientPhase.CONNECTING));
        assertEquals(ClientPhase.CONNECTING, login.phase());
        assertEquals(SERVER, login.server());
        assertNull(login.player());
    }

    @Test
    void givesNothingAwayAboutAServerThatIsNotAllowed() {
        for (ClientPhase phase : List.of(ClientPhase.CONNECTING, ClientPhase.CONFIGURATION, ClientPhase.PLAY)) {
            for (Access access : List.of(Access.NOT_LISTED, Access.LOOKING_UP, Access.NAME_UNKNOWN)) {
                Link link = new Link(false, true, phase, "secret.example.com", visit(access), PLAYER);
                Place place = Place.of(ScreenKind.OTHER, true, false, VISIT, link);
                assertEquals(phase, place.phase());
                assertEquals(ClientHello.Server.notAllowed(), place.server());
                assertNull(place.player());
            }
        }
    }

    @Test
    void usesTheLastAddressOnlyWhileTheDisconnectScreenIsUp() {
        Link closed = allowed(false, ClientPhase.PLAY);
        Place dropped = Place.of(ScreenKind.DISCONNECTED, false, false, VISIT, closed);
        assertEquals(new Place(ClientPhase.DISCONNECTED, VISIT, "localhost", ALLOWED, PLAYER), dropped);
        assertEquals(SERVER, dropped.server());
        assertEquals(PLAYER, dropped.player());

        assertRefused(ClientPhase.TITLE, Place.of(ScreenKind.MENU, false, false, VISIT, closed));
        assertRefused(ClientPhase.TITLE, Place.of(ScreenKind.OTHER, false, false, VISIT, closed));
    }

    @Test
    void refusesTheDisconnectScreenOfAServerItNeverReached() {
        assertRefused(ClientPhase.DISCONNECTED, Place.of(ScreenKind.DISCONNECTED, false, false, VISIT, null));
    }

    @Test
    void refusesEveryPlaceWithoutAServer() {
        Link memory = new Link(true, true, ClientPhase.PLAY, null, null, PLAYER);
        assertRefused(ClientPhase.TITLE, Place.STARTING);
        assertRefused(ClientPhase.TITLE, Place.of(ScreenKind.MENU, false, false, VISIT, null));
        assertRefused(ClientPhase.TITLE, Place.of(ScreenKind.MENU, false, false, VISIT, allowed(true, ClientPhase.PLAY)));
        assertRefused(ClientPhase.CONNECTING, Place.of(ScreenKind.CONNECTING, false, false, VISIT, null));
        assertRefused(ClientPhase.SINGLEPLAYER, Place.of(ScreenKind.OTHER, true, true, VISIT, memory));
        assertRefused(ClientPhase.SINGLEPLAYER, Place.of(ScreenKind.OTHER, false, true, VISIT, null));
    }

    @Test
    void refusesTheTitleAndTheServerListEvenInsideAWorld() {
        Link playing = allowed(true, ClientPhase.PLAY);
        assertRefused(ClientPhase.TITLE, Place.of(ScreenKind.MENU, true, false, VISIT, playing));
        assertRefused(ClientPhase.TITLE, Place.of(ScreenKind.MENU, true, true, VISIT, null));
        assertEquals(SERVER, Place.of(ScreenKind.OTHER, true, false, VISIT, playing).server());
    }

    @Test
    void writesWhereThePlayerWentTheWayPlayersTypeIt() {
        assertEquals("localhost", Place.typed("localhost", 25565));
        assertEquals("play.example.com:25566", Place.typed("play.example.com", 25566));
        assertEquals("[::1]", Place.typed("::1", 25565));
        assertEquals("[::1]:25566", Place.typed("::1", 25566));
    }

    private static void assertRefused(ClientPhase phase, Place place) {
        assertEquals(phase, place.phase());
        assertFalse(place.allowed());
        assertNull(place.server());
        assertNull(place.player());
    }

    private static Link allowed(boolean open, ClientPhase phase) {
        return new Link(false, open, phase, "localhost", ALLOWED, PLAYER);
    }

    private static Visit visit(Access access) {
        Visit visit = new Visit(ADDRESS, ADDRESS);
        visit.judged(access);
        return visit;
    }
}
