package moe.vitamin.minecraft.mcp.client.diagnostics;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import moe.vitamin.minecraft.mcp.client.OtherNames;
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
    void leavesALongerNameThatStartsTheSameAlone() {
        for (String other : List.of("C:\\Users\\Steven", "C:/Users/steve2/x", "C:\\Users\\Steve_old")) {
            assertEquals(other, windows.clean(other));
        }
        assertEquals("/home/steven /rooted/x", linux.clean("/home/steven /rooted/x"));
        assertEquals("~\\AppData\\Roaming\\.minecraft2",
                windows.clean("C:\\Users\\Steve\\AppData\\Roaming\\.minecraft2"));
        for (String after : List.of("'", "\"", ":", ".", ",", ")", ";", "!", " x", "\n", "\\", "/")) {
            assertEquals("'~" + after, windows.clean("'C:\\Users\\Steve" + after), after);
            assertEquals("'~" + after, linux.clean("'/home/steve" + after), after);
        }
    }

    @Test
    void hidesANameThatIsWrittenTogetherWithAnotherScript() {
        PrivateFolders folders = new PrivateFolders(List.of("C:\\Users\\kim", "/home/kim"));
        for (String particle : List.of("\uc5d0\uc11c", "\u306b", "\u91cc", "\u0438", "\u0301")) {
            assertEquals("~" + particle, folders.clean("C:\\Users\\kim" + particle), particle);
            assertEquals(particle + "~" + particle, folders.clean(particle + "/home/kim" + particle), particle);
        }
        assertEquals("C:\\Users\\kimchi a/home/kim", folders.clean("C:\\Users\\kimchi a/home/kim"));
    }

    @Test
    void hidesAFolderInsideAnotherOneByItsWholeLength() {
        String home = "C:\\Users\\Honggildong";
        String game = "\\AppData\\Roaming\\.minecraft";
        PrivateFolders folders = new PrivateFolders(List.of(home, "C:\\Users\\HONGGI~1" + game, home + game));
        assertEquals("~\\a.dll", folders.clean("C:\\Users\\HONGGI~1" + game + "\\a.dll"));
        assertEquals("~\\a.dll", folders.clean(home + game + "\\a.dll"));
        assertEquals("~\\AppData\\Local\\b", folders.clean(home + "\\AppData\\Local\\b"));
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
        assertEquals("file://~ x/~", linux.clean("file:///home/steve x//home//steve"));
        PrivateFolders whole = new PrivateFolders(List.of("/", "C:\\"));
        assertEquals("a/b C:\\c", whole.clean("a/b C:\\c"));
    }

    @Test
    void hidesTheRealFolderBehindTheOneItWasGiven(@TempDir Path folder) throws IOException {
        Path gone = folder.resolve("gone");
        for (PrivateFolders folders : List.of(PrivateFolders.of(gone.resolve(".."), gone.toString(), gone.toString()),
                PrivateFolders.of(gone, gone.resolve("..").toString(), gone.toString()))) {
            assertEquals("~ ~", folders.clean(folder.toAbsolutePath() + " " + folder.toRealPath()));
        }
    }

    @Test
    void hidesTheHomeFolderUnderTheNameAnotherFolderUsesForIt(@TempDir Path folder) throws Exception {
        Path home = Files.createDirectory(folder.resolve("Honggildong of Seoul"));
        Files.createDirectories(home.resolve("AppData/Temp"));
        Path game = Files.createDirectory(folder.resolve("game"));
        for (Path other : OtherNames.of(home)) {
            for (PrivateFolders folders : List.of(
                    PrivateFolders.of(game, home.toString(), other.resolve("AppData/Temp").toString()),
                    PrivateFolders.of(game, home.toString(), other.resolve("AppData/gone/1").toString()),
                    PrivateFolders.of(other.resolve("AppData"), home.toString(), folder.toString()))) {
                for (Path hidden : List.of(home, other)) {
                    assertEquals("in " + Path.of("~", ".minecraft", "a"),
                            folders.clean("in " + hidden.resolve(".minecraft").resolve("a")));
                }
            }
            String temporary = other.resolve("AppData/Temp").toString();
            assertEquals(Path.of("~", "AppData", "Temp").toString(),
                    PrivateFolders.of(game, home.toString(), temporary).clean(temporary));
        }
        OtherNames.unlink(home);
    }

    @Test
    void leavesATemporaryFolderOutsideTheHomeFolderAlone(@TempDir Path folder) throws IOException {
        Path home = Files.createDirectory(folder.resolve("steve"));
        Path temporary = Files.createDirectory(folder.resolve("tmp"));
        PrivateFolders folders = PrivateFolders.of(home.resolve("game"), home.toString(), temporary.toString());
        String file = temporary.resolve("a.txt").toString();
        assertEquals(file, folders.clean(file));
        assertEquals("~", folders.clean(home.toString()));
    }

    @Test
    void doesWithoutTheFoldersThatAreNotThere(@TempDir Path folder) {
        Path home = folder.resolve("gone");
        for (String temporary : new String[] {null, "", "\0", folder.resolve("lost/tmp").toString(), home + "/tmp"}) {
            PrivateFolders folders = PrivateFolders.of(folder.resolve("game"), home.toString(), temporary);
            assertEquals("~ ~", folders.clean(home + " " + folder.resolve("game")));
        }
        for (String nowhere : new String[] {null, "\0"}) {
            assertEquals("~ " + home, PrivateFolders.of(folder.resolve("game"), nowhere, home.toString())
                    .clean(folder.resolve("game") + " " + home));
        }
    }
}
