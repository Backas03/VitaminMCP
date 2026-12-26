package moe.vitamin.minecraft.mcp.orchestrator.client;

import java.io.IOException;
import java.nio.file.FileStore;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Set;

final class LocalPath {

    private static final Set<String> NETWORK = Set.of(
            "nfs", "nfs4", "cifs", "smb2", "smb3", "smbfs", "afpfs", "afs", "ncpfs", "webdav", "davfs",
            "fuse.sshfs", "fuse.davfs2", "fuse.rclone");
    private static final String SHARE = "\\\\";

    private LocalPath() {
    }

    static Path full(String what, String value) throws LaunchException {
        return local(what, parse(what, value));
    }

    static Path under(Path folder, String what, String value) throws LaunchException {
        return local(what, folder.resolve(parse(what, value)));
    }

    static Path real(String what, Path existing) throws LaunchException {
        Path real;
        boolean remote;
        try {
            real = existing.toRealPath();
            remote = isShare(real) || isRemote(Files.getFileStore(real));
        } catch (IOException unreadable) {
            throw new LaunchException(LaunchError.LAUNCHER_NOT_FOUND,
                    what + " cannot be read: " + existing + ". Tell the person.", unreadable);
        }
        if (remote) {
            throw refused(what + " is on a network drive. Only a folder on this computer is used.");
        }
        return real;
    }

    static boolean isRemote(FileStore store) {
        return NETWORK.contains(store.type().toLowerCase(Locale.ROOT)) || store.toString().contains("(" + SHARE);
    }

    private static Path parse(String what, String value) throws LaunchException {
        try {
            return Path.of(value.strip());
        } catch (InvalidPathException notAPath) {
            throw refused(what + " is not a path.");
        }
    }

    private static Path local(String what, Path path) throws LaunchException {
        if (!path.isAbsolute()) {
            throw refused(what + " has to be a full path, but it is \"" + path + "\".");
        }
        if (isShare(path)) {
            throw refused(what + " is on a network share. Only a folder on this computer is used.");
        }
        return path;
    }

    private static boolean isShare(Path path) {
        return path.getRoot().toString().startsWith(SHARE);
    }

    private static LaunchException refused(String reason) {
        return new LaunchException(LaunchError.LAUNCHER_NOT_FOUND,
                reason + " Ask the person to correct it; do not change it for them.");
    }
}
