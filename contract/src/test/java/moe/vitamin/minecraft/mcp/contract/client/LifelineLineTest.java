package moe.vitamin.minecraft.mcp.contract.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class LifelineLineTest {

    private static final String SECRET = "abcdefghijklmnopqrstuvwxyz-_0123456789";
    private static final UUID ID = UUID.fromString("6f0f3f0e-6f7b-4a3e-9a53-0c1f6a2f9d11");

    @Test
    void everyLineIsReadBackAsItWasWritten() throws IOException {
        List<LifelineLine> lines = List.of(
                new LifelineLine.GameSecret(SECRET),
                new LifelineLine.ServerSecret(SECRET),
                new LifelineLine.Game(4321, 1766700000000L, ID, "Some Player"),
                new LifelineLine.Start(),
                new LifelineLine.Joining(),
                new LifelineLine.Join(),
                new LifelineLine.Instance(ID),
                new LifelineLine.Refused("player_online"));
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (LifelineLine line : lines) {
            line.write(out);
        }

        ByteArrayInputStream in = new ByteArrayInputStream(out.toByteArray());
        for (LifelineLine line : lines) {
            assertEquals(line, LifelineLine.read(in));
        }
        assertThrows(EOFException.class, () -> LifelineLine.read(in));
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "", "hello", "start now", "start ", "join\r", "game-secret", "game-secret short", "refused",
        "refused Because of you", "instance 1-1-1-1-1", "game 1 2 6f0f3f0e-6f7b-4a3e-9a53-0c1f6a2f9d11",
        "game 0 2 6f0f3f0e-6f7b-4a3e-9a53-0c1f6a2f9d11 Name", "game 1 -2 6f0f3f0e-6f7b-4a3e-9a53-0c1f6a2f9d11 Name",
        "game 01 2 6f0f3f0e-6f7b-4a3e-9a53-0c1f6a2f9d11 Name", "game 1 2 6f0f3f0e-6f7b-4a3e-9a53-0c1f6a2f9d11 Na\tme"
    })
    void anythingElseIsRefusedWithoutRepeatingIt(String text) {
        IOException refused = assertThrows(IOException.class, () -> LifelineLine.read(
                new ByteArrayInputStream((text + "\n").getBytes(StandardCharsets.UTF_8))));

        assertEquals("The other side of the lifeline sent something else", refused.getMessage());
        assertNull(refused.getCause());
    }

    @Test
    void aLineWithoutAnEndIsCutOff() {
        IOException tooLong = assertThrows(IOException.class, () -> LifelineLine.read(
                new ByteArrayInputStream("a".repeat(LifelineLine.LONGEST).getBytes(StandardCharsets.UTF_8))));
        assertEquals("The line is too long for the lifeline", tooLong.getMessage());

        assertThrows(EOFException.class, () -> LifelineLine.read(
                new ByteArrayInputStream("start".getBytes(StandardCharsets.UTF_8))));
    }

    @Test
    void aSecretStaysOutOfItsDescription() {
        assertFalse(new LifelineLine.GameSecret(SECRET).toString().contains(SECRET));
        assertFalse(new LifelineLine.ServerSecret(SECRET).toString().contains(SECRET));
    }
}
