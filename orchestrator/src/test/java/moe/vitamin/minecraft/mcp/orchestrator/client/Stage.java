package moe.vitamin.minecraft.mcp.orchestrator.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.AccessDeniedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.AclEntry;
import java.nio.file.attribute.AclEntryPermission;
import java.nio.file.attribute.AclEntryType;
import java.nio.file.attribute.AclFileAttributeView;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

final class Stage implements AutoCloseable {

    private interface Undo {
        void run() throws IOException;
    }

    final Path root;
    final Path home;
    final Path launcherFolder;
    final Path executable;
    final Path instances;
    final Path modJar;

    private final String realHome = System.getProperty("user.home");
    private final List<Undo> undo = new ArrayList<>();

    Stage(Path temporary) throws IOException {
        root = temporary.toRealPath();
        home = Files.createDirectory(root.resolve("사용자 é"));
        System.setProperty("user.home", home.toString());
        launcherFolder = Files.createDirectory(root.resolve("실행기 R&D (é) Multi MC"));
        executable = program(launcherFolder.resolve("MultiMC.exe"), windowsProgram());
        Files.writeString(launcherFolder.resolve("multimc.cfg"), "ProxyPass=hunter2\nInstanceDir=instances\n");
        instances = Files.createDirectory(launcherFolder.resolve("instances"));
        modJar = Files.writeString(root.resolve("모드 1.jar"), "the mod");
        unreadable(Files.writeString(launcherFolder.resolve("accounts.json"), "tokens"));
        Path other = Files.createDirectory(instances.resolve("My World"));
        unreadable(Files.writeString(other.resolve("instance.cfg"), "name=My World"));
        unreadable(other);
    }

    static byte[] windowsProgram() {
        return ByteBuffer.allocate(128).order(ByteOrder.LITTLE_ENDIAN)
                .put(0, new byte[] {'M', 'Z'})
                .putInt(60, 80)
                .put(80, new byte[] {'P', 'E', 0, 0})
                .array();
    }

    static Path program(Path file, byte[] content) throws IOException {
        Files.write(file, content);
        if (!SystemTool.WINDOWS) {
            Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rwxr-xr-x"));
        }
        return file;
    }

    static void link(Path link, Path target) throws IOException {
        if (!SystemTool.WINDOWS) {
            Files.createSymbolicLink(link, target);
            return;
        }
        Process mklink = new ProcessBuilder(SystemTool.path("cmd"), "/d", "/c", "mklink", "/J",
                "\"" + link + "\"", "\"" + target + "\"").redirectErrorStream(true).start();
        try {
            if (!mklink.waitFor(20, TimeUnit.SECONDS) || mklink.exitValue() != 0) {
                throw new IOException("mklink failed: " + new String(mklink.getInputStream().readAllBytes()));
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IOException(interrupted);
        }
    }

    static List<String> names(Path folder) throws IOException {
        try (Stream<Path> children = Files.list(folder)) {
            return children.map(child -> child.getFileName().toString()).sorted().toList();
        }
    }

    static void assertPrivate(Path file) throws IOException {
        if (SystemTool.WINDOWS) {
            List<AclEntry> acl = Files.getFileAttributeView(file, AclFileAttributeView.class).getAcl();
            assertEquals(1, acl.size(), acl.toString());
            assertEquals(System.getProperty("user.name").toLowerCase(),
                    acl.getFirst().principal().getName().replaceAll(".*\\\\", "").toLowerCase());
        } else {
            assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(file)));
        }
    }

    void unreadable(Path path) throws IOException {
        boolean folder = Files.isDirectory(path);
        if (SystemTool.WINDOWS) {
            AclFileAttributeView view = Files.getFileAttributeView(path, AclFileAttributeView.class);
            List<AclEntry> before = view.getAcl();
            List<AclEntry> denied = new ArrayList<>(before);
            denied.addFirst(AclEntry.newBuilder()
                    .setType(AclEntryType.DENY)
                    .setPrincipal(Files.getOwner(path))
                    .setPermissions(AclEntryPermission.READ_DATA)
                    .build());
            view.setAcl(denied);
            undo.addFirst(() -> view.setAcl(before));
        } else {
            Set<PosixFilePermission> before = Files.getPosixFilePermissions(path);
            Files.setPosixFilePermissions(path, Set.of());
            undo.addFirst(() -> Files.setPosixFilePermissions(path, before));
        }
        assertThrows(AccessDeniedException.class, () -> {
            if (folder) {
                names(path);
            } else {
                Files.readString(path);
            }
        });
    }

    @Override
    public void close() throws IOException {
        for (Undo step : undo) {
            step.run();
        }
        System.setProperty("user.home", realHome);
    }
}
