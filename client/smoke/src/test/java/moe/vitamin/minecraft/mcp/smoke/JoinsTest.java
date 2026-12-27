package moe.vitamin.minecraft.mcp.smoke;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class JoinsTest {

    private static final String PLAYER = "MarkerClient";

    private final Joins joins = new Joins();

    private void read(String... lines) {
        for (String line : lines) {
            joins.read(line);
        }
    }

    @Test
    void namesTheLineOfAJoinTheServerLostToItsOwnKeepAlive() {
        read("[13:59:34 INFO]: UUID of player MarkerClient is 7a227bf3-f282-3569-b941-09e7546b76c4",
                ServerLines.stalls(PLAYER));

        JoinStalled stalled = assertThrows(JoinStalled.class, () -> joins.requireNoStall(PLAYER));
        assertEquals(ServerLines.stalls(PLAYER), stalled.line());
        assertTrue(stalled.getMessage().contains(ServerLines.stalls(PLAYER)), stalled.getMessage());
    }

    @Test
    void readsTheLineOf2612ThatCarriesTheUuid() {
        String line = ServerLines.stalls("MarkerClient (7a227bf3-f282-3569-b941-09e7546b76c4)");
        read(line);

        assertEquals(line, joins.takeStall(PLAYER));
    }

    @Test
    void tellsEveryStallOnce() {
        read(ServerLines.stalls(PLAYER));

        assertThrows(JoinStalled.class, () -> joins.requireNoStall(PLAYER));
        assertDoesNotThrow(() -> joins.requireNoStall(PLAYER));
        read(ServerLines.stalls(PLAYER));
        assertThrows(JoinStalled.class, () -> joins.requireNoStall(PLAYER));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "Disconnected",
            "Timed out",
            "Kicked by an operator",
            "Internal Exception: java.net.SocketException: Connection reset",
            "Internal Exception: io.netty.handler.codec.EncoderException: Pipeline has no outbound protocol configured, "
                    + "can't process packet net.minecraft.network.protocol.common.ClientboundDisconnectPacket@2a8f978e",
            "Internal Exception: io.netty.handler.codec.EncoderException: Failed to encode packet "
                    + "net.minecraft.network.protocol.common.ClientboundKeepAlivePacket@2a8f978e"
    })
    void anotherReasonIsNotTheStall(String reason) {
        read(ServerLines.lost(PLAYER, reason));

        assertNull(joins.takeStall(PLAYER));
    }

    @ParameterizedTest
    @ValueSource(strings = {"Another", "MarkerClient2", "AMarkerClient"})
    void theStallOfAnotherPlayerIsNotThisOnes(String other) {
        read(ServerLines.stalls(other));

        assertNull(joins.takeStall(PLAYER));
        assertEquals(ServerLines.stalls(other), joins.takeStall(other));
    }

    @Test
    void theSameLineAfterThePlayerWasInTheWorldIsNotTheStall() {
        read(ServerLines.arrives(PLAYER), ServerLines.stalls(PLAYER));

        assertNull(joins.takeStall(PLAYER));
    }

    @Test
    void anotherPlayerInTheWorldDoesNotHideTheStall() {
        read(ServerLines.arrives("Another"), ServerLines.stalls(PLAYER));

        assertEquals(ServerLines.stalls(PLAYER), joins.takeStall(PLAYER));
    }

    @Test
    void aLaterJoinOfAPlayerWhoLeftTheWorldCanStall() {
        read(ServerLines.arrives(PLAYER), ServerLines.lost(PLAYER, "Disconnected"), ServerLines.stalls(PLAYER));

        assertEquals(ServerLines.stalls(PLAYER), joins.takeStall(PLAYER));
    }

    @Test
    void anArrivalEndsAStallThatNobodyAskedFor() {
        read(ServerLines.stalls(PLAYER), ServerLines.arrives(PLAYER));

        assertNull(joins.takeStall(PLAYER));
    }

    @ParameterizedTest
    @ValueSource(strings = {"Timed out", "Disconnected"})
    void aLaterLossForAnotherReasonEndsAStallThatNobodyAskedFor(String reason) {
        read(ServerLines.stalls(PLAYER), ServerLines.lost(PLAYER, reason));

        assertNull(joins.takeStall(PLAYER));
    }

    @Test
    void aLossOfAnotherPlayerKeepsTheStall() {
        read(ServerLines.stalls(PLAYER), ServerLines.lost("Another", "Timed out"));

        assertEquals(ServerLines.stalls(PLAYER), joins.takeStall(PLAYER));
    }

    @Test
    void forgetsTheStallOfOnePlayer() {
        read(ServerLines.stalls(PLAYER), ServerLines.stalls("Another"));

        joins.forget(PLAYER);

        assertNull(joins.takeStall(PLAYER));
        assertEquals(ServerLines.stalls("Another"), joins.takeStall("Another"));
    }

    @Test
    void aLineThatOnlyQuotesTheStallIsNotTheStall() {
        read("[13:59:36 INFO]: [VitaminMCP] MCP #3 ok in 2ms -> {\"lines\":[\"" + ServerLines.stalls(PLAYER) + "\"]}",
                "[13:59:36 INFO]: <Another> " + ServerLines.stalls(PLAYER));

        assertNull(joins.takeStall(PLAYER));
    }
}
