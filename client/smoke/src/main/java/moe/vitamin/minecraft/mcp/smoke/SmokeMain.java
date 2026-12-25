package moe.vitamin.minecraft.mcp.smoke;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

final class SmokeMain {

    private SmokeMain() {
    }

    public static void main(String[] args) {
        System.exit(run());
    }

    private static int run() {
        try {
            Spec spec = Spec.load(Path.of(System.getProperty("smoke.spec")));
            Settings settings = Settings.from(spec, System::getProperty, System.getenv());
            return smoke(spec, settings);
        } catch (IOException | SmokeException | IllegalArgumentException e) {
            System.err.println("smoke: " + e.getMessage());
            return Judge.UNUSABLE;
        }
    }

    static int smoke(Spec spec, Settings settings) throws IOException {
        SmokeRun.requireNoCaptures(settings.out());
        Process client = null;
        SmokeRun run = null;
        try (ClientControl control = new ClientControl(settings.clientPort(), settings.clientToken());
                Transport transport = transport(spec, settings)) {
            try {
                client = settings.clientDirectory() == null ? null : launch(settings);
                Process launched = client;
                run = new SmokeRun(spec, transport, control, settings.out(),
                        () -> launched == null || launched.isAlive(),
                        new SmokeRun.Timeouts(
                                Duration.ofMinutes(15), Duration.ofMinutes(5), Duration.ofMinutes(3)));
                return settings.control()
                        ? controlled(spec, settings, transport, control, run, client)
                        : judged(settings, run.run(settings.shots()));
            } finally {
                finish(settings, control, client, run);
            }
        }
    }

    private static int controlled(Spec spec, Settings settings, Transport transport, ClientControl control,
            SmokeRun run, Process client) throws IOException {
        try (Desktop desktop = new RealDesktop(
                () -> client == null ? Stream.empty() : client.toHandle().descendants())) {
            ControlRun checks = new ControlRun(spec, transport, control, desktop,
                    settings.out().resolve("extra"), run::takeAside, Duration.ofSeconds(8));
            run.report().put("control", checks.report());
            int exit = judged(settings, run.run(settings.shots(), checks));
            return exit == 0 && !checks.passed() ? 1 : exit;
        }
    }

    private static int judged(Settings settings, Judge.Verdict verdict) throws IOException {
        verdict.messages().forEach(System.out::println);
        Files.writeString(settings.out().resolve("judge.json"), Json.write(verdict.report()));
        return verdict.exitCode();
    }

    private static void finish(Settings settings, ClientControl control, Process client, SmokeRun run)
            throws IOException {
        if (client != null && run != null) {
            run.report().put("memory", ProcessMemory.of(client.toHandle()));
        }
        if (run != null) {
            run.report().put("mc", settings.mc());
            String report = Json.write(run.report());
            Files.writeString(settings.out().resolve("smoke.json"), report);
            System.out.println("smoke: " + report);
        }
        try {
            control.quit();
        } catch (SmokeException e) {
            System.err.println("smoke: " + e.getMessage());
        }
        if (client != null) {
            stop(client);
        }
    }

    private static Transport transport(Spec spec, Settings settings) throws IOException {
        if (settings.commands().equals("agent")) {
            String home = System.getenv("VITAMINMCP_HOME");
            Path root = home == null || home.isBlank()
                    ? Path.of(System.getProperty("user.home"), ".vitaminmcp")
                    : Path.of(home);
            return AgentTransport.fromHandshake(root, spec.integer("run", "agentTransport", "mcpPort"));
        }
        ServerDirectory.prepare(settings.serverDirectory(), settings.server(), settings.eula());
        return StdinTransport.start(
                List.of(settings.serverJava(), "-Xmx2G", "-jar", settings.serverJar().toString(), "nogui"),
                settings.serverDirectory(),
                settings.out().resolve("server.log"),
                Duration.ofMinutes(10));
    }

    private static Process launch(Settings settings) throws IOException {
        boolean windows = System.getProperty("os.name").toLowerCase(Locale.ROOT).startsWith("windows");
        List<String> command = new ArrayList<>();
        command.add(settings.clientDirectory().resolve(windows ? "gradlew.bat" : "gradlew").toString());
        command.add("--no-daemon");
        command.add(":" + settings.mc() + ":markerClient");
        Map<String, String> properties = Map.of(
                "marker.server", settings.server(),
                "marker.out", settings.out().toString(),
                "marker.port", Integer.toString(settings.clientPort()),
                "marker.token", settings.clientToken(),
                "marker.pack", String.valueOf(settings.pack()));
        properties.forEach((name, value) -> command.add("-P" + name + "=" + value));
        File log = settings.out().resolve("client.log").toFile();
        ProcessBuilder builder = new ProcessBuilder(command)
                .directory(settings.clientDirectory().toFile())
                .redirectErrorStream(true)
                .redirectOutput(log);
        builder.environment().remove("MARKER_TOKEN");
        if (settings.clientJavaHome() != null) {
            builder.environment().put("JAVA_HOME", settings.clientJavaHome().toString());
        }
        return builder.start();
    }

    private static void stop(Process client) {
        try {
            if (!client.waitFor(2, TimeUnit.MINUTES)) {
                client.descendants().forEach(ProcessHandle::destroyForcibly);
                client.destroyForcibly();
            }
        } catch (InterruptedException e) {
            client.destroyForcibly();
            Thread.currentThread().interrupt();
        }
    }
}
