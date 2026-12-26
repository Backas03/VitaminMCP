package moe.vitamin.minecraft.mcp.client.diagnostics;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PrivateFoldersTest {

    private final PrivateFolders windows = new PrivateFolders(
            List.of("C:\\Users\\Steve", "C:\\Users\\Steve\\AppData\\Roaming\\.minecraft"));
    private final PrivateFolders linux = new PrivateFolders(List.of("/home/steve", "/root"));

    @Test
    void hidesTheFoldersHoweverWindowsWritesThem() {
        for (String home : List.of("C:\\Users\\Steve", "c:\\users\\steve", "C:/Users/Steve", "C:/USERS\\steve",
                "C:\\\\Users\\\\Steve")) {
            assertEquals("open ~\\pack.zip now", windows.clean("open " + home + "\\pack.zip now"), home);
            assertEquals("file:/~", windows.clean("file:/" + home), home);
        }
        assertEquals("~\\logs, ~/mods and ~", windows.clean("C:\\Users\\Steve\\AppData\\Roaming\\.minecraft\\logs, "
                + "c:/users/steve/appdata/roaming/.minecraft/mods and C:\\Users\\Steve"));
        assertEquals("D:\\Users\\Shop", windows.clean("D:\\Users\\Shop"));
    }

    @Test
    void hidesAFolderThatIsPartOfAnAddress() {
        PrivateFolders korean = new PrivateFolders(List.of("C:\\Users\\\ud64d \uae38\ub3d9"));
        assertEquals("file:/~/a.png file:/~/b.png ~\\c.png", korean.clean(
                "file:/C:/Users/%ED%99%8D%20%EA%B8%B8%EB%8F%99/a.png file:/C:/Users/\ud64d%20\uae38\ub3d9/b.png "
                        + "C:\\Users\\\ud64d \uae38\ub3d9\\c.png"));
    }

    @Test
    void leavesTheNamesOfResourcesAlone() {
        assertEquals("~/x ~ (~/y) file:~/z", linux.clean("/home/steve/x /ROOT (/root/y) file:/home/steve/z"));
        for (String resource : List.of("marker:models/root.json", "marker:font/home/steve",
                "http://h/root/pack.zip")) {
            assertEquals(resource, linux.clean(resource));
        }
        PrivateFolders whole = new PrivateFolders(List.of("/", "C:\\"));
        assertEquals("a/b C:\\c", whole.clean("a/b C:\\c"));
    }

    @Test
    void hidesTheRealFolderBehindTheOneItWasGiven(@TempDir Path folder) throws IOException {
        PrivateFolders folders = PrivateFolders.of(folder.resolve("gone"), folder.resolve("gone").resolve(".."));
        assertEquals("~ ~", folders.clean(folder.toAbsolutePath() + " " + folder.toRealPath()));
    }
}
