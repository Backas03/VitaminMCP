package moe.vitamin.minecraft.mcp.contract.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class LaunchTicketTest {

    @TempDir
    Path user;

    private String realHome;

    @BeforeEach
    void redirectHome() {
        realHome = System.getProperty("user.home");
        System.setProperty("user.home", user.toString());
    }

    @AfterEach
    void restoreHome() {
        System.setProperty("user.home", realHome);
    }

    private LaunchTicket ticket() {
        return LaunchTicket.create(50123, 25565, true, user.resolve("elsewhere"));
    }

    @Test
    void canBeTakenOnce() throws IOException {
        LaunchTicket written = ticket();
        written.write();
        assertEquals(user.resolve(".vitaminmcp").resolve("client-launch"), LaunchTicket.directory());

        assertEquals(written, LaunchTicket.take(written.launchId()));

        try (Stream<Path> left = Files.list(LaunchTicket.directory())) {
            assertEquals(List.of(), left.toList());
        }
        assertThrows(NoSuchFileException.class, () -> LaunchTicket.take(written.launchId()));
    }

    @Test
    void oneStartNeverTouchesTheTicketOfAnother() throws IOException {
        LaunchTicket first = ticket();
        LaunchTicket second = ticket();
        first.write();
        second.write();

        LaunchTicket.remove(first.launchId());

        assertThrows(NoSuchFileException.class, () -> LaunchTicket.take(first.launchId()));
        assertEquals(second, LaunchTicket.take(second.launchId()));
    }

    @Test
    void aTicketThatCannotBeUsedIsGoneAfterwardsAsWell() throws IOException {
        LaunchTicket written = ticket();
        written.write();
        Path file = LaunchTicket.fileFor(written.launchId());
        String whole = Files.readString(file);

        List<String> damaged = List.of(
                "", whole.replaceAll("(?m)^server-secret=.*$", ""), whole.replaceAll("(?m)^control=.*$", "control=yes"),
                whole.replaceAll("(?m)^launch-id=.*$", "launch-id=" + UUID.randomUUID()),
                whole + "#" + "x".repeat(20_000));
        for (String content : damaged) {
            Files.writeString(file, content);
            IOException refused = assertThrows(IOException.class, () -> LaunchTicket.take(written.launchId()));
            assertFalse(refused.toString().contains(written.gameSecret()));
            assertFalse(Files.exists(file));
        }
    }

    @Test
    void leftOversAreClearedAndNothingElse() throws IOException {
        LaunchTicket.removeAll();
        ticket().write();
        ticket().write();
        Files.writeString(LaunchTicket.directory().resolve("ticket-" + UUID.randomUUID() + "1.tmp"), "cut off");
        PersonStop.write(Instant.now());

        LaunchTicket.removeAll();

        try (Stream<Path> left = Files.list(LaunchTicket.directory())) {
            assertEquals(List.of(PersonStop.file()), left.toList());
        }
    }

    @Test
    void hasNoPlaceWithoutAFullHomePath() {
        System.setProperty("user.home", "here");
        assertThrows(IllegalStateException.class, LaunchTicket::directory);

        System.clearProperty("user.home");
        assertThrows(IllegalStateException.class, LaunchTicket::directory);
    }

    @Test
    void keepsItsSecretsApartAndToItself() {
        LaunchTicket ticket = ticket();

        assertNotEquals(ticket.gameSecret(), ticket.serverSecret());
        assertTrue(ticket.isGameSecret(ticket.gameSecret()));
        assertFalse(ticket.isGameSecret(ticket.serverSecret()));
        assertTrue(ticket.isServerSecret(ticket.serverSecret()));
        assertFalse(ticket.isServerSecret(null));
        assertFalse(ticket.toString().contains(ticket.gameSecret()));
        assertFalse(ticket.toString().contains(ticket.serverSecret()));
        assertThrows(IllegalArgumentException.class, () -> new LaunchTicket(
                UUID.randomUUID(), 1, ticket.gameSecret(), ticket.gameSecret(), 1, false, user));
        assertThrows(IllegalArgumentException.class, () -> new LaunchTicket(
                UUID.randomUUID(), 1, ticket.gameSecret(), ticket.serverSecret(), 1, false, Path.of("here")));
    }

    @Test
    void aStopByThePersonHoldsForAMinute() throws IOException {
        Instant now = Instant.ofEpochMilli(1766700000000L);
        assertEquals(Optional.empty(), PersonStop.last());
        assertEquals(Duration.ZERO, PersonStop.left(now));

        PersonStop.write(now.minusSeconds(50));
        PersonStop.write(now.minusSeconds(20));

        assertEquals(Optional.of(now.minusSeconds(20)), PersonStop.last());
        assertEquals(Duration.ofSeconds(40), PersonStop.left(now));
        assertEquals(Duration.ZERO, PersonStop.left(now.plusSeconds(40)));
        assertEquals(Duration.ofSeconds(60), PersonStop.left(now.minusSeconds(30)));
        assertEquals(Duration.ZERO, PersonStop.left(now.minusSeconds(3600)));
    }

    @Test
    void aDamagedStopCountsFromWhenItWasWritten() throws IOException {
        PersonStop.write(Instant.EPOCH);
        Files.writeString(PersonStop.file(), "soon");

        assertTrue(PersonStop.left(Instant.now()).compareTo(Duration.ofSeconds(30)) > 0);
    }
}
