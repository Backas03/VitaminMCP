package moe.vitamin.minecraft.mcp.contract.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.AclEntry;
import java.nio.file.attribute.AclEntryFlag;
import java.nio.file.attribute.AclEntryPermission;
import java.nio.file.attribute.AclEntryType;
import java.nio.file.attribute.AclFileAttributeView;
import java.nio.file.attribute.GroupPrincipal;
import java.nio.file.attribute.PosixFilePermissions;
import java.nio.file.attribute.UserPrincipal;
import java.nio.file.attribute.UserPrincipalLookupService;
import java.nio.file.attribute.UserPrincipalNotFoundException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

class OwnerOnlyTest {

    @TempDir
    Path home;

    @Test
    void aNewDirectoryAndItsFilesBelongToThisUserAlone() throws IOException {
        Path directory = home.resolve("made").resolve("clients");
        OwnerOnly.createDirectory(directory);
        assertPrivate(directory, "rwx------");
        assertPrivate(OwnerOnly.createTempFile(directory, "a", ".tmp"), "rw-------");
    }

    @Test
    void anExistingDirectoryIsNarrowed() throws IOException {
        Path directory = Files.createDirectory(home.resolve("shots"));
        if (posix()) {
            Files.setPosixFilePermissions(directory, PosixFilePermissions.fromString("rwxr-xr-x"));
        }
        OwnerOnly.createDirectory(directory);
        OwnerOnly.createDirectory(directory);
        assertPrivate(directory, "rwx------");
        assertPrivate(OwnerOnly.createTempFile(directory, "a", ".tmp"), "rw-------");
    }

    @Test
    void aFileInTheWayIsNotADirectory() throws IOException {
        Path file = Files.createFile(home.resolve("clients"));
        assertThrows(FileAlreadyExistsException.class, () -> OwnerOnly.createDirectory(file));
    }

    @Test
    void withoutAKnownDomainAFolderStillBelongsToThisUserAlone() throws IOException {
        for (String domain : Arrays.asList("no-such-domain", " ", null)) {
            Path parent = Files.createTempDirectory(home, "parent");
            Path directory = parent.resolve("clients");
            if (newFilesBelongToAGroup()) {
                assertThrows(IOException.class, () -> OwnerOnly.createDirectory(directory, domain));
                assertEquals(List.of(), children(parent));
                continue;
            }
            OwnerOnly.createDirectory(directory, domain);
            assertPrivate(directory, "rwx------");
            assertPrivate(OwnerOnly.createTempFile(directory, "a", ".tmp"), "rw-------");
            assertEquals(List.of(directory), children(parent));
        }
    }

    @Nested
    @EnabledOnOs(OS.WINDOWS)
    class OnWindows {

        @Test
        void aProbeFileThatCannotBeDeletedStillNamesTheOwner() throws IOException {
            Path parent = Files.createDirectory(home.resolve("held"));
            AclFileAttributeView view = Files.getFileAttributeView(parent, AclFileAttributeView.class);
            List<AclEntry> before = view.getAcl();
            UserPrincipal owner = Files.getOwner(parent);
            List<AclEntry> held = new ArrayList<>();
            held.add(AclEntry.newBuilder()
                    .setType(AclEntryType.DENY)
                    .setPrincipal(owner)
                    .setPermissions(AclEntryPermission.DELETE_CHILD)
                    .build());
            held.add(AclEntry.newBuilder()
                    .setType(AclEntryType.DENY)
                    .setPrincipal(owner)
                    .setPermissions(AclEntryPermission.DELETE)
                    .setFlags(AclEntryFlag.FILE_INHERIT, AclEntryFlag.INHERIT_ONLY)
                    .build());
            held.addAll(before);
            view.setAcl(held);
            try {
                if (newFilesBelongToAGroup()) {
                    IOException refused = assertThrows(IOException.class,
                            () -> OwnerOnly.createDirectory(parent.resolve("clients"), null));
                    assertTrue(refused.getMessage().startsWith("New files belong to the group"), refused.toString());
                } else {
                    OwnerOnly.createDirectory(parent.resolve("clients"), null);
                    assertPrivate(parent.resolve("clients"), "rwx------");
                }
                assertTrue(children(parent).stream().anyMatch(child -> child.getFileName().toString().endsWith(".tmp")),
                        "the probe file was deleted, so nothing was tested");
            } finally {
                view.setAcl(before);
            }
        }
    }

