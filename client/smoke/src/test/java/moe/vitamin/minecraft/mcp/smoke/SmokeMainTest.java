package moe.vitamin.minecraft.mcp.smoke;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.jar.Attributes;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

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

    @ParameterizedTest
    @CsvSource({"proxy,velocity.jar,bungee.jar", "proxy-bungee,bungee.jar,velocity.jar"})
    void refusesTheProxyChecksWithoutTheirOwnProxy(String check, String own, String other) throws IOException {
        Map<String, String> properties = properties(directory.resolve("out"));
        properties.put("checks", check);
        properties.put("client.dir", directory.toString());
        properties.put("mcp.jar", "mcp.jar");
        properties.put("agent.jar", "agent.jar");
        properties.put(other, other);
        assertThrows(IllegalArgumentException.class, () -> Settings.from(spec, properties::get));
        properties.put("runner.script", "runner.mjs");
        assertThrows(IllegalArgumentException.class, () -> Settings.from(spec, properties::get));
        properties.put(own, own);
        Settings settings = Settings.from(spec, properties::get);
        Path jar = check.equals("proxy") ? settings.velocityJar() : settings.bungeeJar();
        assertEquals(own, jar.getFileName().toString());
        assertEquals("runner.mjs", settings.botRunner().getFileName().toString());
        properties.remove("runner.script");
        assertThrows(IllegalArgumentException.class, () -> Settings.from(spec, properties::get));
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

    @ParameterizedTest
    @ValueSource(strings = {"refusals", "control"})
    void refusesTheChecksThatAskTheMcpServerWithoutItsJar(String check) throws IOException {
        Map<String, String> properties = properties(directory.resolve("out"));
        properties.put("checks", check);
        properties.put("client.dir", directory.toString());
        assertThrows(IllegalArgumentException.class, () -> Settings.from(spec, properties::get));
        properties.put("mcp.jar", "mcp.jar");
        assertEquals("mcp.jar", Settings.from(spec, properties::get).mcpJar().getFileName().toString());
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
