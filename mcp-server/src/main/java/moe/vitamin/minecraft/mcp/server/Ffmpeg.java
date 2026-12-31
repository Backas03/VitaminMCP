package moe.vitamin.minecraft.mcp.server;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.function.UnaryOperator;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import java.util.stream.StreamSupport;
import moe.vitamin.minecraft.mcp.contract.client.Recording;

final class Ffmpeg {

    static final String SETTING = "VITAMINMCP_FFMPEG";

    private static final String NOT_FOUND = "No ffmpeg with libx264 was found, so the video is "
            + Videos.A_GIF + ". With ffmpeg installed and this MCP server restarted it is an MP4.";
    private static final List<String> HOMEBREW = List.of("/opt/homebrew/bin", "/usr/local/bin");
    private static final Pattern LIBX264 = Pattern.compile("(?m)^\\s*V\\S*\\s+libx264\\s");
    private static final Duration CHECK_LIMIT = Duration.ofSeconds(5);
    private static final Duration ENCODE_LIMIT = Duration.ofSeconds(35);
    private static final Duration DEATH_LIMIT = Duration.ofSeconds(5);
    private static final int MAX_LISTED_BYTES = 256 * 1024;
    private static final int MAX_SAID_BYTES = 4 * 1024;
    private static final int MAX_SAID_CHARS = 200;

    private final UnaryOperator<String> environment;
    private final String os;
    private final Function<Path, List<String>> command;
    private final Duration checkLimit;
    private final Duration encodeLimit;
    private Path working;

    record Found(Path program, String note) {
    }

    Ffmpeg() {
        this(System::getenv, System.getProperty("os.name"), program -> List.of(program.toString()),
                CHECK_LIMIT, ENCODE_LIMIT);
    }

    Ffmpeg(UnaryOperator<String> environment, String os, Function<Path, List<String>> command,
            Duration checkLimit, Duration encodeLimit) {
        this.environment = environment;
        this.os = os;
        this.command = command;
        this.checkLimit = checkLimit;
        this.encodeLimit = encodeLimit;
    }

    Found find() {
        if (working != null && Files.isRegularFile(working)) {
            return new Found(working, null);
        }
        String set = environment.apply(SETTING);
        if (set != null && !set.isBlank()) {
            Path named = absolute(set);
            String problem = named == null ? "is not an absolute path" : whyNot(named);
            return problem == null ? works(named) : new Found(null, SETTING + "="
                    + ClientReport.printable(set, MAX_SAID_CHARS) + " " + problem + ", so the "
                    + "video is " + Videos.A_GIF + ". With that corrected and this MCP server "
                    + "restarted it is an MP4.");
        }
        for (Path program : installed()) {
            if (whyNot(program) == null) {
                return works(program);
            }
        }
        return new Found(null, NOT_FOUND);
    }

    private Found works(Path program) {
        working = program;
        return new Found(program, null);
    }

    private Set<Path> installed() {
        Path here = Path.of("").toAbsolutePath();
        String name = os.startsWith("Windows") ? "ffmpeg.exe" : "ffmpeg";
        String path = environment.apply("PATH");
        Set<Path> programs = new LinkedHashSet<>();
        Stream.concat(
                        path == null ? Stream.empty() : Stream.of(path.split(File.pathSeparator)),
                        os.startsWith("Mac") ? HOMEBREW.stream() : Stream.empty())
                .map(Ffmpeg::absolute)
                .filter(folder -> folder != null && !ofAProject(folder, here))
                .map(folder -> folder.resolve(name))
                .filter(Files::isRegularFile)
                .forEach(programs::add);
        return programs;
    }

    private static boolean ofAProject(Path folder, Path here) {
        return folder.startsWith(here) || StreamSupport.stream(folder.spliterator(), false)
                .anyMatch(part -> part.toString().equalsIgnoreCase("node_modules"));
    }

    private static Path absolute(String path) {
        try {
            Path given = Path.of(path.replace("\"", "").strip());
            return given.isAbsolute() ? given.normalize() : null;
        } catch (InvalidPathException e) {
            return null;
        }
    }

