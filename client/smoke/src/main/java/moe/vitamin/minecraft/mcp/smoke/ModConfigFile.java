package moe.vitamin.minecraft.mcp.smoke;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

record ModConfigFile(Path file) {

    static final String NAME = "vitaminmcp-client.properties";

    static ModConfigFile of(Path clientDirectory, String mc, String run) {
        return new ModConfigFile(clientDirectory.resolve("versions").resolve(mc)
                .resolve(run == null ? "run" : run).resolve("config").resolve(NAME));
    }

    void control(boolean enabled) {
        try {
            Files.createDirectories(file.getParent());
            Files.writeString(file, "allowed-servers=localhost,127.0.0.1,[::1]\ncontrol=" + enabled + "\n");
        } catch (IOException e) {
            throw new SmokeException("cannot write " + file + ": " + e);
        }
    }

    void apply(boolean enabled, RunningClient client, Scene.Patience patience) {
        control(enabled);
        Await.until("hello to say control is " + enabled, patience.answers(),
                () -> Boolean.valueOf(enabled).equals(client.control().hello().get("control")) ? true : null);
    }
}
