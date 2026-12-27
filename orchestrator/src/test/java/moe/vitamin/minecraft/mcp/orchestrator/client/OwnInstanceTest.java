package moe.vitamin.minecraft.mcp.orchestrator.client;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class OwnInstanceTest {

    private static final String NAME = "vitaminmcp-1.21.8-fabric-0.20.1";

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

    private OwnInstance prepare(String minecraft) throws LaunchException {
        return OwnInstance.prepare(stage.instances, minecraft);
    }

    private LaunchException refused(LaunchError error) {
        LaunchException refused = assertThrows(LaunchException.class, () -> prepare("1.21.8"));
        assertEquals(error, refused.error(), refused.getMessage());
        assertTrue(refused.getMessage().contains("sk the person"), refused.getMessage());
        return refused;
    }

    @Test
    void theFirstCallMakesAWholeInstance() throws Exception {
        OwnInstance made = prepare("1.21.8");

        assertTrue(made.isNew());
        assertEquals(NAME, made.name());
        assertEquals(List.of("My World", NAME), Stage.names(stage.instances));
        Path folder = stage.instances.resolve(NAME);
        assertEquals(List.of("instance.cfg", "minecraft", "mmc-pack.json", "vitaminmcp.properties"), Stage.names(folder));
        assertEquals(List.of("config", "mods", "options.txt"), Stage.names(folder.resolve("minecraft")));
        assertEquals("""
                InstanceType=OneSix
                name=VitaminMCP 1.21.8
                OverrideMemory=true
                MaxMemAlloc=2048
                """, Files.readString(folder.resolve("instance.cfg")));
        assertEquals("""
                {
                    "components": [
                        {
                            "important": true,
                            "uid": "net.minecraft",
                            "version": "1.21.8"
                        },
                        {
                            "dependencyOnly": true,
                            "uid": "net.fabricmc.intermediary",
                            "version": "1.21.8"
                        },
                        {
                            "uid": "net.fabricmc.fabric-loader",
                            "version": "0.20.1"
                        }
                    ],
                    "formatVersion": 1
                }
                """, Files.readString(folder.resolve("mmc-pack.json")));
        assertEquals("""
                onboardAccessibility:false
                skipMultiplayerWarning:true
                joinedFirstServer:true
                tutorialStep:none
                soundCategory_master:0.0
                """, Files.readString(folder.resolve("minecraft/options.txt")));
        Properties mod = new Properties();
        try (InputStream in = Files.newInputStream(folder.resolve("minecraft/config/vitaminmcp-client.properties"))) {
            mod.load(in);
        }
        assertEquals(Map.of("allowed-servers", "localhost,127.0.0.1,[::1]"), mod);
    }

    @Test
    void whatThePersonChangedStaysAsItIs() throws Exception {
        Path folder = prepare("1.21.8").folder();
        List<Path> changed = List.of(folder.resolve("instance.cfg"), folder.resolve("minecraft/options.txt"),
                folder.resolve("minecraft/config/vitaminmcp-client.properties"),
                folder.resolve("minecraft/mods/sodium.jar"), folder.resolve("vitaminmcp.properties"));
        for (Path file : changed) {
            Files.writeString(file, "InstanceType=OneSix\nMaxMemAlloc=8192\n");
        }
        Files.writeString(folder.resolve("mmc-pack.json"), MultiMc.components("1.21.8", "0.21.0"));

        OwnInstance found = prepare("1.21.8");

        assertFalse(found.isNew());
        for (Path file : changed) {
            assertEquals("InstanceType=OneSix\nMaxMemAlloc=8192\n", Files.readString(file));
        }
        assertEquals(MultiMc.components("1.21.8", "0.21.0"), Files.readString(folder.resolve("mmc-pack.json")));
    }

    @ParameterizedTest
    @ValueSource(strings = {"0.20.1", "0.20.1+build.3", "0.20.10", "0.21", "1.0.0"})
    void aLoaderThatIsNotOlderIsKept(String loader) throws Exception {
        Path folder = prepare("1.21.8").folder();
        Files.writeString(folder.resolve("mmc-pack.json"), MultiMc.components("1.21.8", loader));

        assertFalse(prepare("1.21.8").isNew());
    }

    @ParameterizedTest
    @ValueSource(strings = {"0.20.0", "0.9.9", "0.20", "0.20.1-beta.1", "newest", ""})
    void anOlderOrUnknownLoaderIsAChange(String loader) throws Exception {
        Path folder = prepare("1.21.8").folder();
        Files.writeString(folder.resolve("mmc-pack.json"), MultiMc.components("1.21.8", loader));

        assertTrue(refused(LaunchError.INSTANCE_CHANGED).getMessage().contains("older"));
    }

    @Test
    void anotherGameVersionOrNoFabricIsAChange() throws Exception {
        Path pack = prepare("1.21.8").folder().resolve("mmc-pack.json");
        for (String content : List.of(
                MultiMc.components("1.21.7", "0.20.1"),
                MultiMc.components("1.21.8", "0.20.1").replace("net.fabricmc.fabric-loader", "org.quiltmc.quilt-loader"),
                MultiMc.components("1.21.8", "0.20.1").replace(
                        "\"uid\": \"net.fabricmc.fabric-loader\"", "\"disabled\": true, \"uid\": \"net.fabricmc.fabric-loader\""),
                "{", "[]", "")) {
            Files.writeString(pack, content);
            refused(LaunchError.INSTANCE_CHANGED);
            assertEquals(content, Files.readString(pack));
        }
        Files.delete(pack);
        refused(LaunchError.INSTANCE_CHANGED);
    }

    @Test
    void anInstanceTheLauncherWouldRunElsewhereIsAChange() throws Exception {
        Path folder = prepare("1.21.8").folder();
        Files.createDirectory(folder.resolve(".minecraft"));
        assertTrue(refused(LaunchError.INSTANCE_CHANGED).getMessage().contains(".minecraft"));
        Files.delete(folder.resolve(".minecraft"));

        Files.delete(folder.resolve("instance.cfg"));
        refused(LaunchError.INSTANCE_CHANGED);
    }

    @Test
    void aFolderWithoutOurMarkIsLeftAlone() throws Exception {
        Path folder = prepare("1.21.8").folder();
        Files.delete(folder.resolve("vitaminmcp.properties"));
        List<String> before = Stage.names(folder);

        refused(LaunchError.INSTANCE_NOT_OURS);

        assertEquals(before, Stage.names(folder));
    }

    @Test
    void aFileWithOurNameIsLeftAlone() throws Exception {
        Files.writeString(stage.instances.resolve(NAME), "mine");

        refused(LaunchError.INSTANCE_NOT_OURS);

        assertEquals("mine", Files.readString(stage.instances.resolve(NAME)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "minecraft", "minecraft/mods", "minecraft/config"})
    void aFolderThatLeadsElsewhereIsNotOurs(String inside) throws Exception {
        Path folder = prepare("1.21.8").folder();
        Path place = inside.isEmpty() ? folder : folder.resolve(inside);
        Path elsewhere = stage.root.resolve("elsewhere");
        Files.move(place, elsewhere);
        Stage.link(place, elsewhere);
        try {
            List<String> before = Stage.names(elsewhere);
            refused(LaunchError.INSTANCE_NOT_OURS);
            assertEquals(before, Stage.names(elsewhere));
            assertEquals(Optional.of(NAME), OwnInstance.refusingControl(stage.instances));
        } finally {
            Files.delete(place);
        }
    }

    @Test
    void whatAnotherProgramHoldsForAMomentIsRenamedLater() throws Exception {
        Path unfinished = Files.writeString(stage.root.resolve("unfinished"), "whole");
        Path finished = stage.root.resolve("finished");
        InputStream held = new FileInputStream(unfinished.toFile());
        CompletableFuture<Void> release = CompletableFuture.runAsync(() -> assertDoesNotThrow(held::close),
                CompletableFuture.delayedExecutor(500, TimeUnit.MILLISECONDS));

        try {
            OwnInstance.rename(unfinished, finished);
        } finally {
            release.get(20, TimeUnit.SECONDS);
        }

        assertEquals("whole", Files.readString(finished));
    }

    @Test
    void anInstanceThatWasDeletedIsMadeAgain() throws Exception {
        Path folder = prepare("1.21.8").folder();
        Files.move(folder, stage.root.resolve("deleted"));

        assertTrue(prepare("1.21.8").isNew());
    }

    @Test
    void onlyModsWithOurNameAreReplaced() throws Exception {
        OwnInstance instance = prepare("1.21.8");
        Path mods = instance.folder().resolve("minecraft/mods");
        Files.writeString(mods.resolve("sodium.jar"), "sodium");
        Files.writeString(mods.resolve("vitaminmcp-client-mod-1.21.8.jar"), "older");
        Files.writeString(mods.resolve("vitaminmcp-client-mod-1.21.8 (1).jar"), "a copy");

        instance.place(stage.modJar);

        assertEquals(List.of("sodium.jar", "vitaminmcp-client-mod-1.21.8 (1).jar.disabled",
                "vitaminmcp-client-mod-1.21.8.jar"), Stage.names(mods));
        assertEquals("sodium", Files.readString(mods.resolve("sodium.jar")));
        assertEquals("the mod", Files.readString(mods.resolve("vitaminmcp-client-mod-1.21.8.jar")));
    }

    @Test
    void theSameModIsNotWrittenAgain() throws Exception {
        OwnInstance instance = prepare("1.21.8");
        instance.place(stage.modJar);
        Path placed = instance.folder().resolve("minecraft/mods/vitaminmcp-client-mod-1.21.8.jar");
        Files.setLastModifiedTime(placed, FileTime.fromMillis(1_000_000));

        instance.place(stage.modJar);

        assertEquals(1_000_000, Files.getLastModifiedTime(placed).toMillis());
    }

    @Test
    void aMissingModIsAFailedLaunchAndLeavesNothingBehind() throws Exception {
        OwnInstance instance = prepare("1.21.8");

        LaunchException failed = assertThrows(LaunchException.class, () -> instance.place(stage.root.resolve("no.jar")));

        assertEquals(LaunchError.LAUNCH_FAILED, failed.error());
        assertEquals(List.of(), Stage.names(instance.folder().resolve("minecraft/mods")));
    }

    @Test
    void oneRefusalOfControlCountsForEveryVersion() throws Exception {
        prepare("1.21.8");
        Path other = prepare("26.1.2").folder();
        assertEquals(Optional.empty(), OwnInstance.refusingControl(stage.instances));

        Path config = other.resolve("minecraft/config/vitaminmcp-client.properties");
        String made = Files.readString(config);
        Files.writeString(config, made + "control=false\n");
        assertEquals(Optional.of(other.getFileName().toString()), OwnInstance.refusingControl(stage.instances));

        Files.writeString(config, made + "control=true\n");
        assertEquals(Optional.empty(), OwnInstance.refusingControl(stage.instances));

        stage.unreadable(config);
        assertEquals(Optional.of(other.getFileName().toString()), OwnInstance.refusingControl(stage.instances));
    }

    @Test
    void aFolderOfThePersonSaysNothingAboutControl() throws Exception {
        Path config = Files.createDirectories(stage.instances.resolve("vitaminmcp-notes/minecraft/config"));
        Files.writeString(config.resolve("vitaminmcp-client.properties"), "control=false\n");

        assertEquals(Optional.empty(), OwnInstance.refusingControl(stage.instances));
    }

    @Test
    void theLoaderIsTheOneTheModIsBuiltFor() throws IOException {
        Properties client = new Properties();
        try (InputStream in = Files.newInputStream(Path.of("../client/client-mod/gradle.properties"))) {
            client.load(in);
        }
        assertEquals(client.getProperty("fabric.loader.version"), OwnInstance.FABRIC_LOADER);
    }
}
