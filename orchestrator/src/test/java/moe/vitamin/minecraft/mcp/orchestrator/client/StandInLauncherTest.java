package moe.vitamin.minecraft.mcp.orchestrator.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import moe.vitamin.minecraft.mcp.contract.client.LaunchAddress;
import moe.vitamin.minecraft.mcp.contract.client.PersonStop;
import moe.vitamin.minecraft.mcp.orchestrator.client.ClientLauncher.Phase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

@Timeout(120)
class StandInLauncherTest {

    @TempDir
    Path temporary;

    private StandInStage stage;

    @BeforeEach
    void setUp() throws IOException {
        stage = new StandInStage(temporary, false, StandIn::startDirectly);
    }

    @AfterEach
    void tearDown() throws Exception {
        stage.close();
    }

    @Test
    void aLauncherThatWasClosedStaysOpenAfterTheGame() throws Exception {
        stage.play();

        List<String> asked = stage.written("asked").lines().toList();
        assertEquals(List.of("--launch", "vitaminmcp-1.21.8-fabric-0.20.1", "--server"), asked.subList(0, 3));
        assertTrue(LaunchAddress.launchId(asked.get(3)).isPresent());
        assertEquals(4, asked.size());
        ProcessHandle open = stage.running("launcher.pid").orElseThrow();
        ProcessHandle game = stage.running("game.pid").orElseThrow();

        assertEquals(Phase.STOPPED, stage.launcher.stop().phase());

        game.onExit().get(10, TimeUnit.SECONDS);
        assertTrue(open.isAlive());
        assertEquals(Optional.empty(), PersonStop.last());
    }

    @Test
    void aLauncherThatIsOpenTakesTheRequest() throws Exception {
        Process resident = stage.start(StandIn.gameClassPath(), "resident");
        stage.written("resident.pid");

        stage.play();

        stage.ends("launcher.pid");
        stage.launcher.close();
        stage.ends("game.pid");
        assertTrue(resident.isAlive());
    }

    @Test
    void aKilledServerTakesTheGameAlongAndFreesTheLock() throws Exception {
        Process server = stage.start(StandIn.serverClassPath(), "server", "directly");
        stage.written("server.playing");
        ProcessHandle open = stage.running("launcher.pid").orElseThrow();
        ProcessHandle game = stage.running("game.pid").orElseThrow();
        LaunchException busy = assertThrows(LaunchException.class, () -> stage.launcher.begin(stage.request()));
        assertEquals(LaunchError.BUSY, busy.error());

        server.destroyForcibly();

        game.onExit().get(10, TimeUnit.SECONDS);
        assertTrue(server.waitFor(20, TimeUnit.SECONDS));
        assertTrue(open.isAlive());
        assertEquals(Phase.WAITING_FOR_LAUNCHER, stage.launcher.begin(stage.request()).phase());
    }
}
