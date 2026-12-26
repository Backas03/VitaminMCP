package moe.vitamin.minecraft.mcp.client;

import static org.junit.jupiter.api.Assumptions.assumeFalse;

import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

public final class OtherNames {

    private static final boolean WINDOWS = System.getProperty("os.name").startsWith("Windows");

    private OtherNames() {
    }

    public static List<Path> of(Path folder) throws IOException, InterruptedException {
        List<Path> names = new ArrayList<>();
        StringBuilder refusals = new StringBuilder();
        if (WINDOWS) {
            String shortened = run("for %I in (\"" + folder + "\") do @echo %~sI");
            if (names(shortened, folder)) {
                names.add(Path.of(shortened));
            } else {
                refusals.append("Windows gave no short name but: ").append(shortened).append(". ");
            }
        }
        Path link = linkTo(folder);
        try {
            names.add(Files.createSymbolicLink(link, folder));
        } catch (IOException | UnsupportedOperationException refused) {
            refusals.append("No symbolic link: ").append(refused).append(". ");
            String joined = WINDOWS ? run("mklink /J \"" + link + "\" \"" + folder + "\"") : "";
            if (Files.exists(link)) {
                names.add(link);
            } else {
                refusals.append("No junction: ").append(joined);
            }
        }
        assumeFalse(names.isEmpty(), "This computer cannot give a folder a second name. " + refusals);
        return names;
    }

    public static void unlink(Path folder) throws IOException {
        Files.deleteIfExists(linkTo(folder));
    }

    private static Path linkTo(Path folder) {
        return folder.resolveSibling("link-to-" + folder.getFileName());
    }

    private static boolean names(String shortened, Path folder) throws IOException {
        try {
            return !shortened.equalsIgnoreCase(folder.toString()) && Files.isSameFile(Path.of(shortened), folder);
        } catch (InvalidPathException | NoSuchFileException wrong) {
            return false;
        }
    }

    private static String run(String command) throws IOException, InterruptedException {
        Process process = new ProcessBuilder("cmd", "/d", "/c", command).redirectErrorStream(true).start();
        process.getOutputStream().close();
        String said = new String(process.getInputStream().readAllBytes(),
                Charset.forName(System.getProperty("native.encoding"))).strip();
        process.waitFor();
        return said;
    }
}
