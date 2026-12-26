package moe.vitamin.minecraft.mcp.bot.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

class BotRunnerNodeTest {

    private static final String NODE = OS.WINDOWS.isCurrentOs() ? "node.exe" : "node";

    @TempDir
    Path directory;

    private Path project;
    private Path installed;

    @BeforeEach
    void nodesInSeveralFolders() throws IOException {
        project = Files.createDirectories(directory.resolve("project"));
        program(project.resolve(NODE));
        program(Files.createDirectories(project.resolve("bin")).resolve(NODE));
        installed = program(Files.createDirectories(directory.resolve("installed")).resolve(NODE));
    }

    @Test
    void aRunnerStartsOnTheInstalledNode() throws Exception {
        Path real = Path.of(BotRunner.node(null, System.getenv("PATH")));
        Files.writeString(project.resolve("runner.mjs"),
                "process.stdout.write('ready\\t772\\t0\\t' + process.execPath + '\\n');\n"
                        + "process.stdin.resume();\n"
                        + "process.stdin.once('data', () => process.exit(0));\n");

        String started = inTheProject(searchPath("", ".", "bin", real.getParent().toString()));

        assertTrue(Files.isSameFile(real, Path.of(started)), started);
    }

    @Test
    void onlyAbsolutePathEntriesAreSearched() throws Exception {
        String said = inTheProject(searchPath("", ".", "bin"));

        assertTrue(said.contains("Install Node 18.17 or later"), said);
        assertTrue(said.contains("VITAMINMCP_NODE"), said);
    }

    @Test
    void theFirstNodeOnPathIsNamedInFull() throws IOException {
        Path second = program(Files.createDirectories(directory.resolve("second")).resolve(NODE));
        Path empty = Files.createDirectories(directory.resolve("empty"));

        assertEquals(installed.toString(), BotRunner.node(null, searchPath(
                empty.toString(), installed.getParent().toString(), second.getParent().toString())));
        assertEquals(installed.toString(),
                BotRunner.node(" ", installed.getParent().toString()));
    }

    @Test
    void theConfiguredNodeWins() throws IOException {
        Path other = program(directory.resolve("installed").resolve("node-22.exe"));
        String path = installed.getParent().toString();

        assertEquals(other.toString(), BotRunner.node(other.toString(), path));
        assertEquals(other.toString(), BotRunner.node("node-22.exe", path));
        assertEquals(installed.toString(), BotRunner.node("node", path));
    }

    @Test
    void aConfiguredNameThatIsNotOnPathIsRefused() {
        IOException refused = assertThrows(IOException.class,
                () -> BotRunner.node("node-20", installed.getParent().toString()));

        assertTrue(refused.getMessage().startsWith("VITAMINMCP_NODE is node-20"),
                refused.getMessage());
        assertTrue(refused.getMessage().contains("full path"), refused.getMessage());
    }

    @Test
    void aConfiguredPathHasToBeAFullOneOnlyOnWindows() throws IOException {
        String path = installed.getParent().toString();
        if (!OS.WINDOWS.isCurrentOs()) {
            assertEquals("bin/node", BotRunner.node("bin/node", path));
            return;
        }
        for (String configured : List.of("bin\\node.exe", ".\\node.exe", "\\node.exe", "C:node.exe",
                "bin/node.exe")) {
            assertThrows(IOException.class, () -> BotRunner.node(configured, path), configured);
        }
    }

    @Test
    void aPathEntryMayBeQuotedOnlyOnWindows() throws IOException {
        String quoted = "\"" + installed.getParent() + "\"";
        if (OS.WINDOWS.isCurrentOs()) {
            assertEquals(installed.toString(), BotRunner.node(null, quoted));
        } else {
            assertThrows(IOException.class, () -> BotRunner.node(null, quoted));
        }
    }

    private String inTheProject(String searchPath) throws IOException, InterruptedException {
        ProcessBuilder builder = new ProcessBuilder(
                Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-cp", System.getProperty("java.class.path"),
                Child.class.getName())
                .directory(project.toFile())
                .redirectError(ProcessBuilder.Redirect.INHERIT);
        builder.environment().keySet().removeIf(name -> name.equalsIgnoreCase("PATH")
                || name.equalsIgnoreCase("VITAMINMCP_NODE"));
        builder.environment().put("PATH", searchPath);
        Process child = builder.start();
        String said = new String(child.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertEquals(0, child.waitFor(), said);
        return said;
    }

    private static String searchPath(String... entries) {
        return String.join(File.pathSeparator, entries);
    }

    private static Path program(Path file) throws IOException {
        Files.writeString(file, "not a program");
        file.toFile().setExecutable(true);
        return file;
    }

    static final class Child {

        public static void main(String[] args) {
            String said;
            try (BotRunner runner = BotRunner.launch(Path.of("runner.mjs"), "127.0.0.1", 25565)) {
                said = runner.version();
            } catch (IOException e) {
                said = e.getMessage();
            }
            System.out.writeBytes(said.getBytes(StandardCharsets.UTF_8));
            System.out.flush();
        }
    }
}
