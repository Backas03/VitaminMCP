package moe.vitamin.minecraft.mcp.contract.client;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

public final class PersonStop {

    public static final Duration HOLDS = Duration.ofSeconds(60);

    private PersonStop() {
    }

    public static Path file() {
        return LaunchTicket.directory().resolve("person-stop");
    }

    public static void write(Instant at) throws IOException {
        Path file = file();
        OwnerOnly.createDirectory(file.getParent());
        Path unfinished = OwnerOnly.createTempFile(file.getParent(), "person-stop", ".tmp");
        try {
            Files.writeString(unfinished, Long.toString(at.toEpochMilli()));
            Files.move(unfinished, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(unfinished);
        }
    }

    public static Optional<Instant> last() throws IOException {
        Path file = file();
        try {
            String text = new String(Files.readAllBytes(file), StandardCharsets.UTF_8).strip();
            try {
                return Optional.of(Instant.ofEpochMilli(Long.parseLong(text)));
            } catch (NumberFormatException damaged) {
                return Optional.of(Files.getLastModifiedTime(file).toInstant());
            }
        } catch (NoSuchFileException never) {
            return Optional.empty();
        }
    }

    public static Duration left(Instant now) throws IOException {
        return last()
                .filter(at -> !at.isAfter(now.plus(HOLDS)))
                .map(at -> Duration.between(now, at.plus(HOLDS)))
                .filter(Duration::isPositive)
                .map(left -> left.compareTo(HOLDS) > 0 ? HOLDS : left)
                .orElse(Duration.ZERO);
    }
}
