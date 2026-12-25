package moe.vitamin.minecraft.mcp.smoke;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Properties;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.stream.Stream;

final class Handshakes {

    private Handshakes() {
    }

    static RunningClient await(Path home, Set<String> known, Duration timeout, Process process) {
        BooleanSupplier alive = () -> process == null || process.isAlive();
        return Await.until("a client to answer on the port in its handshake under " + home.resolve("clients"),
                timeout, () -> {
                    if (!alive.getAsBoolean()) {
                        throw new SmokeException("the client process exited before writing its handshake");
                    }
                    return find(home, known, process);
                });
    }

    private static RunningClient find(Path home, Set<String> known, Process process) {
        Path directory = home.resolve("clients");
        if (!Files.isDirectory(directory)) {
            return null;
        }
        List<Path> files;
        try (Stream<Path> listed = Files.list(directory)) {
            files = listed.filter(file -> file.getFileName().toString().endsWith(".properties")).sorted().toList();
        } catch (IOException e) {
            throw new SmokeException("cannot list " + directory + ": " + e);
        }
        for (Path file : files) {
            RunningClient client = connect(file, known, process);
            if (client != null) {
                return client;
            }
        }
        return null;
    }

    private static RunningClient connect(Path file, Set<String> known, Process process) {
        Properties properties = new Properties();
        try (InputStream in = Files.newInputStream(file)) {
            properties.load(in);
        } catch (IOException e) {
            return null;
        }
        String instanceId = properties.getProperty("instance-id", "");
        String token = properties.getProperty("token", "");
        String port = properties.getProperty("port", "");
        if (instanceId.isBlank() || token.isBlank() || port.isBlank()
                || known.contains(instanceId)
                || !file.getFileName().toString().equals(instanceId + ".properties")) {
            return null;
        }
        if (!"1".equals(properties.getProperty("wire"))) {
            throw new SmokeException(file + " speaks wire " + properties.getProperty("wire") + ", this driver 1");
        }
        ClientControl control = new ClientControl(Integer.parseInt(port), token);
        try {
            if (instanceId.equals(control.hello().get("instanceId"))) {
                return new RunningClient(control, instanceId, process);
            }
        } catch (Refused refused) {
            control.close();
            throw refused;
        } catch (SmokeException unreachable) {
            control.close();
            return null;
        }
        control.close();
        return null;
    }
}
