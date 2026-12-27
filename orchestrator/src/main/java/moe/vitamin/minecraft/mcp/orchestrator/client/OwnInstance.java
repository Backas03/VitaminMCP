package moe.vitamin.minecraft.mcp.orchestrator.client;

import java.io.IOException;
import java.nio.file.DirectoryIteratorException;
import java.nio.file.DirectoryStream;
import java.nio.file.FileSystemException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;
import moe.vitamin.minecraft.mcp.contract.client.ModConfigFile;

record OwnInstance(Path folder, String minecraft, boolean isNew, List<String> unfinished) {

    static final String FABRIC_LOADER = "0.20.1";
    static final String MARKER = "vitaminmcp.properties";

    private static final String PREFIX = "vitaminmcp-";
    private static final String UNFINISHED = ".tmp";
    private static final Pattern OURS_UNFINISHED =
            Pattern.compile("vitaminmcp-.+-fabric-.+\\.[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}\\.tmp");
    private static final String MOD = "vitaminmcp-client-mod-";
    private static final String ALLOWED_SERVERS = "localhost,127.0.0.1,[::1]";
    private static final String OPTIONS = """
            onboardAccessibility:false
            skipMultiplayerWarning:true
            joinedFirstServer:true
            tutorialStep:none
            soundCategory_master:0.0
            """;
    private static final int RENAME_TRIES = 10;
    private static final long RENAME_PAUSE_MILLIS = 200;

    static OwnInstance prepare(Path instances, String minecraft) throws LaunchException {
        Path folder = instances.resolve(PREFIX + minecraft + "-fabric-" + FABRIC_LOADER);
        List<String> unfinished = unfinishedIn(instances);
        if (Files.exists(folder, LinkOption.NOFOLLOW_LINKS)) {
            OwnInstance instance = new OwnInstance(folder, minecraft, false, unfinished);
            instance.refuseWhenNotOurs();
            instance.refuseWhenChanged();
            return instance;
        }
        OwnInstance instance = new OwnInstance(folder, minecraft, true, unfinished);
        instance.create();
        return instance;
    }

    private static List<String> unfinishedIn(Path instances) throws LaunchException {
        List<String> found = new ArrayList<>();
        try (DirectoryStream<Path> folders = Files.newDirectoryStream(instances, PREFIX + "*" + UNFINISHED)) {
            for (Path folder : folders) {
                String name = folder.getFileName().toString();
                if (OURS_UNFINISHED.matcher(name).matches()) {
                    found.add(name);
                }
            }
        } catch (IOException | DirectoryIteratorException unreadable) {
            throw new LaunchException(LaunchError.LAUNCH_FAILED,
                    "The instance folder " + instances + " cannot be read. Tell the person.", unreadable);
        }
        return List.copyOf(found);
    }

    static Optional<String> refusingControl(Path instances) throws IOException {
        try (DirectoryStream<Path> folders = Files.newDirectoryStream(instances, PREFIX + "*")) {
            for (Path folder : folders) {
                if (!Files.notExists(folder.resolve(MARKER)) && refusesControl(folder)) {
                    return Optional.of(folder.getFileName().toString());
                }
            }
        }
        return Optional.empty();
    }

    String name() {
        return folder.getFileName().toString();
    }

    String title() {
        return "VitaminMCP " + minecraft;
    }

