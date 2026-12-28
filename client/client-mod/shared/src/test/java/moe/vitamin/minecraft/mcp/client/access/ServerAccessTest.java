package moe.vitamin.minecraft.mcp.client.access;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.common.net.InetAddresses;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import moe.vitamin.minecraft.mcp.client.access.Visit.Access;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ServerAccessTest {

    private static final InetSocketAddress HERE = server("127.0.0.1", 25565);
    private static final InetSocketAddress ELSEWHERE = server("192.0.2.7", 25565);

    @TempDir
    Path game;

    private final Map<String, List<InetAddress>> names =
            new HashMap<>(Map.of("dev.example.com", List.of(ELSEWHERE.getAddress())));

    private Path file;
    private long edits;

    @BeforeEach
    void choosePath() {
        file = game.resolve("config").resolve(ModConfig.FILE_NAME);
    }

    @Test
    void allowsThisMachineUntilTheUserSaysOtherwise() {
        ServerAccess access = access(Runnable::run);
        assertTrue(Files.isRegularFile(file));
        assertEquals(Access.ALLOWED, access.enter(HERE, HERE).access());
        assertEquals(Access.NOT_LISTED, access.enter(ELSEWHERE, ELSEWHERE).access());
        assertFalse(access.control());
    }

    @Test
    void neverAllowsAConnectionThatSomethingRelays() throws IOException {
        String everything = "allowed-servers=localhost,192.0.2.7,dev.example.com\n";
        write(everything);
        List<Runnable> lookups = new ArrayList<>();
        ServerAccess access = access(lookups::add);
        InetSocketAddress unresolved = InetSocketAddress.createUnresolved("localhost", 25565);
        for (InetSocketAddress[] pair : new InetSocketAddress[][] {{ELSEWHERE, HERE}, {HERE, ELSEWHERE},
                {ELSEWHERE, server("127.0.0.1", 1080)}, {HERE, server("127.0.0.1", 1080)}, {null, HERE},
                {unresolved, HERE}, {HERE, unresolved}}) {
            Visit visit = access.enter(pair[0], pair[1]);
            assertEquals(Access.RELAYED, visit.access(), pair[0] + " " + pair[1]);
            write(everything);
            access.refresh();
            visit.judged(Access.ALLOWED);
            assertEquals(Access.RELAYED, visit.access(), pair[0] + " " + pair[1]);
        }
        assertEquals(List.of(), lookups);
    }

    @Test
    void permitsAServerOnlyWhileTheListIsTheOneItWasLookedUpIn() throws IOException {
        write("allowed-servers=localhost:25565,dev.example.com\n");
        ServerAccess access = access(Runnable::run);
        BooleanSupplier here = access.permission(HERE);
        BooleanSupplier named = access.permission(ELSEWHERE);
        assertTrue(here.getAsBoolean());
        assertTrue(named.getAsBoolean());
        assertFalse(access.permission(server("127.0.0.1", 25566)).getAsBoolean());
        assertFalse(access.permission(server("192.0.2.8", 25565)).getAsBoolean());

        write("allowed-servers=localhost:25565,dev.example.com\ncontrol=true\n");
        assertFalse(access.control());
        access.reread();
        assertTrue(access.control());
        assertTrue(here.getAsBoolean());

        write("allowed-servers=localhost:25565\n");
        access.reread();
        assertFalse(here.getAsBoolean());
        assertFalse(named.getAsBoolean());
        assertTrue(access.permission(HERE).getAsBoolean());
        assertFalse(access.permission(ELSEWHERE).getAsBoolean());

        write("allowed-servers=localhost\ncontrol=maybe\n");
        access.reread();
        assertFalse(access.permission(HERE).getAsBoolean());
    }

    @Test
    void appliesAnEditedListToTheServerThePlayerIsOn() throws IOException {
        ServerAccess access = access(Runnable::run);
        Visit visit = access.enter(HERE, HERE);
        write("allowed-servers=localhost:25566\n");
        assertEquals(Access.ALLOWED, visit.access());
        access.refresh();
        assertEquals(Access.NOT_LISTED, visit.access());

        write("allowed-servers=localhost:25565\ncontrol=true\n");
        access.refresh();
        assertEquals(Access.ALLOWED, visit.access());
        assertTrue(access.control());
    }

    @Test
    void appliesAnEditedListToTheServersThePlayerHasLeft() throws IOException {
        write("allowed-servers=192.0.2.7");
        ServerAccess access = access(Runnable::run);
        Visit left = access.enter(ELSEWHERE, ELSEWHERE);
        Visit relayed = access.enter(HERE, ELSEWHERE);
        Visit now = access.enter(HERE, HERE);
        assertEquals(Access.ALLOWED, left.access());

        write("allowed-servers=localhost");
        access.refresh();
        assertEquals(Access.NOT_LISTED, left.access());
        assertEquals(Access.ALLOWED, now.access());

        write("allowed-servers=localhost,192.0.2.7");
        access.refresh();
        assertEquals(Access.ALLOWED, left.access());
        assertEquals(Access.RELAYED, relayed.access());
    }

    @Test
    void closesTheOldestOfVeryManyServersThePlayerHasLeft() throws IOException {
        ServerAccess access = access(Runnable::run);
        List<Visit> visits = new ArrayList<>();
        for (int i = 0; i < ServerAccess.MOST_LEFT + 2; i++) {
            visits.add(access.enter(HERE, HERE));
        }
        assertEquals(Access.NOT_LISTED, visits.getFirst().access());
        assertEquals(Access.ALLOWED, visits.get(1).access());
        assertEquals(Access.ALLOWED, visits.getLast().access());

        write("allowed-servers=192.0.2.7\n");
        access.refresh();
        assertTrue(visits.stream().allMatch(visit -> visit.access() == Access.NOT_LISTED));
        write("allowed-servers=localhost\n");
        access.refresh();
        assertEquals(Access.NOT_LISTED, visits.getFirst().access());
        assertEquals(Access.ALLOWED, visits.get(1).access());
    }

    @Test
    void keepsAForgottenServerClosedWhenItsNameIsFoundLate() throws IOException {
        write("allowed-servers=dev.example.com\n");
        List<Runnable> lookups = new ArrayList<>();
        ServerAccess access = access(lookups::add);
        List<Visit> visits = new ArrayList<>();
        for (int i = 0; i < ServerAccess.MOST_LEFT + 2; i++) {
            visits.add(access.enter(ELSEWHERE, ELSEWHERE));
        }
        lookups.forEach(Runnable::run);
        assertEquals(Access.NOT_LISTED, visits.getFirst().access());
        assertEquals(Access.ALLOWED, visits.get(1).access());
        assertEquals(Access.ALLOWED, visits.getLast().access());
    }

    @Test
    void readsTheFileOnlyWhenItsTimeOrSizeChanged() throws IOException {
        write("allowed-servers=localhost:25565\n");
        FileTime time = Files.getLastModifiedTime(file);
        ServerAccess access = access(Runnable::run);
        Visit visit = access.enter(HERE, HERE);

        Files.writeString(file, "allowed-servers=localhost:25566\n");
        Files.setLastModifiedTime(file, time);
        access.refresh();
        assertEquals(Access.ALLOWED, visit.access());

        Files.writeString(file, "allowed-servers=localhost:1\n");
        Files.setLastModifiedTime(file, time);
        access.refresh();
        assertEquals(Access.NOT_LISTED, visit.access());
    }

    @Test
    void refusesEverythingWhileTheFileCannotBeUsed() throws IOException {
        ServerAccess access = access(Runnable::run);
        Visit visit = access.enter(HERE, HERE);
        for (String unusable : List.of("", "allowed-servers=localhost,,", "allowed-servers=localhost\ncontrol=maybe")) {
            write(unusable);
            access.refresh();
            assertEquals(Access.NOT_LISTED, visit.access(), unusable);
            write("allowed-servers=localhost\n");
            access.refresh();
            assertEquals(Access.ALLOWED, visit.access());
        }
        Files.delete(file);
        access.refresh();
        assertEquals(Access.LIST_UNREADABLE, visit.access());
        assertEquals(Access.LIST_UNREADABLE, access.enter(HERE, HERE).access());
        assertFalse(Files.exists(file));
    }

    @Test
    void readsAFileAgainThatWasLockedWhenItChanged() throws IOException {
        AtomicBoolean locked = new AtomicBoolean();
        AtomicInteger reads = new AtomicInteger();
        ServerAccess access = new ServerAccess(file, path -> {
            reads.incrementAndGet();
            if (locked.get()) {
                throw new IOException("locked");
            }
            return ModConfig.load(path);
        }, name -> List.of(), Runnable::run);
        Visit visit = access.enter(HERE, HERE);

        write("allowed-servers=localhost:25565\n");
        locked.set(true);
        access.refresh();
        assertEquals(Access.LIST_UNREADABLE, visit.access());
        locked.set(false);
        access.refresh();
        assertEquals(Access.ALLOWED, visit.access());
        assertEquals(3, reads.get());

        write("allowed-servers=localhost,,");
        access.refresh();
        access.refresh();
        assertEquals(Access.NOT_LISTED, visit.access());
        assertEquals(4, reads.get());
    }

    @Test
    void waitsForTheNamesBeforeItAnswers() throws IOException {
        ServerAccess access = access(task -> Thread.ofPlatform().daemon().start(task));
        Visit visit = access.enter(ELSEWHERE, ELSEWHERE);
        write("allowed-servers=dev.example.com\n");
        access.refresh();
        assertEquals(Access.ALLOWED, visit.access());
        write("allowed-servers=dev.example.com:25566\n");
        access.refresh();
        assertEquals(Access.NOT_LISTED, visit.access());
    }

    @Test
    void tellsANameItIsStillLookingUpFromAServerThatIsNotListed() throws IOException {
        write("allowed-servers=dev.example.com\n");
        List<Runnable> lookups = new ArrayList<>();
        ServerAccess access = access(lookups::add);
        Visit visit = access.enter(ELSEWHERE, ELSEWHERE);
        assertEquals(Access.LOOKING_UP, visit.access());
        lookups.removeFirst().run();
        assertEquals(Access.ALLOWED, visit.access());

        Visit other = access.enter(HERE, HERE);
        assertEquals(Access.LOOKING_UP, other.access());
        lookups.removeFirst().run();
        assertEquals(Access.NOT_LISTED, other.access());
    }

    @Test
    void asksAgainForANameThatHadNoAddress() throws IOException {
        write("allowed-servers=dev.example.com,localhost:25566\n");
        List<InetAddress> known = names.remove("dev.example.com");
        ServerAccess access = access(Runnable::run);
        Visit visit = access.enter(ELSEWHERE, ELSEWHERE);
        assertEquals(Access.NAME_UNKNOWN, visit.access());
        access.refresh();
        assertEquals(Access.NAME_UNKNOWN, visit.access());

        names.put("dev.example.com", known);
        access.refresh();
        assertEquals(Access.ALLOWED, visit.access());
    }

    @Test
    void ignoresUnknownNamesThatCouldNotBeThisServer() throws IOException {
        write("allowed-servers=gone.example.com:25566,localhost\n");
        ServerAccess access = access(Runnable::run);
        assertEquals(Access.NOT_LISTED, access.enter(ELSEWHERE, ELSEWHERE).access());
        write("allowed-servers=gone.example.com,localhost\n");
        access.refresh();
        assertEquals(Access.ALLOWED, access.enter(HERE, HERE).access());
        assertEquals(Access.NAME_UNKNOWN, access.enter(ELSEWHERE, ELSEWHERE).access());
    }

    @Test
    void ignoresNamesLookedUpForAListThatIsGone() throws IOException {
        write("allowed-servers=dev.example.com\n");
        List<Runnable> lookups = new ArrayList<>();
        ServerAccess access = access(lookups::add);
        Visit visit = access.enter(ELSEWHERE, ELSEWHERE);
        write("allowed-servers=localhost\n");
        access.refresh();
        assertEquals(1, lookups.size());
        lookups.getFirst().run();
        assertEquals(Access.NOT_LISTED, visit.access());
    }

    private ServerAccess access(Executor lookups) {
        return new ServerAccess(file, name -> names.getOrDefault(name, List.of()), lookups);
    }

    private void write(String text) throws IOException {
        Files.createDirectories(file.getParent());
        Files.writeString(file, text);
        Files.setLastModifiedTime(file, FileTime.fromMillis(1_700_000_000_000L + 1000 * ++edits));
    }

    private static InetSocketAddress server(String address, int port) {
        return new InetSocketAddress(InetAddresses.forString(address), port);
    }
}
