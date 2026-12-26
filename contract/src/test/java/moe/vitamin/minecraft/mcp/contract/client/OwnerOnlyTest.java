package moe.vitamin.minecraft.mcp.contract.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.AclEntry;
import java.nio.file.attribute.AclFileAttributeView;
import java.nio.file.attribute.GroupPrincipal;
import java.nio.file.attribute.PosixFilePermissions;
import java.nio.file.attribute.UserPrincipal;
import java.nio.file.attribute.UserPrincipalLookupService;
import java.nio.file.attribute.UserPrincipalNotFoundException;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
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
    void anAccountItsDomainDoesNotKnowIsFoundByNameAlone() throws IOException {
        Accounts accounts = new Accounts("kim");
        assertEquals("kim", OwnerOnly.user(accounts, "OFFICE", "kim").getName());
        assertEquals(List.of("OFFICE\\kim", "kim"), accounts.asked);

        Accounts domain = new Accounts("OFFICE\\kim", "kim");
        assertEquals("OFFICE\\kim", OwnerOnly.user(domain, "OFFICE", "kim").getName());
        assertEquals("kim", OwnerOnly.user(domain, " ", "kim").getName());
        assertEquals("kim", OwnerOnly.user(domain, null, "kim").getName());
        assertEquals(List.of("OFFICE\\kim", "kim", "kim"), domain.asked);
    }

    @Test
    void anAccountNobodyKnowsIsAnError() {
        Accounts accounts = new Accounts();
        assertThrows(UserPrincipalNotFoundException.class, () -> OwnerOnly.user(accounts, "OFFICE", "kim"));
        assertThrows(UserPrincipalNotFoundException.class, () -> OwnerOnly.user(accounts, null, "kim"));
        assertEquals(List.of("OFFICE\\kim", "kim", "kim"), accounts.asked);
    }

    private static final class Accounts extends UserPrincipalLookupService {
        private final List<String> known;
        private final List<String> asked = new ArrayList<>();

        private Accounts(String... known) {
            this.known = List.of(known);
        }

        @Override
        public UserPrincipal lookupPrincipalByName(String name) throws IOException {
            asked.add(name);
            if (!known.contains(name)) {
                throw new UserPrincipalNotFoundException(name);
            }
            return () -> name;
        }

        @Override
        public GroupPrincipal lookupPrincipalByGroupName(String group) {
            throw new UnsupportedOperationException();
        }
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
