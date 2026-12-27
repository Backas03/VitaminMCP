package moe.vitamin.minecraft.mcp.orchestrator.client;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.Socket;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import moe.vitamin.minecraft.mcp.contract.client.LaunchAddress;
import moe.vitamin.minecraft.mcp.contract.client.LaunchTicket;
import moe.vitamin.minecraft.mcp.contract.client.LifelineLine;

public final class StandIn {

    static final String FILES = "stand-in";
    static final UUID INSTANCE = UUID.fromString("6f0f3f0e-6f7b-4a3e-9a53-0c1f6a2f9d11");

    private static final Duration LONGEST = Duration.ofSeconds(60);
    private static final Path HERE = Path.of("").toAbsolutePath();

    private StandIn() {
    }

    public static void main(String[] args) throws Exception {
        Thread end = new Thread(() -> {
            try {
                Thread.sleep(LONGEST);
            } catch (InterruptedException early) {
                Thread.currentThread().interrupt();
            }
            Runtime.getRuntime().halt(3);
        });
        end.setDaemon(true);
        end.start();
        switch (args[0]) {
            case "sleep" -> Thread.sleep(LONGEST);
            case "talk" -> talk();
            case "leave" -> System.exit(Integer.parseInt(args[1]));
            case "resident" -> resident();
            case "game" -> game(args[1]);
            case "server" -> server(args[1].equals("detached") ? DetachedStart::start : StandIn::startDirectly);
            default -> asked(args);
        }
    }

    static Path files(Path launcherFolder) {
        return launcherFolder.resolve(FILES);
    }

    static Path prepare(Path launcherFolder, Path home) throws IOException {
        Path files = Files.createDirectory(files(launcherFolder));
        Files.writeString(files.resolve("home"), home.toString());
        return files;
    }

    static ClientLauncher.Started startDirectly(Path executable, List<String> arguments) throws IOException {
        Process launcher = new ProcessBuilder(java(gameClassPath(), arguments.toArray(String[]::new)))
                .directory(executable.getParent().toFile())
                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .start();
        return () -> launcher.isAlive() ? OptionalInt.empty() : OptionalInt.of(launcher.exitValue());
    }

    static Path program(Path launcherFolder) throws IOException {
        Path files = files(launcherFolder);
        List<String> entries = new ArrayList<>();
        for (String entry : gameClassPath().split(File.pathSeparator)) {
            Path from = Path.of(entry);
            Path to = files.resolve("classes-" + entries.size() + (Files.isDirectory(from) ? "" : ".jar"));
            copy(from, to);
            entries.add(launcherFolder.relativize(to).toString());
        }
        String arguments = "-cp \"" + String.join(File.pathSeparator, entries) + "\" " + StandIn.class.getName();
        if (!SystemTool.WINDOWS) {
            return Stage.program(launcherFolder.resolve("MultiMC"),
                    ("#!/bin/sh\nexec \"" + javaProgram() + "\" " + arguments + " \"$@\"\n").getBytes(StandardCharsets.UTF_8));
        }
        Files.writeString(files.resolve("java"), javaProgram() + "\n" + arguments);
        return compiled("stand-in.cs", launcherFolder.resolve("StandIn.exe"));
    }

    static Path tellsWhatItWasGiven(Path folder) throws IOException {
        return SystemTool.WINDOWS
                ? compiled("tell.cs", folder.resolve("Tell.exe"))
                : Stage.program(folder.resolve("Tell"),
                        "#!/bin/sh\nprintf '%s\\n' \"$0\" \"$@\" > given\nexit 42\n".getBytes(StandardCharsets.UTF_8));
    }

    private static Path compiled(String name, Path program) throws IOException {
        Path source = program.resolveSibling(name);
        try (InputStream in = Objects.requireNonNull(StandIn.class.getResourceAsStream(name))) {
            Files.copy(in, source);
        }
        SystemTool.Answer compiled = SystemTool.run(new ProcessBuilder(
                Path.of(System.getenv("SystemRoot"), "Microsoft.NET", "Framework64", "v4.0.30319", "csc.exe").toString(),
                "/nologo", "/target:winexe", "/out:" + program, source.toString()), "", Duration.ofSeconds(60));
        if (compiled.exit() != 0) {
            throw new IOException("The stand-in was not compiled: " + compiled.text());
        }
        return program;
    }

    static String gameClassPath() {
        return classPath(StandIn.class, SystemTool.class, LaunchTicket.class);
    }

    private static String classPath(Class<?>... parts) {
        return Arrays.stream(parts).map(StandIn::origin).distinct().collect(Collectors.joining(File.pathSeparator));
    }

    static String serverClassPath() {
        return classPath(StandIn.class, ClientLauncher.class, LaunchTicket.class,
                ObjectMapper.class, JsonFactory.class, JsonFormat.class);
    }

