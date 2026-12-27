package moe.vitamin.minecraft.mcp.orchestrator.client;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

record MultiMc(Path executable, Optional<Path> givenData, Path instances) {

    static final String LAUNCHER = "VITAMINMCP_CLIENT_LAUNCHER";
    static final String LAUNCHER_DATA = "VITAMINMCP_CLIENT_LAUNCHER_DATA";
    static final String GAME_FOLDER = "minecraft";
    static final String PREFERRED_GAME_FOLDER = ".minecraft";
    static final String INSTANCE_SETTINGS = "instance.cfg";
    static final String COMPONENTS = "mmc-pack.json";

    private static final String SETTINGS = "multimc.cfg";
    private static final String STARTED = "lastLaunchTime";
    private static final String GAME = "net.minecraft";
    private static final String LOADER = "net.fabricmc.fabric-loader";
    private static final int FIRST_WITHOUT_INTERMEDIARY = 26;
    private static final Pattern VERSION = Pattern.compile("(\\d{1,6}(?:\\.\\d{1,6})*)([-+].*)?");

    static MultiMc find(String launcher, String launcherData) throws LaunchException {
        if (launcher == null || launcher.isBlank()) {
            throw new LaunchException(LaunchError.LAUNCHER_NOT_FOUND, LAUNCHER + " is not set. Ask the person to set it "
                    + "to the full path of their MultiMC program and to restart VitaminMCP; do not set it for them.");
        }
        Path executable = LocalPath.full(LAUNCHER, launcher);
        boolean program;
        IOException cause = null;
        try {
            program = SystemTool.isProgram(executable);
        } catch (IOException unreadable) {
            program = false;
            cause = unreadable;
        }
        if (!program) {
            throw new LaunchException(LaunchError.LAUNCHER_NOT_FOUND, LAUNCHER + " names " + executable
                    + ", and that is not a program of this system. On Windows it is MultiMC.exe, on macOS "
                    + "MultiMC.app/Contents/MacOS/MultiMC. Ask the person to correct it; do not change it for them.",
                    cause);
        }
        LocalPath.real(LAUNCHER, executable);

        Optional<Path> given = launcherData == null || launcherData.isBlank()
                ? Optional.empty()
                : Optional.of(LocalPath.full(LAUNCHER_DATA, launcherData));
        Path data = given.orElseGet(() -> dataBeside(executable));
        Path settings = data.resolve(SETTINGS);
        if (!Files.isRegularFile(settings)) {
            throw new LaunchException(LaunchError.LAUNCHER_NOT_FOUND, "There is no " + SETTINGS + " in " + data
                    + ". Ask the person to start MultiMC once. If it keeps its data elsewhere, they set " + LAUNCHER_DATA
                    + " to that folder and restart VitaminMCP; do not set it for them.");
        }
        LocalPath.real("The data folder of MultiMC", settings);
        return new MultiMc(executable, given, instancesOf(data, settings));
    }

    List<String> arguments(String instance, String address) {
        List<String> arguments = new ArrayList<>();
        givenData.ifPresent(data -> arguments.addAll(List.of("--dir", data.toString())));
        arguments.addAll(List.of("--launch", instance, "--server", address));
        return arguments;
    }

    boolean isMacApp() {
        return isMacApp(executable);
    }

    static String instanceSettings(String name) {
        return """
                InstanceType=OneSix
                name=%s
                OverrideMemory=true
                MaxMemAlloc=2048
                """.formatted(name);
    }

    static String components(String minecraft, String loader) {
        int first = Integer.parseInt(minecraft.substring(0, minecraft.indexOf('.')));
        String intermediary = first >= FIRST_WITHOUT_INTERMEDIARY ? "" : """
                        {
                            "dependencyOnly": true,
                            "uid": "net.fabricmc.intermediary",
                            "version": "%s"
                        },
                """.formatted(minecraft);
        return """
                {
                    "components": [
                        {
                            "important": true,
                            "uid": "%s",
                            "version": "%s"
                        },
                %s        {
                            "uid": "%s",
                            "version": "%s"
                        }
                    ],
                    "formatVersion": 1
                }
                """.formatted(GAME, minecraft, intermediary, LOADER, loader);
    }

