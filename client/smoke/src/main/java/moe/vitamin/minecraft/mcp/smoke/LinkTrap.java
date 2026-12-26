package moe.vitamin.minecraft.mcp.smoke;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;

record LinkTrap(Path directory) {

    Path opened() {
        return directory.resolve("opened.txt");
    }

    void install() throws IOException {
        Files.createDirectories(directory);
        Files.deleteIfExists(opened());
        Path script = Files.writeString(directory.resolve("xdg-open"),
                "#!/bin/sh\nprintf '%s\\n' \"$@\" >> '" + opened().toAbsolutePath() + "'\n");
        if (script.getFileSystem().supportedFileAttributeViews().contains("posix")) {
            Files.setPosixFilePermissions(script, PosixFilePermissions.fromString("rwxr-xr-x"));
        }
    }

    String what() {
        try {
            return Files.exists(opened()) ? Files.readString(opened()) : "";
        } catch (IOException e) {
            throw new SmokeException("cannot read " + opened() + ": " + e);
        }
    }

    void forget() {
        try {
            Files.deleteIfExists(opened());
        } catch (IOException e) {
            throw new SmokeException("cannot delete " + opened() + ": " + e);
        }
    }
}
