package moe.vitamin.minecraft.mcp.server;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import moe.vitamin.minecraft.mcp.contract.LocalHandshake;
import moe.vitamin.minecraft.mcp.contract.client.OwnerOnly;

final class ShotStore {

    static final Duration MAX_AGE = Duration.ofDays(7);
    static final long MAX_BYTES = 500L * 1024 * 1024;
    static final long MAX_VIDEO_BYTES = 1024L * 1024 * 1024;
    static final int MAX_RECORD_BYTES = 1024 * 1024;

    private static final Pattern FOLDER = Pattern.compile(
            "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");
    private static final Pattern SHOT = Pattern.compile("[0-9]{6,}\\.(png|mp4|gif|json)");
    private static final Pattern VIDEO = Pattern.compile("[0-9]{6,}\\.(mp4|gif)|video-[0-9]+\\.tmp");
    private static final Pattern UNFINISHED = Pattern.compile("(shot|video)-[0-9]+\\.tmp");

    private final Path root;
    private final Clock clock;
    private final long maxBytes;
    private final long maxVideoBytes;
    private final String id = UUID.randomUUID().toString();
    private int sequence;

    ShotStore() {
        this(LocalHandshake.directory().resolveSibling("shots"), Clock.systemUTC(), MAX_BYTES,
                MAX_VIDEO_BYTES);
    }

    ShotStore(Path root, Clock clock, long maxBytes, long maxVideoBytes) {
        this.root = root.toAbsolutePath();
        this.clock = clock;
        this.maxBytes = maxBytes;
        this.maxVideoBytes = maxVideoBytes;
    }

    Path save(byte[] png, byte[] json) throws IOException {
        return keep(unfinished(png), "png", json);
    }

    Path unfinished() throws IOException {
        return unfinished("video-");
    }

    private synchronized Path unfinished(String prefix) throws IOException {
        Path folder = root.resolve(id);
        OwnerOnly.createDirectory(root);
        OwnerOnly.createDirectory(folder);
        return OwnerOnly.createTempFile(folder, prefix, ".tmp");
    }

    synchronized Path keep(Path unfinished, String kind, byte[] json) throws IOException {
        String name = String.format(Locale.ROOT, "%06d", ++sequence);
        Path file = unfinished.resolveSibling(name + "." + kind);
        finish(unfinished, file);
        finish(unfinished(json), file.resolveSibling(name + ".json"));
        try {
            prune(file);
        } catch (IOException | RuntimeException e) {
            System.err.println("VitaminMCP could not clean up old screenshots: " + e);
        }
        return file;
    }

    void discard(Path unfinished) {
        try {
            Files.deleteIfExists(unfinished);
        } catch (IOException e) {
            System.err.println("VitaminMCP could not remove an unfinished file: " + e);
        }
    }

    byte[] record(String picture) throws IOException {
        Path image = path(picture);
        Path folder = image == null ? null : image.getParent();
        if (folder == null || !root.equals(folder.getParent())
                || !FOLDER.matcher(folder.getFileName().toString()).matches()
                || !SHOT.matcher(image.getFileName().toString()).matches()
                || !image.getFileName().toString().endsWith(".png")) {
            throw new IllegalArgumentException("'picture' must be the 'file' that client_inspect "
                    + "gave, a .png it saved under " + root + ", but was '" + picture + "'.");
        }
        Path record = Path.of(stem(image) + ".json");
        if (!isDirectory(root) || !isDirectory(folder) || !isFile(image) || !isFile(record)) {
            throw new IllegalArgumentException("that 'picture' is not there any more: screenshots "
                    + "are removed after " + MAX_AGE.toDays() + " days, or earlier when they fill "
                    + "up the folder. Take a new one with client_inspect.");
        }
        try (InputStream in = Files.newInputStream(record, LinkOption.NOFOLLOW_LINKS)) {
            byte[] bytes = in.readNBytes(MAX_RECORD_BYTES + 1);
            if (bytes.length > MAX_RECORD_BYTES) {
                throw new IOException(record + " is over " + MAX_RECORD_BYTES + " bytes");
            }
            return bytes;
        }
    }

    private static Path path(String picture) {
        try {
            return Path.of(picture);
        } catch (InvalidPathException e) {
            return null;
        }
    }