    void place(Path modJar) throws LaunchException {
        Path mods = folder.resolve(MultiMc.GAME_FOLDER).resolve("mods");
        Path placed = mods.resolve(MOD + minecraft + ".jar");
        try {
            Files.createDirectories(mods);
            try (DirectoryStream<Path> ours = Files.newDirectoryStream(mods, MOD + "*.jar")) {
                for (Path other : ours) {
                    if (!other.equals(placed)) {
                        Files.move(other, other.resolveSibling(other.getFileName() + ".disabled"),
                                StandardCopyOption.REPLACE_EXISTING);
                    }
                }
            }
            if (Files.isRegularFile(placed, LinkOption.NOFOLLOW_LINKS) && Files.mismatch(modJar, placed) < 0) {
                return;
            }
            Path unfinished = Files.createTempFile(mods, MOD, ".tmp");
            try {
                Files.copy(modJar, unfinished, StandardCopyOption.REPLACE_EXISTING);
                Files.move(unfinished, placed, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } finally {
                Files.deleteIfExists(unfinished);
            }
        } catch (IOException failure) {
            throw new LaunchException(LaunchError.LAUNCH_FAILED, "The mod could not be put into the instance \"" + title()
                    + "\". If a game of that instance is open, ask the person to close it, and then call again.", failure);
        }
    }

    private void create() throws LaunchException {
        Path unfinished = folder.resolveSibling(name() + "." + UUID.randomUUID() + UNFINISHED);
        try {
            Path game = Files.createDirectory(unfinished).resolve(MultiMc.GAME_FOLDER);
            Files.createDirectories(game.resolve("mods"));
            Files.writeString(game.resolve("options.txt"), OPTIONS);
            ModConfigFile.createWithoutControl(game.resolve("config"), ALLOWED_SERVERS);
            Files.writeString(unfinished.resolve(MARKER), """
                    # VitaminMCP made this instance and starts it. Change or delete it as you like.
                    minecraft=%s
                    fabric-loader=%s
                    """.formatted(minecraft, FABRIC_LOADER));
            Files.writeString(unfinished.resolve(MultiMc.COMPONENTS), MultiMc.components(minecraft, FABRIC_LOADER));
            Files.writeString(unfinished.resolve(MultiMc.INSTANCE_SETTINGS), MultiMc.instanceSettings(title()));
            rename(unfinished, folder);
        } catch (IOException failure) {
            throw new LaunchException(LaunchError.LAUNCH_FAILED, "The instance \"" + title() + "\" could not be made in "
                    + folder.getParent() + ". Tell the person. If a folder " + unfinished.getFileName()
                    + " is left there, they can delete it.", failure);
        }
    }

    static void rename(Path unfinished, Path folder) throws IOException {
        for (int tries = 1; ; tries++) {
            try {
                Files.move(unfinished, folder, StandardCopyOption.ATOMIC_MOVE);
                return;
            } catch (FileSystemException heldByAnother) {
                if (tries == RENAME_TRIES) {
                    throw heldByAnother;
                }
                try {
                    Thread.sleep(RENAME_PAUSE_MILLIS);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw heldByAnother;
                }
            }
        }
    }

    private void refuseWhenNotOurs() throws LaunchException {
        IOException cause = null;
        try {
            if (Files.isRegularFile(folder.resolve(MARKER)) && isInPlace(folder)) {
                return;
            }
        } catch (IOException unreadable) {
            cause = unreadable;
        }
        throw new LaunchException(LaunchError.INSTANCE_NOT_OURS, "The folder " + folder + " was not made by VitaminMCP, "
                + "or something in it leads elsewhere. Nothing in it was changed. Ask the person to rename or remove "
                + "it, and a new instance is made on the next call; do not do that for them.", cause);
    }

    private void refuseWhenChanged() throws LaunchException {
        Optional<String> reason;
        IOException cause = null;
        try {
            reason = MultiMc.whyItCannotRun(folder, minecraft, FABRIC_LOADER);
        } catch (IOException unreadable) {
            reason = Optional.of("its files cannot be read");
            cause = unreadable;
        }
        if (reason.isPresent()) {
            throw new LaunchException(LaunchError.INSTANCE_CHANGED, "The instance \"" + title() + "\" was changed: "
                    + reason.get() + ". Ask the person to undo that, or to delete the instance in MultiMC or rename its "
                    + "folder " + folder + ", and a new one is made on the next call; do not do that for them.", cause);
        }
    }

    private static boolean refusesControl(Path folder) {
        try {
            if (!isInPlace(folder)) {
                return true;
            }
            for (String game : List.of(MultiMc.GAME_FOLDER, MultiMc.PREFERRED_GAME_FOLDER)) {
                if (ModConfigFile.refusesControl(folder.resolve(game).resolve("config"))) {
                    return true;
                }
            }
            return false;
        } catch (IOException unreadable) {
            return true;
        }
    }

    private static boolean isInPlace(Path folder) throws IOException {
        Path place = folder.getParent().toRealPath().resolve(folder.getFileName());
        if (!isReal(place)) {
            return false;
        }
        for (String inside : List.of(MARKER, MultiMc.INSTANCE_SETTINGS, MultiMc.COMPONENTS)) {
            if (!isReal(place.resolve(inside))) {
                return false;
            }
        }
        for (String game : List.of(MultiMc.GAME_FOLDER, MultiMc.PREFERRED_GAME_FOLDER)) {
            for (String inside : List.of("", "mods", "config", "config/" + ModConfigFile.NAME)) {
                if (!isReal(place.resolve(game).resolve(inside))) {
                    return false;
                }
            }
        }
        return true;
    }

    private static boolean isReal(Path place) throws IOException {
        return !Files.exists(place, LinkOption.NOFOLLOW_LINKS) || place.toRealPath().equals(place);
    }
}
