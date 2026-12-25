package moe.vitamin.minecraft.mcp.smoke;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

final class ServerDirectory {

    private ServerDirectory() {
    }

    static void prepare(Path directory, String address, boolean acceptEula) throws IOException {
        prepare(directory, address, acceptEula, List.of());
    }

    static void prepare(Path directory, String address, boolean acceptEula, List<String> extra)
            throws IOException {
        Files.createDirectories(directory);
        Path eula = directory.resolve("eula.txt");
        if (acceptEula) {
            Files.writeString(eula, "eula=true\n");
        } else if (!Files.isRegularFile(eula) || !Files.readAllLines(eula).contains("eula=true")) {
            throw new SmokeException("the Minecraft EULA is not accepted in " + eula
                    + "; pass -Peula=true only where you accept https://aka.ms/MinecraftEULA");
        }
        Path properties = directory.resolve("server.properties");
        if (!Files.exists(properties)) {
            List<String> lines = new ArrayList<>(List.of(
                    "server-ip=127.0.0.1",
                    "server-port=" + address.substring(address.lastIndexOf(':') + 1),
                    "online-mode=false",
                    "level-type=minecraft\\:flat",
                    "difficulty=peaceful",
                    "spawn-protection=0",
                    "allow-flight=true",
                    "view-distance=6",
                    "simulation-distance=4"));
            lines.addAll(extra);
            Files.write(properties, lines);
        }
    }

    static void installAgent(Path directory, Path jar, int port, String token) throws IOException {
        Path plugins = Files.createDirectories(directory.resolve("plugins"));
        Files.copy(jar, plugins.resolve("VitaminMCP.jar"), StandardCopyOption.REPLACE_EXISTING);
        Files.write(Files.createDirectories(plugins.resolve("VitaminMCP")).resolve("config.yml"), List.of(
                "bind-address: \"127.0.0.1\"",
                "port: " + Guard.port(port),
                "auth-token: \"" + token + "\"",
                "local-handshake: true",
                "read-only: false"));
    }

    static void velocity(Path directory, int port, Map<String, Integer> backends, String start)
            throws IOException {
        Files.createDirectories(directory);
        List<String> lines = new ArrayList<>(List.of(
                "config-version = \"2.8\"",
                "bind = \"127.0.0.1:" + Guard.port(port) + "\"",
                "online-mode = false",
                "force-key-authentication = false",
                "player-info-forwarding-mode = \"NONE\"",
                "",
                "[servers]"));
        backends.forEach((name, backend) -> lines.add(name + " = \"127.0.0.1:" + Guard.port(backend) + "\""));
        lines.add("try = [\"" + start + "\"]");
        lines.addAll(List.of(
                "",
                "[forced-hosts]",
                "",
                "[advanced]",
                "login-ratelimit = 0",
                "",
                "[query]",
                "enabled = false",
                "",
                "[metrics]",
                "enabled = false"));
        Files.write(directory.resolve("velocity.toml"), lines);
    }
}