    private static boolean isDirectory(Path path) {
        BasicFileAttributes found = attributes(path);
        return found != null && found.isDirectory() && !found.isOther();
    }

    private static boolean isFile(Path path) {
        BasicFileAttributes found = attributes(path);
        return found != null && found.isRegularFile();
    }

    Thread cleanUpInBackground() {
        Thread thread = new Thread(this::cleanUp, "VitaminMCP-shot-cleanup");
        thread.setDaemon(true);
        thread.start();
        return thread;
    }

    private synchronized void cleanUp() {
        try {
            prune(null);
        } catch (IOException | RuntimeException e) {
            System.err.println("VitaminMCP could not clean up old screenshots: " + e);
        }
    }

    private Path unfinished(byte[] bytes) throws IOException {
        Path unfinished = unfinished("shot-");
        try (OutputStream out = Files.newOutputStream(unfinished)) {
            out.write(bytes);
            return unfinished;
        } catch (IOException e) {
            discard(unfinished);
            throw e;
        }
    }

    private void finish(Path unfinished, Path file) throws IOException {
        try {
            Files.move(unfinished, file, StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING);
        } finally {
            discard(unfinished);
        }
    }

    private record Stored(Path path, long size, Instant modified) {
    }

    private void prune(Path justWritten) throws IOException {
        if (!Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS)) {
            return;
        }
        List<Path> folders = new ArrayList<>();
        try (Stream<Path> entries = Files.list(root)) {
            entries.filter(path -> FOLDER.matcher(path.getFileName().toString()).matches())
                    .filter(ShotStore::isDirectory)
                    .forEach(folders::add);
        }

        List<Stored> stored = new ArrayList<>();
        for (Path folder : folders) {
            try (Stream<Path> files = Files.list(folder)) {
                files.forEach(file -> {
                    String name = file.getFileName().toString();
                    BasicFileAttributes found = attributes(file);
                    if (found != null && found.isRegularFile()
                            && (SHOT.matcher(name).matches()
                                    || UNFINISHED.matcher(name).matches())) {
                        stored.add(new Stored(file, found.size(),
                                found.lastModifiedTime().toInstant()));
                    }
                });
            } catch (IOException | UncheckedIOException e) {
                System.err.println("VitaminMCP could not look through " + folder + ": " + e);
            }
        }

        stored.sort(Comparator.comparing(Stored::modified)
                .thenComparing(entry -> entry.path().toString()));
        Set<String> videos = stored.stream().map(Stored::path)
                .filter(path -> VIDEO.matcher(path.getFileName().toString()).matches())
                .map(ShotStore::stem).collect(Collectors.toSet());
        Map<Boolean, List<Stored>> kinds = stored.stream().collect(
                Collectors.partitioningBy(entry -> videos.contains(stem(entry.path()))));
        String keep = justWritten == null ? null : stem(justWritten);
        Set<Path> emptied = new LinkedHashSet<>();
        remove(kinds.get(false), maxBytes, keep, emptied);
        remove(kinds.get(true), maxVideoBytes, keep, emptied);

        for (Path folder : emptied) {
            try (Stream<Path> left = Files.list(folder)) {
                if (left.findAny().isEmpty()) {
                    Files.deleteIfExists(folder);
                }
            } catch (IOException | UncheckedIOException e) {
                System.err.println("VitaminMCP could not remove " + folder + ": " + e);
            }
        }
    }

    private void remove(List<Stored> oldestFirst, long most, String keep, Set<Path> emptied) {
        long total = oldestFirst.stream().mapToLong(Stored::size).sum();
        Instant oldest = clock.instant().minus(MAX_AGE);
        for (Stored entry : oldestFirst) {
            if (stem(entry.path()).equals(keep)) {
                continue;
            }
            if (entry.modified().isBefore(oldest) || total > most) {
                try {
                    Files.deleteIfExists(entry.path());
                    total -= entry.size();
                    emptied.add(entry.path().getParent());
                } catch (IOException e) {
                    System.err.println("VitaminMCP could not remove an old picture: " + e);
                }
            }
        }
    }

    private static String stem(Path file) {
        String path = file.toString();
        return path.substring(0, path.lastIndexOf('.'));
    }

    private static BasicFileAttributes attributes(Path path) {
        try {
            return Files.readAttributes(
                    path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        } catch (IOException e) {
            return null;
        }
    }
}
