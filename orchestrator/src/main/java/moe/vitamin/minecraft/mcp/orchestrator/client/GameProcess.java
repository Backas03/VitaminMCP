package moe.vitamin.minecraft.mcp.orchestrator.client;

import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import moe.vitamin.minecraft.mcp.contract.client.LifelineLine;

final class GameProcess {

    private static final Set<String> JAVA = Set.of("java", "javaw", "java.exe", "javaw.exe");
    private static final Duration SAME_START = Duration.ofSeconds(2);
    private static final Duration KILLED = Duration.ofSeconds(5);

    private GameProcess() {
    }

    static Optional<ProcessHandle> find(LifelineLine.Game told, Instant asked) {
        return ProcessHandle.of(told.pid())
                .filter(ProcessHandle::isAlive)
                .filter(process -> isJava(process.info()))
                .filter(process -> process.info().startInstant()
                        .filter(started -> !started.isBefore(asked))
                        .filter(started -> isSame(started, Instant.ofEpochMilli(told.started())))
                        .isPresent());
    }

    static boolean end(ProcessHandle game, Duration patience) {
        if (isGone(game, patience)) {
            return true;
        }
        game.destroyForcibly();
        return isGone(game, KILLED);
    }

    private static boolean isGone(ProcessHandle game, Duration limit) {
        return game.onExit().thenApply(ended -> true)
                .completeOnTimeout(false, limit.toMillis(), TimeUnit.MILLISECONDS)
                .join();
    }

    private static boolean isJava(ProcessHandle.Info info) {
        return info.command().map(command -> JAVA.contains(Path.of(command).getFileName().toString().toLowerCase(Locale.ROOT)))
                .orElse(false);
    }

    private static boolean isSame(Instant one, Instant other) {
        return Duration.between(one, other).abs().compareTo(SAME_START) <= 0;
    }
}