    static Optional<String> whyItCannotRun(Path instance, String minecraft, String loader) throws IOException {
        for (String needed : List.of(INSTANCE_SETTINGS, COMPONENTS)) {
            if (!Files.isRegularFile(instance.resolve(needed))) {
                return Optional.of("its " + needed + " is gone");
            }
        }
        if (Files.exists(instance.resolve(PREFERRED_GAME_FOLDER))) {
            return Optional.of("it has a " + PREFERRED_GAME_FOLDER + " folder, which MultiMC uses instead of "
                    + GAME_FOLDER);
        }
        JsonNode components;
        try {
            components = new ObjectMapper().readTree(Files.readAllBytes(instance.resolve(COMPONENTS))).path("components");
        } catch (JsonProcessingException damaged) {
            return Optional.of("its " + COMPONENTS + " is damaged");
        }
        if (!version(components, GAME).equals(Optional.of(minecraft))) {
            return Optional.of("it no longer runs Minecraft " + minecraft);
        }
        Optional<String> found = version(components, LOADER);
        if (found.isEmpty()) {
            return Optional.of("Fabric Loader is gone or turned off");
        }
        return found.filter(version -> isAtLeast(version, loader)).isPresent()
                ? Optional.empty()
                : Optional.of("its Fabric Loader is older than " + loader);
    }

    static StartSign startSign(Path instance) throws IOException {
        Path settings = instance.resolve(INSTANCE_SETTINGS);
        return new StartSign(settings, value(settings, STARTED));
    }

    static final class StartSign {

        private final Path settings;
        private final Optional<String> before;
        private FileTime seen;

        private StartSign(Path settings, Optional<String> before) {
            this.settings = settings;
            this.before = before;
        }

        boolean isGiven() {
            try {
                FileTime changed = Files.getLastModifiedTime(settings);
                if (changed.equals(seen)) {
                    return false;
                }
                boolean given = !value(settings, STARTED).equals(before);
                seen = changed;
                return given;
            } catch (IOException beingReplaced) {
                return false;
            }
        }
    }

    private static Path dataBeside(Path executable) {
        Path folder = executable.getParent();
        return isMacApp(executable) ? folder.getParent().resolveSibling("Data") : folder;
    }

    private static boolean isMacApp(Path executable) {
        return executable.getParent().endsWith(Path.of("Contents", "MacOS"));
    }

    private static Path instancesOf(Path data, Path settings) throws LaunchException {
        String what = "The instance folder of MultiMC";
        String configured;
        try {
            configured = value(settings, "InstanceDir").filter(folder -> !folder.isBlank()).orElse("instances");
        } catch (IOException unreadable) {
            throw new LaunchException(LaunchError.LAUNCHER_NOT_FOUND,
                    settings + " cannot be read. Tell the person.", unreadable);
        }
        Path instances = LocalPath.under(data, what, configured);
        if (!Files.isDirectory(instances)) {
            throw new LaunchException(LaunchError.LAUNCHER_NOT_FOUND, "MultiMC keeps its instances in " + instances
                    + ", and that folder is not there. Ask the person to start MultiMC once.");
        }
        return LocalPath.real(what, instances);
    }

    private static Optional<String> value(Path file, String key) throws IOException {
        Optional<String> found = Optional.empty();
        try (BufferedReader lines = new BufferedReader(
                new InputStreamReader(Files.newInputStream(file), StandardCharsets.UTF_8))) {
            for (String line = lines.readLine(); line != null; line = lines.readLine()) {
                int equals = line.indexOf('=');
                if (equals >= 0 && line.substring(0, equals).strip().equals(key)) {
                    found = Optional.of(unescape(line.substring(equals + 1).strip()));
                }
            }
        }
        return found;
    }

    private static String unescape(String written) {
        StringBuilder value = new StringBuilder();
        for (int i = 0; i < written.length(); i++) {
            char next = written.charAt(i);
            if (next == '#') {
                break;
            }
            if (next == '\\' && i + 1 < written.length()) {
                char escaped = written.charAt(++i);
                next = switch (escaped) {
                    case 'n' -> '\n';
                    case 't' -> '\t';
                    default -> escaped;
                };
            }
            value.append(next);
        }
        return value.toString().strip();
    }

    private static Optional<String> version(JsonNode components, String uid) {
        for (JsonNode component : components) {
            if (component.path("uid").asText().equals(uid) && !component.path("disabled").asBoolean()) {
                return Optional.of(component.path("version").asText());
            }
        }
        return Optional.empty();
    }

    private static boolean isAtLeast(String found, String needed) {
        Matcher version = VERSION.matcher(found);
        if (!version.matches()) {
            return false;
        }
        int order = Arrays.compare(numbers(version.group(1)), numbers(needed));
        String rest = version.group(2);
        return order > 0 || order == 0 && (rest == null || rest.startsWith("+"));
    }

    private static int[] numbers(String version) {
        return Arrays.stream(version.split("\\.")).mapToInt(Integer::parseInt).toArray();
    }
}