    @Test
    void anAccountIsNeverLookedUpByItsNameAlone() throws IOException {
        Accounts accounts = new Accounts(new Account("OFFICE\\kim"), new Account("kim"));
        UserPrincipal owner = new Account("HOME\\kim");
        assertEquals("OFFICE\\kim", OwnerOnly.user(accounts, "OFFICE", "kim", () -> {
            throw new AssertionError("the domain knows this account");
        }).getName());
        for (String domain : Arrays.asList("ELSEWHERE", " ", null)) {
            assertSame(owner, OwnerOnly.user(accounts, domain, "kim", () -> owner));
        }
        assertEquals(List.of("OFFICE\\kim", "ELSEWHERE\\kim"), accounts.asked);
    }

    @Test
    void aGroupNeverGetsAFolder() throws IOException {
        Accounts accounts = new Accounts(new Group("OFFICE\\users"));
        UserPrincipal owner = new Account("OFFICE\\kim");
        assertSame(owner, OwnerOnly.user(accounts, "OFFICE", "users", () -> owner));

        UserPrincipal administrators = new Group("BUILTIN\\Administrators");
        for (String domain : Arrays.asList("OFFICE", "ELSEWHERE", null)) {
            IOException refused = assertThrows(IOException.class,
                    () -> OwnerOnly.user(accounts, domain, "users", () -> administrators));
            assertTrue(refused.getMessage().contains("BUILTIN\\Administrators"), refused.getMessage());
        }
    }

    private static class Account implements UserPrincipal {
        private final String name;

        private Account(String name) {
            this.name = name;
        }

        @Override
        public String getName() {
            return name;
        }
    }

    private static final class Group extends Account implements GroupPrincipal {
        private Group(String name) {
            super(name);
        }
    }

    private static final class Accounts extends UserPrincipalLookupService {
        private final List<Account> known;
        private final List<String> asked = new ArrayList<>();

        private Accounts(Account... known) {
            this.known = List.of(known);
        }

        @Override
        public UserPrincipal lookupPrincipalByName(String name) throws IOException {
            asked.add(name);
            return known.stream().filter(account -> account.getName().equals(name)).findFirst()
                    .orElseThrow(() -> new UserPrincipalNotFoundException(name));
        }

        @Override
        public GroupPrincipal lookupPrincipalByGroupName(String group) {
            throw new UnsupportedOperationException();
        }
    }

    private static List<Path> children(Path folder) throws IOException {
        try (Stream<Path> children = Files.list(folder)) {
            return children.toList();
        }
    }

    private boolean newFilesBelongToAGroup() throws IOException {
        return !posix() && Files.getOwner(Files.createTempFile(home, "mine", ".tmp")) instanceof GroupPrincipal;
    }

    private boolean posix() {
        return home.getFileSystem().supportedFileAttributeViews().contains("posix");
    }

    private void assertPrivate(Path path, String permissions) throws IOException {
        if (posix()) {
            assertEquals(permissions, PosixFilePermissions.toString(Files.getPosixFilePermissions(path)));
            return;
        }
        List<AclEntry> acl = Files.getFileAttributeView(path, AclFileAttributeView.class).getAcl();
        assertEquals(1, acl.size(), acl.toString());
        assertEquals(System.getProperty("user.name").toLowerCase(),
                acl.getFirst().principal().getName().replaceAll(".*\\\\", "").toLowerCase());
    }
}
