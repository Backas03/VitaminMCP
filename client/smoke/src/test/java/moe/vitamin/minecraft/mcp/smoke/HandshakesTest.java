package moe.vitamin.minecraft.mcp.smoke;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class HandshakesTest {

    @TempDir
    Path home;

    private static final Duration SHORT = Duration.ofMillis(300);

    private void stale(String instanceId, int port) throws IOException {
        Files.writeString(Files.createDirectories(home.resolve("clients")).resolve(instanceId + ".properties"),
                "instance-id=" + instanceId + "\nport=" + port + "\ntoken=" + FakeClient.TOKEN + "\nwire=1\n");
    }

    @Test
    void connectsToTheClientWhoseHelloRepeatsItsInstanceId() throws IOException {
        try (FakeClient client = new FakeClient(number -> Screens.titleScreen())) {
            stale(UUID.randomUUID().toString(), client.port());
            client.announce(home);
            assertEquals(client.instanceId, Handshakes.await(home, Set.of(), SHORT, null).instanceId());
        }
    }

    @Test
    void passesOverAClientItAlreadyHas() throws IOException {
        try (FakeClient first = new FakeClient(number -> Screens.titleScreen());
                FakeClient second = new FakeClient(number -> Screens.titleScreen())) {
            first.announce(home);
            second.announce(home);
            assertEquals(second.instanceId,
                    Handshakes.await(home, Set.of(first.instanceId), SHORT, null).instanceId());
        }
    }

    @Test
    void givesUpWhenNoHandshakeAnswers() throws IOException {
        SmokeException failure = assertThrows(SmokeException.class,
                () -> Handshakes.await(home, Set.of(), SHORT, null));
        assertTrue(failure.getMessage().contains("handshake"), failure.getMessage());
    }

    @Test
    void startsTheClientWithTheGradleContractOfTheSpec() {
        Spec spec = Screens.spec();
        Settings settings = Settings.from(spec, java.util.Map.of("mc", "1.21.8", "commands", "stdin",
                "marker.out", home.toString(), "server.jar", "s.jar", "server.dir", "d",
                "client.dir", home.toString())::get);
        String command = String.join(" ", GradleLauncher.command(
                settings, new Launch("two", "Name", "127.0.0.1:1", null, "192.0.2.1"), false));
        assertTrue(command.contains(":1.21.8:markerClient"), command);
        assertTrue(command.contains("-Pmarker.home=" + settings.home()), command);
        assertTrue(command.contains("-Pmarker.run=two -Pmarker.username=Name -Pmarker.allowed=192.0.2.1"), command);
        assertTrue(!command.contains("marker.pack") && !command.contains("token"), command);
    }
}
