package moe.vitamin.minecraft.mcp.contract.client;

import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.AclEntry;
import java.nio.file.attribute.AclEntryFlag;
import java.nio.file.attribute.AclEntryPermission;
import java.nio.file.attribute.AclEntryType;
import java.nio.file.attribute.AclFileAttributeView;
import java.nio.file.attribute.FileAttribute;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.nio.file.attribute.UserPrincipal;
import java.nio.file.attribute.UserPrincipalLookupService;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

public final class OwnerOnly {

    private static final Set<PosixFilePermission> DIRECTORY = PosixFilePermissions.fromString("rwx------");
    private static final Set<PosixFilePermission> FILE = PosixFilePermissions.fromString("rw-------");

    private OwnerOnly() {
    }

    public static void createDirectory(Path directory) throws IOException {
        Files.createDirectories(directory.toAbsolutePath().getParent());
        if (posix(directory)) {
            create(directory, PosixFilePermissions.asFileAttribute(DIRECTORY));
            if (!Files.getPosixFilePermissions(directory).equals(DIRECTORY)) {
                Files.setPosixFilePermissions(directory, DIRECTORY);
            }
            return;
        }
        List<AclEntry> acl = List.of(everythingFor(currentUser(directory)));
        create(directory, new FileAttribute<List<AclEntry>>() {
            @Override
            public String name() {
                return "acl:acl";
            }

            @Override
            public List<AclEntry> value() {
                return acl;
            }
        });
        AclFileAttributeView view = Files.getFileAttributeView(
                directory, AclFileAttributeView.class, LinkOption.NOFOLLOW_LINKS);
        if (!view.getAcl().equals(acl)) {
            view.setAcl(acl);
        }
    }

    public static Path createTempFile(Path directory, String prefix, String suffix) throws IOException {
        return posix(directory)
                ? Files.createTempFile(directory, prefix, suffix, PosixFilePermissions.asFileAttribute(FILE))
                : Files.createTempFile(directory, prefix, suffix);
    }

    private static void create(Path directory, FileAttribute<?> access) throws IOException {
        try {
            Files.createDirectory(directory, access);
        } catch (FileAlreadyExistsException exists) {
            if (!Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)) {
                throw exists;
            }
        }
    }

    private static AclEntry everythingFor(UserPrincipal user) {
        return AclEntry.newBuilder()
                .setType(AclEntryType.ALLOW)
                .setPrincipal(user)
                .setPermissions(EnumSet.allOf(AclEntryPermission.class))
                .setFlags(AclEntryFlag.FILE_INHERIT, AclEntryFlag.DIRECTORY_INHERIT)
                .build();
    }

    private static UserPrincipal currentUser(Path path) throws IOException {
        return user(path.getFileSystem().getUserPrincipalLookupService(),
                System.getenv("USERDOMAIN"), System.getProperty("user.name"));
    }

    static UserPrincipal user(UserPrincipalLookupService accounts, String domain, String name) throws IOException {
        if (domain == null || domain.isBlank()) {
            return accounts.lookupPrincipalByName(name);
        }
        try {
            return accounts.lookupPrincipalByName(domain + "\\" + name);
        } catch (IOException unknown) {
            try {
                return accounts.lookupPrincipalByName(name);
            } catch (IOException stillUnknown) {
                stillUnknown.addSuppressed(unknown);
                throw stillUnknown;
            }
        }
    }

    private static boolean posix(Path path) {
        return path.getFileSystem().supportedFileAttributeViews().contains("posix");
    }
}
