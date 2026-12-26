package moe.vitamin.minecraft.mcp.testkit;

import java.io.IOException;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import moe.vitamin.minecraft.mcp.bot.core.BotRunner;
import moe.vitamin.minecraft.mcp.orchestrator.ManagedServer;
import moe.vitamin.minecraft.mcp.orchestrator.PaperDownloader;
import moe.vitamin.minecraft.mcp.orchestrator.VersionMatrix;

/** Runs one scenario against every version in the matrix. */
public final class MatrixRunner {

    /** Servers started at once. */
    public static final int DEFAULT_PARALLELISM = 2;

    /** Ports are allocated in pairs from here, so versions never collide. */
    private static final int BASE_PORT = 25700;

    private final Path workDirectory;
    private final Path agentJar;
    private final Path runnerJar;
    private final Path worldTemplate;
    private final Path javaHome;
    private final int parallelism;

    public MatrixRunner(
            Path workDirectory, Path agentJar, Path runnerJar, Path worldTemplate, Path javaHome) {
        this(workDirectory, agentJar, runnerJar, worldTemplate, javaHome, DEFAULT_PARALLELISM);
    }

    public MatrixRunner(
            Path workDirectory, Path agentJar, Path runnerJar, Path worldTemplate, Path javaHome,
            int parallelism) {
        if (parallelism < 1) {
            throw new IllegalArgumentException("parallelism must be at least 1");
        }
        this.workDirectory = workDirectory;
        this.agentJar = agentJar;
        this.runnerJar = runnerJar;
        this.worldTemplate = worldTemplate;
        this.javaHome = javaHome;
        this.parallelism = parallelism;
    }

    /** Runs {@code scenario} on every version. */
    public MatrixResult run(VersionMatrix matrix, String scenario, Duration startupTimeout) {
        ExecutorService pool = Executors.newFixedThreadPool(parallelism, runnable -> {
            Thread thread = new Thread(runnable, "matrix");
            thread.setDaemon(true);
            return thread;
        });

        try {
            List<Future<MatrixResult.VersionOutcome>> pending = new ArrayList<>();
            int index = 0;
            for (VersionMatrix.Entry entry : matrix.versions()) {
                int port = BASE_PORT + index * 2;
                int agentPort = port + 1;
                index++;
                pending.add(pool.submit(runOne(entry, scenario, port, agentPort, startupTimeout)));
            }

            List<MatrixResult.VersionOutcome> outcomes = new ArrayList<>();
            for (int i = 0; i < pending.size(); i++) {
                String versionId = matrix.versions().get(i).id();
                try {
                    outcomes.add(pending.get(i).get());
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    outcomes.add(MatrixResult.VersionOutcome.unavailable(versionId, "interrupted"));
                } catch (java.util.concurrent.ExecutionException e) {
                    Throwable cause = e.getCause() == null ? e : e.getCause();
                    outcomes.add(MatrixResult.VersionOutcome.unavailable(
                            versionId, String.valueOf(cause.getMessage())));
                }
            }
            return new MatrixResult(outcomes);
        } finally {
            pool.shutdownNow();
        }
    }

    private Callable<MatrixResult.VersionOutcome> runOne(
            VersionMatrix.Entry entry, String scenario, int port, int agentPort, Duration timeout) {

        return () -> {

            String token = generateToken();
            Path directory = workDirectory.resolve("servers").resolve(entry.id());

            Path jar = new PaperDownloader()
                    .fetch(entry.paperVersion(), entry.build());

            try (ManagedServer server = new ManagedServer(directory, jar, port, agentPort)) {
                server.prepare(worldTemplate, agentJar, token);
                server.start(javaHome, timeout);

                try (BotsWhenNeeded bots = new BotsWhenNeeded(runnerJar, "127.0.0.1", port)) {
                    AgentClient agent = new AgentClient("127.0.0.1", agentPort, token);
                    ScenarioResult result = new ScenarioRunner(bots, agent,
                            ClientSteps.unavailable("a matrix run has no real client to use"),
                            false).run(scenario);
                    return new MatrixResult.VersionOutcome(
                            entry.id(), result.passed(), result.describe(), result);
                }
            }
        };
    }

    static final class BotsWhenNeeded implements BotSource, AutoCloseable {

        private final Path runnerJar;
        private final String host;
        private final int port;
        private BotRunner launched;

        BotsWhenNeeded(Path runnerJar, String host, int port) {
            this.runnerJar = runnerJar;
            this.host = host;
            this.port = port;
        }

        @Override
        public BotRunner bots() throws IOException {
            if (launched == null) {
                launched = BotRunner.launch(runnerJar, host, port);
            }
            return launched;
        }

        @Override
        public void close() {
            if (launched != null) {
                launched.close();
            }
        }
    }

    private static String generateToken() {
        byte[] bytes = new byte[32];
        new SecureRandom().nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
}