    private String whyNot(Path program) {
        if (!Files.isRegularFile(program)) {
            return "is not there";
        }
        Process process;
        try {
            process = start(program, List.of("-hide_banner", "-encoders"),
                    ProcessBuilder.Redirect.PIPE, ProcessBuilder.Redirect.DISCARD);
        } catch (IOException e) {
            return "cannot be run (" + ClientReport.printable(e.getMessage(), MAX_SAID_CHARS) + ")";
        }
        try {
            CompletableFuture<String> listed = read(process.getInputStream(), MAX_LISTED_BYTES);
            if (!process.waitFor(checkLimit.toMillis(), TimeUnit.MILLISECONDS)) {
                return "did not answer within " + checkLimit.toSeconds() + " seconds";
            }
            return process.exitValue() == 0 && LIBX264.matcher(listed.completeOnTimeout(
                            "", checkLimit.toMillis(), TimeUnit.MILLISECONDS).join()).find()
                    ? null : "has no libx264";
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted while looking for ffmpeg", e);
        } finally {
            kill(process);
        }
    }

    void encode(Path program, Timeline pictures, Path file, CompletableFuture<Void> stopped)
            throws IOException {
        Process process = start(program, List.of("-hide_banner", "-loglevel", "error",
                "-f", "image2pipe", "-framerate", String.valueOf(Recording.FRAMES_PER_SECOND),
                "-c:v", "mjpeg", "-i", "pipe:0", "-an",
                "-vf", "scale=in_color_matrix=bt601:in_range=full:out_color_matrix=bt709"
                        + ":out_range=tv,format=yuv420p",
                "-c:v", "libx264", "-preset", "veryfast", "-crf", "21",
                "-movflags", "+faststart", "-color_primaries", "bt709", "-color_trc", "bt709",
                "-colorspace", "bt709", "-f", "mp4", "-y", file.toString()),
                ProcessBuilder.Redirect.DISCARD, ProcessBuilder.Redirect.PIPE);
        CompletableFuture<Void> late = new CompletableFuture<>();
        late.completeOnTimeout(null, encodeLimit.toMillis(), TimeUnit.MILLISECONDS)
                .thenRun(() -> kill(process));
        stopped.thenRun(() -> kill(process));
        try {
            CompletableFuture<String> said = read(process.getErrorStream(), MAX_SAID_BYTES);
            boolean taken = feed(process, pictures);
            int exit = process.waitFor();
            if (stopped.isDone()) {
                throw new IllegalStateException("cancelled: the video was not finished.");
            }
            if (exit != 0 || !taken) {
                throw new IOException(late.isDone()
                        ? "it was not done after " + encodeLimit.toSeconds() + " seconds"
                        : firstLine(said, exit));
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted while making the video", e);
        } finally {
            late.cancel(false);
            kill(process);
            process.onExit().completeOnTimeout(
                    process, DEATH_LIMIT.toMillis(), TimeUnit.MILLISECONDS).join();
        }
    }

    private static boolean feed(Process process, Timeline pictures) {
        try (OutputStream input = process.getOutputStream()) {
            byte[] picture = pictures.next();
            while (picture != null) {
                input.write(picture);
                picture = pictures.next();
            }
            return true;
        } catch (IOException endedEarly) {
            return false;
        }
    }

    private static String firstLine(CompletableFuture<String> said, int exit) {
        return said.completeOnTimeout("", DEATH_LIMIT.toMillis(), TimeUnit.MILLISECONDS).join()
                .lines().map(line -> ClientReport.printable(line, MAX_SAID_CHARS).strip())
                .filter(line -> !line.isEmpty()).findFirst()
                .orElse("it ended with exit code " + exit);
    }

    private Process start(Path program, List<String> arguments, ProcessBuilder.Redirect output,
            ProcessBuilder.Redirect errors) throws IOException {
        List<String> whole = new ArrayList<>(command.apply(program));
        whole.addAll(arguments);
        return new ProcessBuilder(whole).directory(program.getParent().toFile())
                .redirectOutput(output).redirectError(errors).start();
    }

    private static CompletableFuture<String> read(InputStream stream, int most) {
        CompletableFuture<String> read = new CompletableFuture<>();
        Thread thread = new Thread(() -> {
            ByteArrayOutputStream kept = new ByteArrayOutputStream();
            byte[] chunk = new byte[4 * 1024];
            try (stream) {
                for (int length = stream.read(chunk); length >= 0; length = stream.read(chunk)) {
                    kept.write(chunk, 0, Math.min(length, most - kept.size()));
                }
            } catch (IOException endedWithTheProcess) {
                kept.write('\n');
            }
            read.complete(kept.toString(StandardCharsets.UTF_8));
        }, "VitaminMCP-ffmpeg-output");
        thread.setDaemon(true);
        thread.start();
        return read;
    }

    private static void kill(Process process) {
        if (process.isAlive()) {
            List<ProcessHandle> started = process.descendants().toList();
            process.destroyForcibly();
            started.forEach(ProcessHandle::destroyForcibly);
        }
    }
}
