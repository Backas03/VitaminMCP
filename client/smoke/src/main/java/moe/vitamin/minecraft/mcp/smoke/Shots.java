package moe.vitamin.minecraft.mcp.smoke;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import javax.imageio.ImageIO;

final class Shots {

    private final Path directory;

    Shots(Path directory) {
        this.directory = directory.toAbsolutePath().normalize();
    }

    Path beside(String name) {
        return directory.resolveSibling(name);
    }

    Set<Path> all() {
        if (!Files.isDirectory(directory)) {
            return Set.of();
        }
        try (Stream<Path> files = Files.walk(directory)) {
            return files.filter(file -> file.getFileName().toString().endsWith(".png")).collect(Collectors.toSet());
        } catch (IOException e) {
            throw new SmokeException("cannot list " + directory + ": " + e);
        }
    }

    Path namedIn(String text, Set<Path> older) {
        String said = plain(text);
        Set<Path> newer = new TreeSet<>(all());
        newer.removeAll(older);
        return newer.stream().filter(file -> said.contains(plain(file.toString()))).findFirst()
                .orElseThrow(() -> new SmokeException("no new picture under " + directory + " is named in: " + text
                        + "; new pictures: " + newer));
    }

    static BufferedImage read(Path file) {
        try {
            BufferedImage image = ImageIO.read(file.toFile());
            if (image == null) {
                throw new SmokeException("not an image: " + file);
            }
            return image;
        } catch (IOException e) {
            throw new SmokeException("unreadable picture " + file + ": " + e);
        }
    }

    private static String plain(String path) {
        return path.replace('\\', '/').replaceAll("/+", "/");
    }
}
