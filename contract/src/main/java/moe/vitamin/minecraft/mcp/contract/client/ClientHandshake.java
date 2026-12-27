package moe.vitamin.minecraft.mcp.contract.client;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Properties;
import java.util.UUID;
import java.util.stream.Stream;
import moe.vitamin.minecraft.mcp.contract.LocalHandshake;

public record ClientHandshake(
        String instanceId,
        int port,
        String token,
        int wire,
        String modVersion,
        String minecraftVersion) {

    private static final String FOLDER = "clients";
    private static final String SUFFIX = ".properties";

    public ClientHandshake {
        if (!UUID.fromString(instanceId).toString().equals(instanceId)) {
            throw new IllegalArgumentException("instanceId must be a lower-case UUID but was: " + instanceId);
        }
        if (port < 1 || port > 65535) {
            throw new IllegalArgumentException("port out of range: " + port);
        }
        if (Objects.requireNonNull(token, "token").isBlank()) {
            throw new IllegalArgumentException("A handshake without a token is of no use");
        }
        modVersion = modVersion == null ? "" : modVersion;
        minecraftVersion = minecraftVersion == null ? "" : minecraftVersion;
    }

    public static Path directory() {
        return LocalHandshake.directory().resolveSibling(FOLDER);
    }

    public static Path fileFor(String instanceId) {
        return fileFor(directory(), instanceId);
    }

    private static Path fileFor(Path directory, String instanceId) {
        return directory.resolve(UUID.fromString(instanceId) + SUFFIX);
    }

    public void write() throws IOException {
        writeTo(directory());
    }

    public void writeUnder(Path home) throws IOException {
        writeTo(home.resolve(FOLDER));
    }

    private void writeTo(Path directory) throws IOException {
        Path file = fileFor(directory, instanceId);
        OwnerOnly.createDirectory(file.getParent());

        Properties properties = new Properties();
        properties.setProperty("instance-id", instanceId);
        properties.setProperty("port", Integer.toString(port));
        properties.setProperty("token", token);
        properties.setProperty("wire", Integer.toString(wire));
        properties.setProperty("mod-version", modVersion);
        properties.setProperty("minecraft-version", minecraftVersion);

        Path unfinished = OwnerOnly.createTempFile(file.getParent(), instanceId, ".tmp");
        try {
            try (OutputStream out = Files.newOutputStream(unfinished)) {
                properties.store(out, "VitaminMCP client. Contains the auth token; do not share.");
            }
            Files.move(unfinished, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(unfinished);
        }
    }

    public static List<ClientHandshake> readAll() {
        Path directory = directory();
        if (!Files.isDirectory(directory)) {
            return List.of();
        }
        List<ClientHandshake> found = new ArrayList<>();
        try (Stream<Path> files = Files.list(directory)) {
            files.filter(file -> file.getFileName().toString().endsWith(SUFFIX))
                    .sorted()
                    .forEach(file -> read(file).ifPresent(found::add));
        } catch (IOException e) {
            return List.of();
        }
        return List.copyOf(found);
    }

    public static void remove(String instanceId) throws IOException {
        Files.deleteIfExists(fileFor(instanceId));
    }

    public static void removeUnder(Path home, String instanceId) throws IOException {
        Files.deleteIfExists(fileFor(home.resolve(FOLDER), instanceId));
    }

    private static Optional<ClientHandshake> read(Path file) {
        Properties properties = new Properties();
        try (InputStream in = Files.newInputStream(file)) {
            properties.load(in);
            ClientHandshake handshake = new ClientHandshake(
                    properties.getProperty("instance-id", ""),
                    Integer.parseInt(properties.getProperty("port", "")),
                    properties.getProperty("token", ""),
                    Integer.parseInt(properties.getProperty("wire", "")),
                    properties.getProperty("mod-version"),
                    properties.getProperty("minecraft-version"));
            return file.getFileName().toString().equals(handshake.instanceId() + SUFFIX)
                    ? Optional.of(handshake)
                    : Optional.empty();
        } catch (IOException | IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    @Override
    public String toString() {
        return "client " + instanceId + " on port " + port + " (Minecraft " + minecraftVersion + ")";
    }
}
