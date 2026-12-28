package moe.vitamin.minecraft.mcp.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import moe.vitamin.minecraft.mcp.contract.client.ClientHello;
import org.junit.jupiter.api.Test;

class ClientPairingTest {

    private static final Object A = new Object();
    private static final Object B = new Object();

    @Test
    void inPlayTheUuidDecides() {
        ClientPairing.Decision decision = ClientPairing.decide(
                hello("play", "127.0.0.1:25565"),
                List.of(a(25565, false), b(25566, true)), null);

        assertPaired(decision, "b", ClientPairing.UUID);
    }

    @Test
    void twoServersWithTwoClientsEachGoToTheirOwn() {
        assertPaired(ClientPairing.decide(hello("play", "127.0.0.1:25565"),
                List.of(a(25565, true), b(25566, false)), null), "a", ClientPairing.UUID);
        assertPaired(ClientPairing.decide(hello("play", "127.0.0.1:25566"),
                List.of(a(25565, false), b(25566, true)), null), "b", ClientPairing.UUID);
    }

    @Test
    void theSameAccountOnTwoServersIsToldApartByAddress() {
        assertPaired(ClientPairing.decide(hello("play", "127.0.0.1:25566"),
                List.of(a(25565, true), b(25566, true)), null),
                "b", ClientPairing.UUID_AND_ADDRESS);
    }

    @Test
    void theSameAccountBehindOneAddressIsAmbiguous() {
        ClientPairing.Decision decision = ClientPairing.decide(hello("play", "127.0.0.1:25565"),
                List.of(a(25565, true), b(25565, true)), null);

        assertNull(decision.session());
        assertEquals(List.of("a", "b"), decision.ambiguous());
    }

    @Test
    void inPlayAnAddressWithoutThePlayerPairsNothing() {
        ClientPairing.Decision decision = ClientPairing.decide(hello("play", "127.0.0.1:25565"),
                List.of(a(25565, false)), new ClientPairing.Remembered(A, "127.0.0.1:25565"));

        assertNull(decision.session());
        assertNull(decision.remember());
    }

    @Test
    void theNextCallFollowsAServerSwitchBehindAProxy() {
        ClientPairing.Decision first = ClientPairing.decide(hello("play", "127.0.0.1:25577"),
                List.of(a(25577, true), b(25577, false)), null);
        assertPaired(first, "a", ClientPairing.UUID);

        ClientPairing.Decision moved = ClientPairing.decide(hello("play", "127.0.0.1:25577"),
                List.of(a(25577, false), b(25577, true)), first.remember());
        assertPaired(moved, "b", ClientPairing.UUID);

        assertPaired(ClientPairing.decide(hello("configuration", "127.0.0.1:25577"),
                List.of(a(25577, false), b(25577, false)), moved.remember()),
                "b", ClientPairing.LAST_PAIR);
    }

    @Test
    void whileJoiningAServerThatSeesThePlayerCountsMoreThanTheLastPairAndTheAddress() {
        ClientPairing.Remembered withA = new ClientPairing.Remembered(A, "127.0.0.1:25565");

        assertPaired(ClientPairing.decide(hello("configuration", "127.0.0.1:25565"),
                List.of(a(25565, false), b(25566, true)), withA), "b", ClientPairing.UUID);
        assertPaired(ClientPairing.decide(hello("configuration", "127.0.0.1:25566"),
                List.of(a(25565, true), b(25566, true)), null),
                "b", ClientPairing.UUID_AND_ADDRESS);
        assertEquals(List.of("a", "b"), ClientPairing.decide(
                hello("configuration", "127.0.0.1:25599"),
                List.of(a(25565, true), b(25566, true)), withA).ambiguous());
    }

    @Test
    void outOfPlayTheLastPairHoldsOnlyAtTheSameAddress() {
        ClientPairing.Remembered withA = new ClientPairing.Remembered(A, "127.0.0.1:25565");

        assertPaired(ClientPairing.decide(hello("disconnected", "127.0.0.1:25565"),
                List.of(a(25565, false), b(25566, false)), withA), "a", ClientPairing.LAST_PAIR);
        assertPaired(ClientPairing.decide(hello("configuration", "127.0.0.1:25566"),
                List.of(a(25565, false), b(25566, false)), withA), "b", ClientPairing.ADDRESS);

        ClientPairing.Decision elsewhere = ClientPairing.decide(
                hello("configuration", "127.0.0.1:25599"), List.of(a(25565, false)), withA);
        assertNull(elsewhere.session());
        assertNull(elsewhere.remember());
    }

    @Test
    void aClientKickedBeforeAnyoneLookedGoesByAddress() {
        ClientPairing.Decision decision = ClientPairing.decide(
                hello("disconnected", "127.0.0.1:25566"),
                List.of(a(25565, false), b(25566, false)), null);

        assertPaired(decision, "b", ClientPairing.ADDRESS);
        assertNull(decision.remember());
    }

    @Test
    void outOfPlayTwoSessionsAtOneAddressAreAmbiguous() {
        ClientPairing.Decision decision = ClientPairing.decide(
                hello("disconnected", "127.0.0.1:25565"),
                List.of(a(25565, false), b(25565, false)), null);

        assertEquals(List.of("a", "b"), decision.ambiguous());
    }

    @Test
    void withoutAnAllowedAddressNothingIsPaired() {
        ClientPairing.Remembered withA = new ClientPairing.Remembered(A, "127.0.0.1:25565");
        for (ClientHello hello : List.of(
                new ClientHello(1, "id", "", "", List.of(), "title", 0, null, null, false),
                new ClientHello(1, "id", "", "", List.of(), "play", 1, null,
                        ClientHello.Server.notAllowed(), false))) {
            assertNull(ClientPairing.decide(hello, List.of(a(25565, false)), withA).session());
        }
    }

    @Test
    void localhostLoopbacksAndAnOmittedPortAreTheSameAddress() {
        assertTrue(ClientPairing.sameAddress("localhost:25565", "127.0.0.1:25565"));
        assertTrue(ClientPairing.sameAddress("[::1]:25565", "127.0.0.1"));
        assertTrue(ClientPairing.sameAddress("::1", "localhost:25565"));
        assertTrue(ClientPairing.sameAddress("localhost/127.0.0.1:25565", "127.0.0.1:25565"));
        assertFalse(ClientPairing.sameAddress("127.0.0.1:25565", "127.0.0.1:25566"));
        assertFalse(ClientPairing.sameAddress("192.0.2.1:25565", "127.0.0.1:25565"));
        assertPaired(ClientPairing.decide(hello("disconnected", "127.0.0.1:25565"),
                List.of(new ClientPairing.Candidate("a", A, "localhost", 25565, false)), null),
                "a", ClientPairing.ADDRESS);
    }

    private static void assertPaired(
            ClientPairing.Decision decision, String session, String pairedBy) {
        assertEquals(session, decision.session());
        assertEquals(pairedBy, decision.pairedBy());
    }

    private static ClientPairing.Candidate a(int port, boolean samePlayer) {
        return new ClientPairing.Candidate("a", A, "127.0.0.1", port, samePlayer);
    }

    private static ClientPairing.Candidate b(int port, boolean samePlayer) {
        return new ClientPairing.Candidate("b", B, "127.0.0.1", port, samePlayer);
    }

    private static ClientHello hello(String phase, String connected) {
        return new ClientHello(1, "id", "", "", List.of(), phase, 1,
                new ClientHello.Player("Backas", "c5ef3347-4593-3f39-8bb1-2eaa40dd986e"),
                new ClientHello.Server("localhost", connected, true), false);
    }
}
