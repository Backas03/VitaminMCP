package moe.vitamin.minecraft.mcp.server;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.nio.file.ExtendedOpenOption;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.AclEntry;
import java.nio.file.attribute.AclFileAttributeView;
import java.nio.file.attribute.FileTime;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ShotStoreTest {

    private static final byte[] PNG = {1, 2, 3, 4};
    private static final byte[] JSON = {'{', '}'};

    @TempDir
    Path temp;

    @Test
    void savesNumberedPairsUnderAFolderItNamedItself() throws IOException {
        ShotStore store = new ShotStore(temp.resolve("shots"), Clock.systemUTC(), 1_000, 1_000);

        Path first = store.save(PNG, JSON);
        Path second = store.save(PNG, JSON);

        assertTrue(first.isAbsolute());
        assertEquals("000001.png", first.getFileName().toString());
        assertEquals("000002.png", second.getFileName().toString());
        assertEquals(first.getParent(), second.getParent());
        UUID.fromString(first.getParent().getFileName().toString());
        assertArrayEquals(PNG, Files.readAllBytes(first));
        assertArrayEquals(JSON, Files.readAllBytes(first.resolveSibling("000001.json")));
        try (Stream<Path> files = Files.list(first.getParent())) {
            assertEquals(4, files.count());
        }
    }

    @Test
    void keepsAVideoBesideItsRecordButNotAsAPicture() throws IOException {
        ShotStore store = new ShotStore(temp.resolve("shots"), Clock.systemUTC(), 1_000, 1_000);
        for (String kind : List.of("mp4", "gif")) {
            Path unfinished = Files.write(store.unfinished(), PNG);
            assertOwnerOnly(unfinished, "rw-------");

            Path video = store.keep(unfinished, kind, JSON);

            assertFalse(Files.exists(unfinished));
            assertTrue(video.toString().endsWith("." + kind));
            assertArrayEquals(PNG, Files.readAllBytes(video));
            assertOwnerOnly(video, "rw-------");
            String json = video.toString().replace("." + kind, ".json");
            assertArrayEquals(JSON, Files.readAllBytes(Path.of(json)));
            assertThrows(IllegalArgumentException.class, () -> store.record(video.toString()));
        }
        Path unused = store.unfinished();
        store.discard(unused);
        assertFalse(Files.exists(unused));
        assertEquals("000003.png", store.save(PNG, JSON).getFileName().toString());
    }

    @Test
    void createsEverythingForItsOwnerOnlyAndNarrowsWhatWasThere() throws IOException {
        Path shots = Files.createDirectory(temp.resolve("shots"));
        if (posix()) {
            Files.setPosixFilePermissions(shots, PosixFilePermissions.fromString("rwxr-xr-x"));
        }

        Path shot = new ShotStore(shots, Clock.systemUTC(), 1_000, 1_000).save(PNG, JSON);

        assertOwnerOnly(shots, "rwx------");
        assertOwnerOnly(shot.getParent(), "rwx------");
        assertOwnerOnly(shot, "rw-------");
        assertOwnerOnly(shot.resolveSibling("000001.json"), "rw-------");
    }

    @Test
    void cleansUpOnADaemonThreadBeforeAnythingIsSaved() throws Exception {
        Path shots = temp.resolve("shots");
        Path folder = Files.createDirectories(shots.resolve(UUID.randomUUID().toString()));
        Path expired = old(folder.resolve("000001.png"), 8);
        Path someoneElses = Files.createDirectories(shots.resolve(UUID.randomUUID().toString()));

        Thread thread = new ShotStore(shots, Clock.systemUTC(), 1_000, 1_000).cleanUpInBackground();
        assertTrue(thread.isDaemon());
        thread.join();

        assertFalse(Files.exists(expired));
        assertFalse(Files.exists(folder));
        assertTrue(Files.exists(someoneElses));
    }

    @Test
    void cleaningUpCreatesNothing() throws Exception {
        new ShotStore(temp.resolve("shots"), Clock.systemUTC(), 1_000, 1_000)
                .cleanUpInBackground().join();

        assertFalse(Files.exists(temp.resolve("shots")));
    }

    @Test
    void removesOnlyItsOwnKindOfFileOnceItIsOld() throws IOException {
        Path shots = temp.resolve("shots");
        Path old = Files.createDirectories(shots.resolve(UUID.randomUUID().toString()));
        Path expired = old(old.resolve("000001.png"), 8);
        Path expiredRecord = old(old.resolve("000001.json"), 8);
        Path expiredVideo = old(old.resolve("000003.mp4"), 8);
        Path expiredGif = old(old.resolve("000004.gif"), 8);
        Path unfinished = old(old.resolve("shot-123.tmp"), 8);
        Path unfinishedVideo = old(old.resolve("video-123.tmp"), 8);
        Path recent = old(old.resolve("000002.png"), 6);
        Path foreign = old(old.resolve("notes.txt"), 30);
        Path elsewhere = old(Files.createDirectories(shots.resolve("mine"))
                .resolve("000001.png"), 30);
        Path loose = old(shots.resolve("000001.png"), 30);
        Path emptied = Files.createDirectories(shots.resolve(UUID.randomUUID().toString()));
        old(emptied.resolve("000001.png"), 9);

        new ShotStore(shots, Clock.systemUTC(), 1_000_000, 1_000_000).save(PNG, JSON);

        assertFalse(Files.exists(expired));
        assertFalse(Files.exists(expiredRecord));
        assertFalse(Files.exists(expiredVideo));
        assertFalse(Files.exists(expiredGif));
        assertFalse(Files.exists(unfinished));
        assertFalse(Files.exists(unfinishedVideo));
        assertFalse(Files.exists(emptied));
        assertTrue(Files.exists(recent));
        assertTrue(Files.exists(foreign));
        assertTrue(Files.exists(elsewhere));
        assertTrue(Files.exists(loose));
    }

    @Test
    @SuppressWarnings("try")
    void aFileItCannotRemoveDoesNotStopTheRest() throws Exception {
        Path shots = temp.resolve("shots");
        Path first = Files.createDirectories(shots.resolve(
                "00000000-0000-0000-0000-000000000001"));
        Path held = old(first.resolve("000001.png"), 10);
        Path after = old(Files.createDirectories(shots.resolve(
                "00000000-0000-0000-0000-000000000002")).resolve("000001.png"), 9);

        try (AutoCloseable lock = hold(held)) {
            Path saved = new ShotStore(shots, Clock.systemUTC(), 1_000, 1_000).save(PNG, JSON);

            assertTrue(Files.exists(saved));
            assertTrue(Files.exists(held));
            assertFalse(Files.exists(after));
        }
    }

    private AutoCloseable hold(Path file) throws IOException {
        if (posix()) {
            Path folder = file.getParent();
            Files.setPosixFilePermissions(folder, PosixFilePermissions.fromString("r-x------"));
            return () -> Files.setPosixFilePermissions(
                    folder, PosixFilePermissions.fromString("rwx------"));
        }
        return FileChannel.open(file, StandardOpenOption.READ, ExtendedOpenOption.NOSHARE_DELETE);
    }

    @Test
    void videosAndPicturesNeverPushEachOtherOut() throws IOException {
        Path shots = temp.resolve("shots");
        Path folder = Files.createDirectories(shots.resolve(UUID.randomUUID().toString()));
        Path picture = old(folder.resolve("000001.png"), 5);
        Path oldVideo = old(folder.resolve("000002.mp4"), 4);
        Path itsRecord = old(folder.resolve("000002.json"), 4);
        Path video = old(folder.resolve("000003.gif"), 3);
        long each = Files.size(picture);
        ShotStore store = new ShotStore(shots, Clock.systemUTC(), 20 * each,
                PNG.length + JSON.length + each);

        Path saved = store.keep(Files.write(store.unfinished(), PNG), "mp4", JSON);

        assertTrue(Files.exists(saved));
        assertTrue(Files.exists(video));
        assertFalse(Files.exists(oldVideo));
        assertFalse(Files.exists(itsRecord));
        assertTrue(Files.exists(picture));
    }

    @Test
    void removesTheOldestFirstWhenOverTheSizeLimit() throws IOException {
        Path shots = temp.resolve("shots");
        Path folder = Files.createDirectories(shots.resolve(UUID.randomUUID().toString()));
        Path older = old(folder.resolve("000001.png"), 2);
        Path newer = old(folder.resolve("000002.mp4"), 1);

        Path saved = new ShotStore(shots, Clock.systemUTC(), 8, 8).save(PNG, JSON);

        assertFalse(Files.exists(older));
        assertTrue(Files.exists(newer));
        assertTrue(Files.exists(saved));
    }

    @Test
    void keepsTheShotJustWrittenEvenWhenItAloneIsTooBig() throws IOException {
        Path saved = new ShotStore(temp.resolve("shots"), Clock.systemUTC(), 1, 1).save(PNG, JSON);

        assertTrue(Files.exists(saved));
        assertTrue(Files.exists(saved.resolveSibling("000001.json")));
    }

    @Test
    void doesNotFollowALinkOutOfTheShotsFolder() throws Exception {
        Path shots = Files.createDirectories(temp.resolve("shots"));
        Path outside = Files.createDirectories(temp.resolve("outside"));
        Path precious = old(outside.resolve("000001.png"), 30);
        Path link = shots.resolve(UUID.randomUUID().toString());
        link(link, outside);

        try {
            new ShotStore(shots, Clock.systemUTC(), 1, 1).save(PNG, JSON);

            assertTrue(Files.exists(precious));
        } finally {
            Files.delete(link);
        }
    }

    @Test
    void readsARecordThroughNoLink() throws Exception {
        Path shots = temp.resolve("shots");
        ShotStore store = new ShotStore(shots, Clock.systemUTC(), 1_000, 1_000);
        Path saved = store.save(PNG, JSON);
        assertArrayEquals(JSON, store.record(saved.toString()));

        Path linkedFolder = shots.resolve(UUID.randomUUID().toString());
        Path linkedRoot = temp.resolve("linked");
        link(linkedFolder, saved.getParent());
        link(linkedRoot, shots);
        try {
            assertThrows(IllegalArgumentException.class,
                    () -> store.record(linkedFolder.resolve("000001.png").toString()));
            assertThrows(IllegalArgumentException.class,
                    () -> new ShotStore(linkedRoot, Clock.systemUTC(), 1_000, 1_000).record(linkedRoot
                            .resolve(saved.getParent().getFileName()).resolve("000001.png")
                            .toString()));
        } finally {
            Files.delete(linkedFolder);
            Files.delete(linkedRoot);
        }
    }

    @Test
    void aRecordOverTheLimitIsNotReadWhole() throws IOException {
        ShotStore store = new ShotStore(temp.resolve("shots"), Clock.systemUTC(), 1_000, 1_000);
        Path saved = store.save(PNG, new byte[ShotStore.MAX_RECORD_BYTES + 1]);

        assertThrows(IOException.class, () -> store.record(saved.toString()));
    }

    private static void link(Path link, Path target) throws Exception {
        if (System.getProperty("os.name").startsWith("Windows")) {
            Process junction = new ProcessBuilder(
                    "cmd", "/c", "mklink", "/J", link.toString(), target.toString())
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                    .redirectError(ProcessBuilder.Redirect.DISCARD)
                    .start();
            assertEquals(0, junction.waitFor());
        } else {
            Files.createSymbolicLink(link, target);
        }
    }

    private static Path old(Path file, int days) throws IOException {
        Files.write(file, PNG);
        Files.setLastModifiedTime(file,
                FileTime.from(Instant.now().minus(Duration.ofDays(days))));
        return file;
    }

    private boolean posix() {
        return temp.getFileSystem().supportedFileAttributeViews().contains("posix");
    }

    private void assertOwnerOnly(Path path, String permissions) throws IOException {
        if (posix()) {
            assertEquals(permissions,
                    PosixFilePermissions.toString(Files.getPosixFilePermissions(path)));
            return;
        }
        List<AclEntry> acl = Files.getFileAttributeView(path, AclFileAttributeView.class).getAcl();
        assertEquals(1, acl.size(), acl.toString());
        assertTrue(acl.get(0).principal().getName().toLowerCase(Locale.ROOT)
                .endsWith(System.getProperty("user.name").toLowerCase(Locale.ROOT)),
                acl.toString());
    }
}
