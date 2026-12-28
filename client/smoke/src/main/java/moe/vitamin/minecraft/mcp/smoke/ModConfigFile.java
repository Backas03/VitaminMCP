package moe.vitamin.minecraft.mcp.smoke;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

record ModConfigFile(Path file) {

    static final String NAME = "vitaminmcp-client.properties";
    static final String PROXY_COMMANDS = "proxy-commands=";

    static ModConfigFile of(Path clientDirectory, String mc, String run) {
        return new ModConfigFile(clientDirectory.resolve("versions").resolve(mc)
                .resolve(run == null ? "run" : run).resolve("config").resolve(NAME));
    }

    void control(boolean enabled) {
        write(enabled, List.of());
    }

    private void write(boolean enabled, List<String> proxyCommands) {
        try {
            Files.createDirectories(file.getParent());
            Files.writeString(file, "allowed-servers=localhost,127.0.0.1,[::1]\ncontrol=" + enabled + "\n"
                    + (proxyCommands.isEmpty() ? "" : PROXY_COMMANDS + String.join(",", proxyCommands) + "\n"));
        } catch (IOException e) {
            throw new SmokeException("cannot write " + file + ": " + e);
        }
    }

    void apply(boolean enabled, RunningClient client, Scene.Patience patience) {
        apply(enabled, List.of(), client, patience);
    }

    void apply(boolean enabled, List<String> proxyCommands, RunningClient client, Scene.Patience patience) {
        write(enabled, proxyCommands);
        Await.until("hello to say control is " + enabled, patience.answers(),
                () -> Boolean.valueOf(enabled).equals(client.control().hello().get("control")) ? true : null);
    }
}
