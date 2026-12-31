package moe.vitamin.minecraft.mcp.server;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.util.List;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;

final class StandInFfmpeg {

    static final String WORKS = "works";
    static final String WITHOUT_LIBX264 = "without libx264";
    static final String FAILS = "fails";
    static final String FAILS_SILENTLY = "fails silently";
    static final String HANGS = "hangs";
    static final String NEVER_ANSWERS = "never answers";
    static final String SAID = "[mjpeg @ 0x1] This picture cannot be read";

    private static final String SLEEPS = "sleeps";
    private static final Duration PATIENCE = Duration.ofSeconds(60);

    private StandInFfmpeg() {
    }

    static Ffmpeg with(UnaryOperator<String> environment) {
        return with(environment, PATIENCE, PATIENCE);
    }

    static Ffmpeg with(UnaryOperator<String> environment, Duration check, Duration encode) {
        return new Ffmpeg(environment, "Linux", StandInFfmpeg::command, check, encode);
    }

    static Path in(Path folder, String behaviour) throws IOException {
        return Files.writeString(Files.createDirectories(folder).resolve("ffmpeg"), behaviour);
    }

    static List<ProcessHandle> hanging(Path program) throws IOException {
        Path pids = pids(program);
        return !Files.exists(pids) ? List.of() : Files.readAllLines(pids).stream()
                .flatMap(pid -> ProcessHandle.of(Long.parseLong(pid)).stream())
                .filter(ProcessHandle::isAlive).toList();
    }

    static List<String> command(Path program) {
        return List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-XX:TieredStopAtLevel=1", "-cp", System.getProperty("java.class.path"),
                StandInFfmpeg.class.getName(), program.toString());
    }

    private static Path pids(Path program) {
        return program.resolveSibling("pids");
    }

    public static void main(String[] args) throws Exception {
        Path program = Path.of(args[0]);
        String behaviour = args[1].equals(SLEEPS) ? SLEEPS : Files.readString(program);
        if (args[args.length - 1].equals("-encoders") && !behaviour.equals(NEVER_ANSWERS)) {
            System.out.println(" V....D libx264rgb           libx264 H.264 (codec h264)");
            if (!behaviour.equals(WITHOUT_LIBX264)) {
                System.out.println(" V....D libx264              libx264 H.264 (codec h264)");
            }
            return;
        }
        switch (behaviour) {
            case WORKS -> {
                byte[] film = System.in.readAllBytes();
                int pictures = 0;
                for (int i = 0; i < film.length - 1; i++) {
                    if (film[i] == (byte) 0xFF && film[i + 1] == (byte) 0xD8) {
                        pictures++;
                    }
                }
                Files.writeString(Path.of(args[args.length - 1]), pictures + " pictures");
            }
            case FAILS -> {
                System.err.println();
                System.err.println(SAID);
                System.err.println("and more. ".repeat(100_000));
                System.exit(1);
            }
            case FAILS_SILENTLY -> {
                System.in.readAllBytes();
                System.exit(3);
            }
            default -> {
                if (!behaviour.equals(SLEEPS)) {
                    new ProcessBuilder(Stream.concat(command(program).stream(),
                            Stream.of(SLEEPS)).toList()).inheritIO().start();
                }
                Files.write(pids(program), (ProcessHandle.current().pid() + "\n")
                                .getBytes(StandardCharsets.UTF_8),
                        StandardOpenOption.CREATE, StandardOpenOption.APPEND);
                Thread.sleep(Duration.ofMinutes(10));
            }
        }
    }
}