    static List<String> java(String classPath, String... args) {
        List<String> command = new ArrayList<>(List.of(javaProgram(), "-cp", classPath, StandIn.class.getName()));
        command.addAll(List.of(args));
        return command;
    }

    private static String javaProgram() {
        return Path.of(System.getProperty("java.home"), "bin", SystemTool.WINDOWS ? "javaw.exe" : "java").toString();
    }

    private static String origin(Class<?> part) {
        try {
            return Path.of(part.getProtectionDomain().getCodeSource().getLocation().toURI()).toString();
        } catch (URISyntaxException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private static void copy(Path from, Path to) throws IOException {
        try (Stream<Path> all = Files.walk(from)) {
            for (Path one : all.toList()) {
                Files.copy(one, to.resolve(from.relativize(one).toString()));
            }
        }
    }

    private static void talk() {
        while (!System.out.checkError()) {
            System.out.println("and another thing");
        }
    }

    private static void asked(String[] args) throws Exception {
        write("asked", String.join("\n", args));
        write("folder", HERE.toString());
        write("environment", String.join("\n", System.getenv().keySet()));
        write("launcher.pid", written(ProcessHandle.current()));
        write("launcher.parent", ProcessHandle.current().parent().map(StandIn::written).orElse("0 " + Instant.EPOCH));
        if (Files.exists(files(HERE).resolve("ignores"))) {
            return;
        }
        if (Files.exists(files(HERE).resolve("resident.pid"))) {
            write("handed-over", args[args.length - 1]);
            return;
        }
        startGame(args[args.length - 1]);
        Thread.sleep(LONGEST);
    }

    private static void resident() throws Exception {
        write("resident.pid", written(ProcessHandle.current()));
        Path request = files(HERE).resolve("handed-over");
        while (!Files.exists(request)) {
            Thread.sleep(20);
        }
        startGame(Files.readString(request));
        Thread.sleep(LONGEST);
    }

    private static void startGame(String address) throws IOException {
        new ProcessBuilder(java(System.getProperty("java.class.path"), "game", address))
                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .start();
    }

    private static void game(String address) throws Exception {
        useHome();
        ProcessHandle self = ProcessHandle.current();
        write("game.pid", written(self));
        LaunchTicket ticket = LaunchTicket.take(LaunchAddress.launchId(address).orElseThrow());
        try (Socket socket = new Socket(InetAddress.getByAddress(new byte[] {127, 0, 0, 1}), ticket.lifelinePort())) {
            new LifelineLine.GameSecret(ticket.gameSecret()).write(socket.getOutputStream());
            if (!(LifelineLine.read(socket.getInputStream()) instanceof LifelineLine.ServerSecret answer)
                    || !ticket.isServerSecret(answer.secret())) {
                return;
            }
            new LifelineLine.Game(self.pid(), self.info().startInstant().orElseThrow().toEpochMilli(),
                    INSTANCE, "Some Player").write(socket.getOutputStream());
            LifelineLine.read(socket.getInputStream());
            new LifelineLine.Instance(INSTANCE).write(socket.getOutputStream());
            new LifelineLine.Joining().write(socket.getOutputStream());
            LifelineLine.read(socket.getInputStream());
            LifelineLine.read(socket.getInputStream());
        } catch (IOException ended) {
            write("game.ended", ended.getClass().getSimpleName());
        }
    }

    private static void server(ClientLauncher.Starter starter) throws Exception {
        useHome();
        ClientLauncher launcher = new ClientLauncher(
                Files.readString(files(HERE).resolve("program")), null, () -> true, starter,
                GameProcess::end, ClientLauncher.Limits.USUAL);
        ClientLauncher.Status status = launcher.begin(new ClientLauncher.Request(
                "a", 25565, "1.21.8", Path.of(Files.readString(files(HERE).resolve("mod"))), false, (id, name) -> false));
        while (status.instanceId().isEmpty() || status.phase() != ClientLauncher.Phase.JOINING) {
            if (status.failure().isPresent()) {
                write("server.failed", status.message());
                return;
            }
            status = launcher.await(Duration.ofSeconds(30));
        }
        write("server.playing", "yes");
        Thread.sleep(LONGEST);
    }

    static Optional<ProcessHandle> process(String written) {
        String[] parts = written.split(" ");
        return ProcessHandle.of(Long.parseLong(parts[0]))
                .filter(found -> found.info().startInstant().filter(Instant.parse(parts[1])::equals).isPresent());
    }

    private static String written(ProcessHandle process) {
        return process.pid() + " " + process.info().startInstant().orElse(Instant.EPOCH);
    }

    private static void useHome() throws IOException {
        System.setProperty("user.home", Files.readString(files(HERE).resolve("home")));
    }

    private static void write(String name, String text) throws IOException {
        Path unfinished = Files.writeString(files(HERE).resolve(name + ".tmp"), text);
        Files.move(unfinished, files(HERE).resolve(name), StandardCopyOption.ATOMIC_MOVE);
    }
}
