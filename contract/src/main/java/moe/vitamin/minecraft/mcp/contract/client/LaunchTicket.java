package moe.vitamin.minecraft.mcp.contract.client;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Objects;
import java.util.Properties;
import java.util.UUID;
import java.util.regex.Pattern;

public record LaunchTicket(
        UUID launchId,
        int lifelinePort,
        String gameSecret,
        String serverSecret,
        int serverPort,
        boolean control,
        Path home) {

    private static final String PREFIX = "ticket-";
    private static final String SUFFIX = ".properties";
    private static final int LARGEST = 16 * 1024;

    public LaunchTicket {
        Objects.requireNonNull(launchId, "launchId");
        port("lifelinePort", lifelinePort);
        port("serverPort", serverPort);
        checkSecret(gameSecret);
        checkSecret(serverSecret);
        if (gameSecret.equals(serverSecret)) {
            throw new IllegalArgumentException("Both secrets are the same");
        }
        if (!Objects.requireNonNull(home, "home").isAbsolute()) {
            throw new IllegalArgumentException("home must be a full path but was: " + home);
        }
    }

    public static LaunchTicket create(int lifelinePort, int serverPort, boolean control, Path home) {
        return new LaunchTicket(
                UUID.randomUUID(), lifelinePort, newSecret(), newSecret(), serverPort, control,
                home.toAbsolutePath());
    }

    public static Path directory() {
        Path home = Path.of(System.getProperty("user.home", ""));
        if (!home.isAbsolute()) {
            throw new IllegalStateException("user.home must be a full path but was: " + home);
        }
        return home.resolve(".vitaminmcp").resolve("client-launch");
    }

    public static Path fileFor(UUID launchId) {
        return directory().resolve(PREFIX + launchId + SUFFIX);
    }

    public void write() throws IOException {
        Path file = fileFor(launchId);
        OwnerOnly.createDirectory(file.getParent());

        Properties properties = new Properties();
        properties.setProperty("launch-id", launchId.toString());
        properties.setProperty("lifeline-port", Integer.toString(lifelinePort));
        properties.setProperty("game-secret", gameSecret);
        properties.setProperty("server-secret", serverSecret);
        properties.setProperty("server-port", Integer.toString(serverPort));
        properties.setProperty("control", Boolean.toString(control));
        properties.setProperty("home", home.toString());

        Path unfinished = OwnerOnly.createTempFile(file.getParent(), PREFIX + launchId, ".tmp");
        try {
            try (OutputStream out = Files.newOutputStream(unfinished)) {
                properties.store(out, "One start of a VitaminMCP client. Contains secrets; do not share.");
            }
            Files.move(unfinished, file, StandardCopyOption.ATOMIC_MOVE);
        } finally {
            Files.deleteIfExists(unfinished);
        }
    }

    public static LaunchTicket take(UUID launchId) throws IOException {
        Path file = fileFor(launchId);
        byte[] content;
        try (InputStream in = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) {
            content = in.readNBytes(LARGEST + 1);
        }
        Files.delete(file);
        if (content.length > LARGEST) {
            throw new IOException("The ticket for " + launchId + " is too large");
        }
        try {
            LaunchTicket ticket = parse(content);
            if (!ticket.launchId().equals(launchId)) {
                throw new IOException("The ticket for " + launchId + " belongs to another start");
            }
            return ticket;
        } catch (IllegalArgumentException unusable) {
            throw new IOException("The ticket for " + launchId + " cannot be used", unusable);
        }
    }

    public static void remove(UUID launchId) throws IOException {
        Files.deleteIfExists(fileFor(launchId));
    }

    public static void removeAll() throws IOException {
        Path directory = directory();
        if (!Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)) {
            return;
        }
        try (DirectoryStream<Path> tickets = Files.newDirectoryStream(directory, PREFIX + "*")) {
            for (Path ticket : tickets) {
                Files.deleteIfExists(ticket);
            }
        }
    }

    public boolean isGameSecret(String offered) {
        return same(gameSecret, offered);
    }

    public boolean isServerSecret(String offered) {
        return same(serverSecret, offered);
    }

    private static LaunchTicket parse(byte[] content) throws IOException {
        Properties properties = new Properties();
        properties.load(new ByteArrayInputStream(content));
        return new LaunchTicket(
                UUID.fromString(required(properties, "launch-id")),
                Integer.parseInt(required(properties, "lifeline-port")),
                required(properties, "game-secret"),
                required(properties, "server-secret"),
                Integer.parseInt(required(properties, "server-port")),
                switch (required(properties, "control")) {
                    case "true" -> true;
                    case "false" -> false;
                    default -> throw new IllegalArgumentException("control must be true or false");
                },
                Path.of(required(properties, "home")));
    }

    private static String required(Properties properties, String key) {
        String value = properties.getProperty(key);
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(key + " is missing");
        }
        return value;
    }

    private static void port(String name, int port) {
        if (port < 1 || port > 65535) {
            throw new IllegalArgumentException(name + " out of range: " + port);
        }
    }

    static void checkSecret(String secret) {
        if (!Pattern.matches("[A-Za-z0-9_-]{32,128}", Objects.requireNonNull(secret, "secret"))) {
            throw new IllegalArgumentException("Not a secret of the lifeline");
        }
    }

    private static String newSecret() {
        byte[] bytes = new byte[32];
        new SecureRandom().nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static boolean same(String expected, String offered) {
        return offered != null && MessageDigest.isEqual(
                expected.getBytes(StandardCharsets.UTF_8), offered.getBytes(StandardCharsets.UTF_8));
    }

    @Override
    public String toString() {
        return "launch " + launchId + " to 127.0.0.1:" + serverPort + (control ? " with control" : "");
    }
}
