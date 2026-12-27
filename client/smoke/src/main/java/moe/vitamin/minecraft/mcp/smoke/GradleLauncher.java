package moe.vitamin.minecraft.mcp.smoke;

import java.io.File;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

final class GradleLauncher implements Launcher {

    private final Settings settings;
    private final Duration start;
    private final Set<String> known = new HashSet<>();
    private final Set<String> logs = new HashSet<>();

    private final Path onPath;

    GradleLauncher(Settings settings, Duration start) {
        this(settings, start, null);
    }

    GradleLauncher(Settings settings, Duration start, Path onPath) {
        this.onPath = onPath;
        this.settings = settings;
        this.start = start;
    }

    @Override
    public RunningClient start(Launch launch) {
        Process process = settings.clientDirectory() == null ? null : run(launch);
        try {
            RunningClient client = Handshakes.await(settings.home(), known, start, process);
            known.add(client.instanceId());
            return client;
        } catch (RuntimeException e) {
            if (process != null) {
                RunningClient.stop(process, 0);
            }
            throw e;
        }
    }

    static List<String> command(Settings settings, Launch launch, boolean windows) {
        List<String> command = new ArrayList<>();
        command.add(settings.clientDirectory().resolve(windows ? "gradlew.bat" : "gradlew").toString());
        command.add("--no-daemon");
        if (settings.clientJavaHome() != null) {
            command.add("-Dorg.gradle.java.home=" + settings.clientJavaHome());
        }
        command.add(":" + settings.mc() + ":markerClient");
        Map<String, String> properties = new LinkedHashMap<>();
        properties.put("marker.server", launch.server());
        properties.put("marker.home", settings.home().toString());
        put(properties, "marker.pack", launch.pack());
        put(properties, "marker.run", launch.run());
        put(properties, "marker.username", launch.username());
        put(properties, "marker.allowed", launch.allowed());
        if (!launch.options().isEmpty()) {
            command.add("--init-script");
            command.add(settings.clientDirectory().resolveSibling("ci").resolve("marker-options.gradle").toString());
            properties.put("marker.options", String.join(",", launch.options()));
        }
        properties.forEach((name, value) -> command.add("-P" + name + "=" + value));
        return command;
    }

    static void putFirst(Map<String, String> environment, Path directory) {
        environment.merge("PATH", directory.toAbsolutePath().toString(),
                (path, first) -> first + File.pathSeparator + path);
    }

    private static void put(Map<String, String> properties, String name, Object value) {
        if (value != null) {
            properties.put(name, value.toString());
        }
    }

    String log(Launch launch) {
        String name = launch.run() == null ? "client" : "client-" + launch.run();
        return name + (logs.add(name) ? ".log" : "-again.log");
    }

    private Process run(Launch launch) {
        boolean windows = System.getProperty("os.name").toLowerCase(Locale.ROOT).startsWith("windows");
        File output = settings.out().resolve(log(launch)).toFile();
        Path directory = settings.clientDirectory();
        ProcessBuilder builder = new ProcessBuilder(command(settings, launch, windows))
                .directory(directory.toFile())
                .redirectErrorStream(true)
                .redirectOutput(output);
        if (settings.clientJavaHome() != null) {
            builder.environment().put("JAVA_HOME", settings.clientJavaHome().toString());
        }
        if (onPath != null) {
            putFirst(builder.environment(), onPath);
        }
        try {
            return builder.start();
        } catch (IOException e) {
            throw new SmokeException("cannot start the client: " + e);
        }
    }
}
