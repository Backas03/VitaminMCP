package moe.vitamin.minecraft.mcp.smoke;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.jar.Attributes;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SmokeMainTest {

    @TempDir
    Path directory;

    private final Spec spec = Screens.spec();

    private Map<String, String> properties(Path out) throws IOException {
        Map<String, String> properties = new HashMap<>();
        properties.put("mc", "1.21.8");
        properties.put("commands", "stdin");
        properties.put("shots", "2");
        properties.put("eula", "true");
        properties.put("marker.out", out.toString());
        properties.put("server.jar", serverJar().toString());
        properties.put("server.dir", directory.resolve("server").toString());
        properties.put("server.java", Path.of(System.getProperty("java.home"), "bin", "java").toString());
        return properties;
    }

    private Path serverJar() throws IOException {
        Path jar = directory.resolve("fake-server.jar");
        Manifest manifest = new Manifest();
        manifest.getMainAttributes().put(Attributes.Name.MANIFEST_VERSION, "1.0");
        manifest.getMainAttributes().put(Attributes.Name.MAIN_CLASS, FakeServerProcess.class.getName());
        String entry = FakeServerProcess.class.getName().replace('.', '/') + ".class";
        try (JarOutputStream out = new JarOutputStream(Files.newOutputStream(jar), manifest);
                var bytes = FakeServerProcess.class.getClassLoader().getResourceAsStream(entry)) {
            out.putNextEntry(new JarEntry(entry));
            bytes.transferTo(out);
        }
        return jar;
    }

    private static String shownBy(Path log) {
        try {
            String text = Files.readString(log);
            return text.lastIndexOf("minecraft:pink_concrete\n") > text.lastIndexOf("minecraft:cyan_concrete\n")
                    ? "a" : "b";
        } catch (IOException e) {
            throw new AssertionError(e);
        }
    }

    @Test
    void drivesAServerItStartedAndFindsTheClientThroughItsHandshake() throws IOException {
        Path out = directory.resolve("out");
        try (FakeClient client = new FakeClient(number -> Screens.normal(shownBy(out.resolve("server.log"))))) {
            client.announce(out.resolve("home"));
            Settings settings = Settings.from(spec, properties(out)::get);
            assertEquals(0, SmokeMain.smoke(spec, settings));
            assertEquals(1, client.quits);
        }
        assertEquals("fake renderer", Json.at(Json.parse(Files.readString(out.resolve("smoke.json"))), "renderer"));
        assertEquals(0L, Json.at(Json.parse(Files.readString(out.resolve("judge.json"))), "exitCode"));
        assertTrue(Files.readString(out.resolve("server.log")).contains("Stopping the server"));
    }

    @Test
    void joinsWithASecondGameAndSaysSoWhenTheServerStalledTheFirst() throws IOException {
        Path out = directory.resolve("out");
        Files.writeString(Files.createDirectories(directory.resolve("server")).resolve("says.txt"),
                ServerLines.stalls("MarkerClient") + "\n");
        PrintStream before = System.out;
        ByteArrayOutputStream printed = new ByteArrayOutputStream();
        try (FakeClient first = new FakeClient(number -> Screens.titleScreen());
                FakeClient second = new FakeClient(number -> Screens.normal(shownBy(out.resolve("server.log"))))) {
            first.inWorld = false;
            first.phase = "disconnected";
            first.onQuit = () -> second.announce(out.resolve("home"));
            first.announce(out.resolve("home"));
            System.setOut(new PrintStream(printed, true, StandardCharsets.UTF_8));
            assertEquals(0, SmokeMain.smoke(spec, Settings.from(spec, properties(out)::get)));
            assertEquals(List.of(1, 1), List.of(first.quits, second.quits));
        } finally {
            System.setOut(before);
        }
        Object report = Json.parse(Files.readString(out.resolve("smoke.json")));
        assertEquals(Map.of("check", "capture", "reason", ServerLines.stalls("MarkerClient")),
                Json.at(report, Stall.NOTE));
        assertEquals("fake renderer", Json.at(report, "renderer"));
        assertEquals(List.of("::warning::capture: started the game once more after "
                        + ServerLines.stalls("MarkerClient")),
                printed.toString(StandardCharsets.UTF_8).lines()
                        .filter(line -> line.startsWith("::warning::")).toList());
    }

    @Test
    void refusesAVersionOutsideTheSpec() throws IOException {
        Map<String, String> properties = properties(directory.resolve("out"));
        properties.put("mc", "1.20.4");
        assertThrows(IllegalArgumentException.class, () -> Settings.from(spec, properties::get));
    }

    @Test
    void refusesAttachWithoutTheJarsItNeeds() throws IOException {
        Map<String, String> properties = properties(directory.resolve("out"));
        properties.put("checks", "attach");
        properties.put("mcp.jar", "mcp.jar");
        assertThrows(IllegalArgumentException.class, () -> Settings.from(spec, properties::get));
        properties.put("agent.jar", "agent.jar");
        assertEquals(Settings.Check.ATTACH, Settings.from(spec, properties::get).check());
    }

    @Test
    void refusesPairingWithoutVelocity() throws IOException {
        Map<String, String> properties = properties(directory.resolve("out"));
        properties.put("checks", "pairing");
        properties.put("client.dir", directory.toString());
        properties.put("mcp.jar", "mcp.jar");
        properties.put("agent.jar", "agent.jar");
        assertThrows(IllegalArgumentException.class, () -> Settings.from(spec, properties::get));
        properties.put("velocity.jar", "velocity.jar");
        assertEquals(Settings.Check.PAIRING, Settings.from(spec, properties::get).check());
    }

    @Test
    void refusesDiagnoseWithoutTheTestPlugin() throws IOException {
        Map<String, String> properties = properties(directory.resolve("out"));
        properties.put("checks", "diagnose");
        properties.put("client.dir", directory.toString());
        properties.put("mcp.jar", "mcp.jar");
        properties.put("agent.jar", "agent.jar");
        assertThrows(IllegalArgumentException.class, () -> Settings.from(spec, properties::get));
        properties.put("test.plugin.jar", "plugin.jar");
        assertEquals(Settings.Check.DIAGNOSE, Settings.from(spec, properties::get).check());
    }

    @Test
    void refusesActWithoutTheTestPlugin() throws IOException {
        Map<String, String> properties = properties(directory.resolve("out"));
        properties.put("checks", "act");
        properties.put("client.dir", directory.toString());
        properties.put("mcp.jar", "mcp.jar");
        properties.put("agent.jar", "agent.jar");
        assertThrows(IllegalArgumentException.class, () -> Settings.from(spec, properties::get));
        properties.put("test.plugin.jar", "plugin.jar");
        assertEquals(Settings.Check.ACT, Settings.from(spec, properties::get).check());
    }

    @Test
    void refusesRefusalsWithoutTheMcpJar() throws IOException {
        Map<String, String> properties = properties(directory.resolve("out"));
        properties.put("checks", "refusals");
        properties.put("client.dir", directory.toString());
        assertThrows(IllegalArgumentException.class, () -> Settings.from(spec, properties::get));
        properties.put("mcp.jar", "mcp.jar");
        assertEquals(Settings.Check.REFUSALS, Settings.from(spec, properties::get).check());
    }

    @Test
    void refusesChecksThatStartServersOverTheAgentTransport() throws IOException {
        Map<String, String> properties = properties(directory.resolve("out"));
        properties.put("checks", "refusals");
        properties.put("client.dir", directory.toString());
        properties.put("commands", "agent");
        assertThrows(IllegalArgumentException.class, () -> Settings.from(spec, properties::get));
    }

    @Test
    void refusesAnUnknownCheck() throws IOException {
        Map<String, String> properties = properties(directory.resolve("out"));
        properties.put("checks", "everything");
        assertThrows(IllegalArgumentException.class, () -> Settings.from(spec, properties::get));
    }

    @Test
    void measuresTheMemoryOfARunningProcess() {
        assertTrue(ProcessMemory.bytes(ProcessHandle.current().pid()) > 0);
    }
}
