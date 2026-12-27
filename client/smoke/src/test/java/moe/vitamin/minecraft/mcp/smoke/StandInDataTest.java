package moe.vitamin.minecraft.mcp.smoke;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class StandInDataTest {

    @TempDir
    Path folder;

    private StandInData standIn() {
        return new StandInData(folder.resolve("MultiMC"));
    }

    @Test
    void readsHowEachGameEnded() throws IOException {
        Files.writeString(folder.resolve("stand-in.games"), "started 11\nended 11 0\nstarted 12\n");

        assertEquals(List.of(new StandInData.Game(11, 0), new StandInData.Game(12, null)), standIn().games());
        assertFalse(standIn().games().getFirst().alive());
    }

    @Test
    void changesOneSettingAndKeepsTheOthers() throws IOException {
        Files.writeString(folder.resolve("stand-in.json"), "{\"main\":\"here\"}");

        standIn().set("form", "server");

        assertEquals(Map.of("main", "here", "form", "server"),
                Json.object(Json.parse(Files.readString(folder.resolve("stand-in.json")))));
    }

    @Test
    void refusesToGuessBetweenTwoInstances() throws IOException {
        Files.createDirectories(folder.resolve("instances/vitaminmcp-a"));
        Files.createDirectories(folder.resolve("instances/vitaminmcp-b"));

        assertThrows(SmokeException.class, () -> standIn().instance());
    }
}
