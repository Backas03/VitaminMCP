package moe.vitamin.minecraft.mcp.orchestrator.client;

import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;

final class SystemTool {

    static final boolean WINDOWS = System.getProperty("os.name").startsWith("Windows");
    static final Duration LIMIT = Duration.ofSeconds(15);

    private static final Pattern INTEGRITY_LEVEL = Pattern.compile("(?<![\\w-])S-1-16-\\d+(?![\\w-])");
    private static final Set<String> MEDIUM = Set.of("S-1-16-8192", "S-1-16-8448");
    private static final Pattern VOLUME =
            Pattern.compile("\\\\\\\\\\?\\\\Volume\\{[0-9a-fA-F]{8}(-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}}\\\\");
    private static final int LONGEST_ANSWER = 256 * 1024;
    private static final int DOS_HEADER = 64;
    private static final int PLACE_OF_THE_NEXT_HEADER = 60;
    private static final short MZ = 0x5A4D;
    private static final int PE = 0x00004550;

    record Answer(int exit, String text, boolean ended) {
    }

    private SystemTool() {
    }

    static String path(String name) throws IOException {
        if (!WINDOWS) {
            return name;
        }
        String root = System.getenv("SystemRoot");
        if (root == null || root.isBlank()) {
            throw new IOException("SystemRoot is not set, so the Windows folder is unknown");
        }
        return Path.of(root, "System32", name + ".exe").toString();
    }

    static boolean hasOrdinaryRights() throws IOException {
        return WINDOWS
                ? isMedium(output(List.of(path("whoami"), "/groups", "/fo", "csv", "/nh")))
                : isOrdinaryUser(output(List.of(path("id"), "-u")));
    }

    static boolean isMedium(String groups) {
        List<String> levels = INTEGRITY_LEVEL.matcher(groups).results().map(MatchResult::group).toList();
        return !levels.isEmpty() && MEDIUM.containsAll(levels);
    }

    static boolean isOrdinaryUser(String id) {
        return id.strip().matches("[1-9]\\d*");
    }

    static boolean isProgram(Path file) throws IOException {
        return Files.isRegularFile(file) && Files.isExecutable(file) && (!WINDOWS || isWindowsProgram(file));
    }

    static boolean isWindowsProgram(Path file) throws IOException {
        try (FileChannel in = FileChannel.open(file)) {
            ByteBuffer first = read(in, 0, DOS_HEADER);
            if (first.remaining() < DOS_HEADER || first.getShort(0) != MZ) {
                return false;
            }
            ByteBuffer next = read(in, Integer.toUnsignedLong(first.getInt(PLACE_OF_THE_NEXT_HEADER)), Integer.BYTES);
            return next.remaining() == Integer.BYTES && next.getInt(0) == PE;
        }
    }

    static boolean isDisk(Path root) throws IOException {
        Answer answer = run(new ProcessBuilder(path("mountvol"), root.toString(), "/L"), "", LIMIT);
        return answer.ended() && answer.exit() == 0 && isVolume(answer.text());
    }

    static boolean isVolume(String answer) {
        return VOLUME.matcher(answer).matches();
    }

    static Instant startOfAProcessNow() throws IOException {
        Process waiting = new ProcessBuilder(path("sort")).start();
        try {
            return waiting.info().startInstant()
                    .orElseThrow(() -> new IOException("This system does not tell when a process started"));
        } finally {
            waiting.destroyForcibly();
        }
    }

    static Answer run(ProcessBuilder builder, String input, Duration limit) throws IOException {
        Process process = builder.redirectErrorStream(true).start();
        Answer none = new Answer(-1, "", false);
        try {
            return CompletableFuture.supplyAsync(() -> talk(process, input), SystemTool::onItsOwnThread)
                    .thenCombine(process.onExit(), (text, ended) -> new Answer(ended.exitValue(), text, true))
                    .exceptionally(failed -> none)
                    .completeOnTimeout(none, limit.toMillis(), TimeUnit.MILLISECONDS)
                    .join();
        } finally {
            process.destroyForcibly();
        }
    }

    private static String talk(Process process, String input) {
        try {
            try (OutputStream out = process.getOutputStream()) {
                out.write(input.getBytes(StandardCharsets.UTF_8));
            }
            byte[] answer = process.getInputStream().readNBytes(LONGEST_ANSWER);
            if (answer.length == LONGEST_ANSWER) {
                throw new IOException("The answer has no end");
            }
            return new String(answer, StandardCharsets.UTF_8).strip();
        } catch (IOException broken) {
            process.destroyForcibly();
            throw new UncheckedIOException(broken);
        }
    }

    private static void onItsOwnThread(Runnable task) {
        Thread thread = new Thread(task, "client-launch-answer");
        thread.setDaemon(true);
        thread.start();
    }

    private static ByteBuffer read(FileChannel in, long from, int length) throws IOException {
        ByteBuffer bytes = ByteBuffer.allocate(length).order(ByteOrder.LITTLE_ENDIAN);
        int got;
        do {
            got = in.read(bytes, from + bytes.position());
        } while (got >= 0 && bytes.hasRemaining());
        return bytes.flip();
    }

    private static String output(List<String> command) throws IOException {
        Answer answer = run(new ProcessBuilder(command), "", LIMIT);
        if (!answer.ended() || answer.exit() != 0) {
            throw new IOException(Path.of(command.getFirst()).getFileName() + " gave no answer");
        }
        return answer.text();
    }
}
