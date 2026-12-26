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
import java.nio.file.attribute.GroupPrincipal;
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

    interface NewFile {
        UserPrincipal owner() throws IOException;
    }

    private OwnerOnly() {
    }

    public static void createDirectory(Path directory) throws IOException {
        createDirectory(directory, System.getenv("USERDOMAIN"));
    }

    static void createDirectory(Path directory, String domain) throws IOException {
        Path parent = Files.createDirectories(directory.toAbsolutePath().getParent());
        if (posix(directory)) {
            create(directory, PosixFilePermissions.asFileAttribute(DIRECTORY));
            if (!Files.getPosixFilePermissions(directory).equals(DIRECTORY)) {
                Files.setPosixFilePermissions(directory, DIRECTORY);
            }
            return;
        }
        UserPrincipal user = user(directory.getFileSystem().getUserPrincipalLookupService(),
                domain, System.getProperty("user.name"), () -> ownerOfANewFile(parent));
        List<AclEntry> acl = List.of(everythingFor(user));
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

    static UserPrincipal user(UserPrincipalLookupService accounts, String domain, String name, NewFile file)
            throws IOException {
        IOException unknown = null;
        if (domain != null && !domain.isBlank()) {
            try {
                UserPrincipal account = accounts.lookupPrincipalByName(domain + "\\" + name);
                if (!(account instanceof GroupPrincipal)) {
                    return account;
                }
            } catch (IOException failure) {
                unknown = failure;
            }
        }
        UserPrincipal owner = file.owner();
        if (owner instanceof GroupPrincipal) {
            throw new IOException("New files belong to the group " + owner.getName()
                    + ", so no folder can be kept to one account. Run this without administrator rights.", unknown);
        }
        return owner;
    }

    private static UserPrincipal ownerOfANewFile(Path folder) throws IOException {
        Path file = Files.createTempFile(folder, "owner", ".tmp");
        try {
            return Files.getOwner(file, LinkOption.NOFOLLOW_LINKS);
        } finally {
            discard(file);
        }
    }

    private static void discard(Path file) {
        try {
            Files.delete(file);
        } catch (IOException heldByAnother) {
            file.toFile().deleteOnExit();
        }
    }

    private static boolean posix(Path path) {
        return path.getFileSystem().supportedFileAttributeViews().contains("posix");
    }
}
