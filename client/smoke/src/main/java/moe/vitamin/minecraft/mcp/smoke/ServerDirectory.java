package moe.vitamin.minecraft.mcp.smoke;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

final class ServerDirectory {

    private ServerDirectory() {
    }

    static void prepare(Path directory, String address, boolean acceptEula) throws IOException {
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
            Files.write(properties, List.of(
                    "server-ip=127.0.0.1",
                    "server-port=" + address.substring(address.lastIndexOf(':') + 1),
                    "online-mode=false",
                    "level-type=minecraft\\:flat",
                    "difficulty=peaceful",
                    "spawn-protection=0",
                    "allow-flight=true",
                    "view-distance=6",
                    "simulation-distance=4"));
        }
    }
}
