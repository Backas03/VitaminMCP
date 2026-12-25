package moe.vitamin.minecraft.mcp.server;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileAttribute;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import moe.vitamin.minecraft.mcp.contract.LocalHandshake;

final class ShotStore {

    static final Duration MAX_AGE = Duration.ofDays(7);
    static final long MAX_BYTES = 500L * 1024 * 1024;

    private static final Pattern FOLDER = Pattern.compile(
            "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");
    private static final Pattern SHOT = Pattern.compile("[0-9]{6,}\\.(png|json)");
    private static final Pattern UNFINISHED = Pattern.compile("shot-[0-9]+\\.tmp");

    private final Path root;
    private final Clock clock;
    private final long maxBytes;
    private final String id = UUID.randomUUID().toString();
    private int sequence;

    ShotStore() {
        this(LocalHandshake.directory().resolveSibling("shots"), Clock.systemUTC(), MAX_BYTES);
    }

    ShotStore(Path root, Clock clock, long maxBytes) {
        this.root = root.toAbsolutePath();
        this.clock = clock;
        this.maxBytes = maxBytes;
    }

    synchronized Path save(byte[] png, byte[] json) throws IOException {
        Path folder = root.resolve(id);
        Files.createDirectories(root.getParent());
        createOwnerOnly(root);
        createOwnerOnly(folder);
        String name = String.format(Locale.ROOT, "%06d", ++sequence);
        Path image = folder.resolve(name + ".png");
        write(folder, image, png);
        write(folder, folder.resolve(name + ".json"), json);
        try {
            prune(image);
        } catch (IOException e) {
            System.err.println("VitaminMCP could not clean up old screenshots: " + e);
        }
        return image;
    }

    private static void createOwnerOnly(Path directory) throws IOException {
        if (Files.isDirectory(directory)) {
            return;
        }
        try {
            Files.createDirectory(directory, ownerOnly(directory, "rwx------"));
        } catch (FileAlreadyExistsException e) {
            if (!Files.isDirectory(directory)) {
                throw e;
            }
        }
    }

    private static void write(Path folder, Path file, byte[] bytes) throws IOException {
        Path unfinished = Files.createTempFile(
                folder, "shot-", ".tmp", ownerOnly(folder, "rw-------"));
        try {
            try (OutputStream out = Files.newOutputStream(unfinished)) {
                out.write(bytes);
            }
            Files.move(unfinished, file, StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(unfinished);
        }
    }

    private static FileAttribute<?>[] ownerOnly(Path path, String permissions) {
        return path.getFileSystem().supportedFileAttributeViews().contains("posix")
                ? new FileAttribute<?>[] {PosixFilePermissions.asFileAttribute(
                        PosixFilePermissions.fromString(permissions))}
                : new FileAttribute<?>[0];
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
                    .filter(path -> attributes(path) != null && attributes(path).isDirectory()
                            && !attributes(path).isOther())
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
            }
        }

        stored.sort(Comparator.comparing(Stored::modified)
                .thenComparing(entry -> entry.path().toString()));
        long total = stored.stream().mapToLong(Stored::size).sum();
        Instant oldest = clock.instant().minus(MAX_AGE);
        String keep = stem(justWritten);
        for (Stored entry : stored) {
            if (stem(entry.path()).equals(keep)) {
                continue;
            }
            if (entry.modified().isBefore(oldest) || total > maxBytes) {
                Files.deleteIfExists(entry.path());
                total -= entry.size();
            }
        }

        for (Path folder : folders) {
            if (!folder.equals(justWritten.getParent())) {
                try (Stream<Path> left = Files.list(folder)) {
                    if (left.findAny().isEmpty()) {
                        Files.deleteIfExists(folder);
                    }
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
