package moe.vitamin.minecraft.mcp.orchestrator.client;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;

record StartReport(Path file) implements ClientLauncher.Started {

    static final String ENDED = "ended ";

    private static final String STARTED = "started";
    private static final String REFUSED = "refused ";
    private static final Duration POLL = Duration.ofMillis(50);

    static StartReport create() throws IOException {
        return new StartReport(Files.createTempFile("vitaminmcp-start-", ".txt"));
    }

    boolean isAwaited() {
        return Files.exists(file);
    }

    void started() throws IOException {
        tell(STARTED);
    }

    void refused(String why) throws IOException {
        tell(REFUSED + String.valueOf(why).replaceAll("\\R", " "));
    }

    void ended(int exit) throws IOException {
        tell(ENDED + exit);
    }

    void awaitStart(Duration limit) throws IOException {
        long until = System.nanoTime() + limit.toNanos();
        while (told(STARTED).isEmpty()) {
            Optional<String> refusal = told(REFUSED);
            if (refusal.isPresent()) {
                throw DetachedStart.refusal(refusal.get());
            }
            if (System.nanoTime() > until) {
                throw new UnknownStartException("the program that starts MultiMC did not say whether it did");
            }
            try {
                Thread.sleep(POLL);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new UnknownStartException("the wait for the start of MultiMC was interrupted");
            }
        }
    }

    @Override
    public OptionalInt exit() {
        try {
            return told(ENDED).filter(code -> code.matches("-?\\d{1,10}")).stream()
                    .mapToInt(code -> (int) Long.parseLong(code)).findFirst();
        } catch (IOException unreadable) {
            return OptionalInt.empty();
        }
    }

    @Override
    public boolean isRunning() {
        return isAwaited() && exit().isEmpty();
    }

    @Override
    public void close() {
        file.toFile().delete();
    }

    private void tell(String line) throws IOException {
        Files.writeString(file, line + "\n", StandardOpenOption.APPEND);
    }

    private Optional<String> told(String word) throws IOException {
        String text = new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
        List<String> whole = text.substring(0, text.lastIndexOf('\n') + 1).lines().toList();
        return whole.stream().filter(line -> line.startsWith(word)).findFirst().map(line -> line.substring(word.length()));
    }
}
