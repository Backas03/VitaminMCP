package moe.vitamin.minecraft.mcp.orchestrator.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.FileStore;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileAttributeView;
import java.nio.file.attribute.FileStoreAttributeView;
import java.nio.file.attribute.FileTime;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

class MultiMcTest {

    @TempDir
    Path temporary;

    private Stage stage;

    @BeforeEach
    void setUp() throws IOException {
        stage = new Stage(temporary);
    }

    @AfterEach
    void tearDown() throws IOException {
        stage.close();
    }

    private MultiMc find() throws LaunchException {
        return MultiMc.find(stage.executable.toString(), null);
    }

    private void settings(String text) throws IOException {
        Files.writeString(stage.launcherFolder.resolve("multimc.cfg"), text);
    }

    private static LaunchException notFound(String launcher, String data) {
        LaunchException refused = assertThrows(LaunchException.class, () -> MultiMc.find(launcher, data));
        assertEquals(LaunchError.LAUNCHER_NOT_FOUND, refused.error(), refused.getMessage());
        return refused;
    }

    @Test
    void findsTheInstancesBesideTheProgram() throws Exception {
        MultiMc found = find();

        assertEquals(stage.executable, found.executable());
        assertEquals(stage.instances, found.instances());
        assertEquals(List.of("--launch", "one", "--server", "two"), found.arguments("one", "two"));
    }

    @Test
    void theInstanceFolderMayBeMissingRelativeFullOrEscaped() throws Exception {
        settings("Language=ko\n#InstanceDir=elsewhere\n");
        assertEquals(stage.instances, find().instances());

        Path beside = Files.createDirectory(stage.root.resolve("월드 #1 é"));
        settings("InstanceDir = ../월드 \\#1 é\r\nLanguage=ko\r\n");
        assertEquals(beside, find().instances());

        settings("InstanceDir=old\nInstanceDir=" + beside.toString().replace("\\", "\\\\").replace("#", "\\#") + "\n");
        assertEquals(beside, find().instances());
    }

    @Test
    void theDataFolderCanBeNamedAndIsPassedOn() throws Exception {
        Path data = Files.createDirectory(stage.root.resolve("데이터 폴더"));
        LaunchException empty = notFound(stage.executable.toString(), data.toString());
        assertTrue(empty.getMessage().contains(MultiMc.LAUNCHER_DATA), empty.getMessage());

        Files.writeString(data.resolve("multimc.cfg"), "InstanceDir=mine\n");
        Files.createDirectory(data.resolve("mine"));
        MultiMc found = MultiMc.find(stage.executable.toString(), data.toString());

        assertEquals(data.resolve("mine"), found.instances());
        assertEquals(List.of("--dir", data.toString(), "--launch", "one", "--server", "two"),
                found.arguments("one", "two"));
    }

    @Test
    void aMacAppKeepsItsDataInsideTheBundle() throws Exception {
        Path app = stage.root.resolve("MultiMC.app");
        Path program = Stage.program(
                Files.createDirectories(app.resolve("Contents").resolve("MacOS")).resolve("MultiMC"), Stage.windowsProgram());
        Files.createDirectories(app.resolve("Data").resolve("instances"));
        Files.writeString(app.resolve("Data").resolve("multimc.cfg"), "");

        assertEquals(app.resolve("Data").resolve("instances"), MultiMc.find(program.toString(), "").instances());
        notFound(app.toString(), "");
    }

    @Test
    void onlyAFullPathToAProgramIsTaken() {
        for (String launcher : new String[] {null, " ", "MultiMC.exe", "./MultiMC.exe", "bad\0name",
            stage.launcherFolder.toString(), stage.launcherFolder.resolve("gone.exe").toString()}) {
            LaunchException refused = notFound(launcher, null);
            assertTrue(refused.getMessage().contains(MultiMc.LAUNCHER), refused.getMessage());
            assertTrue(refused.getMessage().contains("sk the person"), refused.getMessage());
        }
        notFound(stage.executable.toString(), "data");
    }

    @Test
    void anInstanceFolderThatIsGoneIsNotMade() throws Exception {
        settings("InstanceDir=gone\n");

        notFound(stage.executable.toString(), null);

        assertFalse(Files.exists(stage.launcherFolder.resolve("gone")));
    }

    @Nested
    @EnabledOnOs(OS.WINDOWS)
    class OnWindows {

