package moe.vitamin.minecraft.mcp.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import moe.vitamin.minecraft.mcp.contract.client.ClientHello;
import org.junit.jupiter.api.Test;

class JoinLogTest {

    private static final String UUID = "c5ef3347-4593-3f39-8bb1-2eaa40dd986e";
    private static final ClientHello.Player PLAYER = new ClientHello.Player("Backas", UUID);
    private static final String LOGIN = "UUID of player Backas is " + UUID;
    private static final String CHAT = "net.minecraft.server.MinecraftServer";

    @Test
    void aLoginCountsUntilThePlayerIsInOrGone() {
        joining(true, LOGIN);
        joining(false);
        for (String over : List.of(
                "Backas[/127.0.0.1:50348] logged in with entity id 7 at ([world]0.5, 64.0, 0.5)",
                "Backas[/[0:0:0:0:0:0:0:1]:50348] logged in with entity id 7 at (1, 2, 3)",
                "Backas lost connection: Disconnected",
                "Backas (/127.0.0.1:50348) lost connection: Disconnected",
                "Backas (" + UUID + ") lost connection: Disconnected",
                "com.mojang.authlib.GameProfile@dd50861[id=" + UUID
                        + ",name=Backas,properties={}] lost connection: Disconnected",
                "GameProfile[id=" + UUID + ", name=Backas, properties={}] lost connection: x",
                "com.mojang.authlib.GameProfile@dd50861[id=" + UUID + ",name=Backas,properties="
                        + "{textures=[Property[name=textures, value=a\nb]]}] lost connection: x")) {
            joining(false, LOGIN, over);
            joining(true, LOGIN, over, LOGIN);
        }
    }

    @Test
    void whatOtherPlayersDoAndSayDoesNotCount() {
        joining(true, LOGIN,
                "UUID of player Backas2 is 00000000-0000-3000-8000-000000000000",
                "Backas2 lost connection: Disconnected",
                "Backas2[/127.0.0.1:50348] logged in with entity id 7 at (1, 2, 3)",
                "<Backas2> Backas lost connection: haha",
                "Backas issued server command: /help");
        for (String line : List.of(
                "UUID of player Backas is 00000000-0000-3000-8000-000000000000",
                "UUID of player Backas2 is " + UUID,
                "UUID of player backas is " + UUID,
                "<Backas2> " + LOGIN,
                LOGIN + " or not",
                "first line\n" + LOGIN)) {
            joining(false, line);
        }
        assertEquals(false, JoinLog.saysJoining(PLAYER, log(200,
                new StandInAgent.Line(CHAT, LOGIN))));
        assertEquals(true, JoinLog.saysJoining(PLAYER, log(200,
                new StandInAgent.Line(JoinLog.LOGIN, LOGIN), new StandInAgent.Line(CHAT, LOGIN))));
    }

    @Test
    void theEndOfAnOlderConnectionDoesNotEndTheLoginThatReplacesIt() {
        StandInAgent.Line login = new StandInAgent.Line(JoinLog.LOGIN, LOGIN);
        StandInAgent.Line entered = new StandInAgent.Line(
                "net.minecraft.server.players.PlayerList",
                "Backas[/127.0.0.1:50348] logged in with entity id 7 at (1, 2, 3)");
        String elsewhere = "Backas lost connection: You logged in from another location";
        StandInAgent.Line replaced = new StandInAgent.Line(JoinLog.GAME, elsewhere);

        assertEquals(true, JoinLog.saysJoining(PLAYER, log(200, login, entered, login, replaced)));
        assertEquals(false, JoinLog.saysJoining(PLAYER,
                log(200, login, entered, login, replaced, entered)));
        assertEquals(false, JoinLog.saysJoining(PLAYER, log(200, login, entered, replaced)));
        assertEquals(false, JoinLog.saysJoining(PLAYER, log(200, login, replaced,
                new StandInAgent.Line(
                        "net.minecraft.server.network.ServerConfigurationPacketListenerImpl",
                        elsewhere))));
        assertEquals(false, JoinLog.saysJoining(PLAYER, log(200, replaced)));
    }

    @Test
    void aPlayerWhoseEntryWasNotLoggedIsNotJoiningAfterLeaving() {
        StandInAgent.Line login = new StandInAgent.Line(JoinLog.LOGIN, LOGIN);
        StandInAgent.Line left =
                new StandInAgent.Line(JoinLog.GAME, "Backas lost connection: Disconnected");
        StandInAgent.Line entered = new StandInAgent.Line(
                "net.minecraft.server.players.PlayerList",
                "Backas[/127.0.0.1:50348] logged in with entity id 7 at (1, 2, 3)");
        assertEquals(false, JoinLog.saysJoining(PLAYER, log(200, login, left)));
        assertEquals(false, JoinLog.saysJoining(PLAYER,
                log(200, login, entered, left, login, left)));
    }

    @Test
    void theAgentIsNotToldTheUuidThatItHasToConfirm() {
        List<String> patterns = new ArrayList<>();
        JoinLog.saysJoining(PLAYER, query -> {
            patterns.add(query.path("pattern").asText());
            return log(200).apply(query);
        });
        assertEquals(1, patterns.size());
        assertEquals(false, patterns.get(0).contains(UUID), patterns.get(0));
    }

    @Test
    void aNameIsNotReadAsAPattern() {
        ClientHello.Player dotted = new ClientHello.Player(".Backas", UUID);
        assertEquals(true, JoinLog.saysJoining(dotted, log(200,
                new StandInAgent.Line(JoinLog.LOGIN, "UUID of player .Backas is " + UUID),
                new StandInAgent.Line(CHAT, "xBackas lost connection: Disconnected"))));
    }

    @Test
    void everyPageIsReadBeforeTheAnswer() {
        List<StandInAgent.Line> lines = new ArrayList<>();
        for (int join = 0; join < 9; join++) {
            lines.add(new StandInAgent.Line(JoinLog.LOGIN, LOGIN));
            lines.add(new StandInAgent.Line("x", "Backas lost connection: Disconnected"));
        }
        assertEquals(false, JoinLog.saysJoining(PLAYER,
                log(1, lines.toArray(StandInAgent.Line[]::new))));
        lines.add(new StandInAgent.Line(JoinLog.LOGIN, LOGIN));
        assertEquals(true, JoinLog.saysJoining(PLAYER,
                log(1, lines.toArray(StandInAgent.Line[]::new))));
        for (int join = 0; join < 40; join++) {
            lines.add(new StandInAgent.Line(JoinLog.LOGIN, LOGIN));
        }
        assertThrows(IllegalStateException.class, () -> JoinLog.saysJoining(PLAYER,
                log(1, lines.toArray(StandInAgent.Line[]::new))));
    }

    private static void joining(boolean expected, String... messages) {
        List<StandInAgent.Line> lines = new ArrayList<>();
        for (String message : messages) {
            lines.add(new StandInAgent.Line(JoinLog.LOGIN, message));
        }
        assertEquals(expected, JoinLog.saysJoining(PLAYER,
                log(200, lines.toArray(StandInAgent.Line[]::new))), String.join(" | ", messages));
    }

    private static Function<ObjectNode, JsonNode> log(
            int most, StandInAgent.Line... lines) {
        return query -> {
            ObjectNode found = new ObjectMapper().createObjectNode();
            StandInAgent.search(List.of(lines), most, query, found);
            return found;
        };
    }
}