        @Test
        void aShareIsRefusedByItsName() throws Exception {
            assertTrue(notFound("\\\\no-such-server\\share\\MultiMC.exe", null).getMessage().contains("network"));
            assertTrue(notFound(stage.executable.toString(), "//no-such-server/share").getMessage().contains("network"));
            settings("InstanceDir=//no-such-server/share/instances\n");
            assertTrue(notFound(stage.executable.toString(), null).getMessage().contains("network"));
            settings("InstanceDir=\\\\\\\\no-such-server\\\\share\\\\instances\n");
            assertTrue(notFound(stage.executable.toString(), null).getMessage().contains("network"));
        }
    }

    @Test
    void aNetworkDriveIsToldFromADisk() throws IOException {
        assertTrue(LocalPath.isRemote(new Store("NTFS", "data (\\\\server\\share)")));
        assertTrue(LocalPath.isRemote(new Store("nfs4", "/home (server:/home)")));
        assertTrue(LocalPath.isRemote(new Store("CIFS", "/mnt (//server/share)")));
        assertFalse(LocalPath.isRemote(new Store("NTFS", "System (C:)")));
        assertFalse(LocalPath.isRemote(new Store("ext4", "/ (/dev/sda1)")));
        assertFalse(LocalPath.isRemote(Files.getFileStore(stage.root)));
    }

    @Test
    void theErrorsKeepOtherSettingsToThemselves() throws Exception {
        settings("ProxyPass=hunter2\nInstanceDir=gone\n");

        LaunchException refused = notFound(stage.executable.toString(), null);

        assertFalse(refused.toString().contains("hunter2"));
    }

    @Test
    void theStartOfTheGameIsSeenInTheInstance() throws Exception {
        Path instance = Files.createDirectory(stage.instances.resolve("one"));
        Path settings = Files.writeString(instance.resolve("instance.cfg"), "name=one\nlastLaunchTime=17\n");
        MultiMc.StartSign sign = MultiMc.startSign(instance);
        assertFalse(sign.isGiven());

        change(settings, "name=two\nlastLaunchTime=17\n", 1);
        assertFalse(sign.isGiven());
        Files.delete(settings);
        assertFalse(sign.isGiven());
        change(settings, "lastLaunchTime=18\nname=two\n", 2);
        assertTrue(sign.isGiven());
    }

    @Test
    void theFirstStartOfAllIsSeenAsWell() throws Exception {
        Path instance = Files.createDirectory(stage.instances.resolve("one"));
        Path settings = Files.writeString(instance.resolve("instance.cfg"), "name=one\n");
        MultiMc.StartSign sign = MultiMc.startSign(instance);
        assertFalse(sign.isGiven());

        change(settings, "name=one\nlastLaunchTime=1766700000000\n", 1);
        assertTrue(sign.isGiven());
    }

    @Test
    void fromVersion26TheGameNeedsNoIntermediary() {
        assertTrue(MultiMc.components("1.21.11", "0.20.1").contains("net.fabricmc.intermediary"));
        assertFalse(MultiMc.components("26.1.2", "0.20.1").contains("net.fabricmc.intermediary"));
        assertEquals("""
                {
                    "components": [
                        {
                            "important": true,
                            "uid": "net.minecraft",
                            "version": "26.1.2"
                        },
                        {
                            "uid": "net.fabricmc.fabric-loader",
                            "version": "0.20.1"
                        }
                    ],
                    "formatVersion": 1
                }
                """, MultiMc.components("26.1.2", "0.20.1"));
    }

    private static void change(Path file, String text, int seconds) throws IOException {
        Files.writeString(file, text);
        Files.setLastModifiedTime(file, FileTime.fromMillis(System.currentTimeMillis() + seconds * 1000L));
    }

    private static final class Store extends FileStore {

        private final String type;
        private final String description;

        private Store(String type, String description) {
            this.type = type;
            this.description = description;
        }

        @Override
        public String name() {
            return "store";
        }

        @Override
        public String type() {
            return type;
        }

        @Override
        public boolean isReadOnly() {
            return false;
        }

        @Override
        public long getTotalSpace() {
            return 0;
        }

        @Override
        public long getUsableSpace() {
            return 0;
        }

        @Override
        public long getUnallocatedSpace() {
            return 0;
        }

        @Override
        public boolean supportsFileAttributeView(Class<? extends FileAttributeView> view) {
            return false;
        }

        @Override
        public boolean supportsFileAttributeView(String name) {
            return false;
        }

        @Override
        public <V extends FileStoreAttributeView> V getFileStoreAttributeView(Class<V> view) {
            return null;
        }

        @Override
        public Object getAttribute(String attribute) {
            return Optional.empty();
        }

        @Override
        public String toString() {
            return description;
        }
    }
}
