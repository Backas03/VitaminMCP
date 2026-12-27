package moe.vitamin.minecraft.mcp.orchestrator.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.InetAddress;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.PathMatcher;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.util.List;
import java.util.OptionalInt;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import moe.vitamin.minecraft.mcp.contract.client.LaunchAddress;
import moe.vitamin.minecraft.mcp.contract.client.LaunchTicket;
import moe.vitamin.minecraft.mcp.contract.client.LifelineLine;

public final class StandInMultiMc {

    private static final Duration SOON = Duration.ofSeconds(20);
    private static final Duration LONGEST = Duration.ofSeconds(90);
    public static final Duration LONGEST_HANDOVER = Duration.ofSeconds(2);

    public final ClientLauncher launcher;
    public final Path instances;
    public final Semaphore preparing = new Semaphore(0);
    public volatile CountDownLatch mayPrepare = new CountDownLatch(0);
    public volatile boolean endless;
    public volatile OptionalInt exit = OptionalInt.empty();
    public volatile CountDownLatch mayEnd = new CountDownLatch(0);
    private final BlockingQueue<UUID> asks = new LinkedBlockingQueue<>();

    public StandInMultiMc(Path folder) throws IOException {
        Path contents = folder.resolve("MultiMC.app").resolve("Contents");
        Path data = contents.resolveSibling("Data");
        instances = Files.createDirectories(data.resolve("instances"));
        Files.writeString(data.resolve("multimc.cfg"), "InstanceDir=instances\n");
        Path program = Files.write(Files.createDirectories(contents.resolve("MacOS")).resolve("MultiMC"),
                ByteBuffer.allocate(128).order(ByteOrder.LITTLE_ENDIAN)
                        .put(0, new byte[] {'M', 'Z'})
                        .putInt(60, 80)
                        .put(80, new byte[] {'P', 'E', 0, 0})
                        .array());
        if (!SystemTool.WINDOWS) {
            Files.setPosixFilePermissions(program, PosixFilePermissions.fromString("rwxr-xr-x"));
        }
        launcher = new ClientLauncher(program.toString(), null, () -> {
                    preparing.release();
                    return isOpen(mayPrepare);
                },
                (executable, arguments) -> {
                    asks.add(LaunchAddress.launchId(arguments.getLast()).orElseThrow());
                    return () -> exit;
                },
                (game, patience) -> isOpen(mayEnd) && !endless
                        && GameProcess.end(game, patience),
                new ClientLauncher.Limits(Duration.ofMillis(1), Duration.ofMillis(20),
                        Duration.ofSeconds(60), LONGEST, LONGEST, Duration.ofSeconds(5),
                        Duration.ofSeconds(5), Duration.ofMillis(300), Duration.ofMillis(100),
                        LONGEST_HANDOVER));
    }

    private static boolean isOpen(CountDownLatch gate) {
        try {
            return gate.await(SOON.toSeconds(), TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    public static void main(String[] args) throws InterruptedException {
        Thread.sleep(LONGEST);
    }

    public static Process java() throws IOException {
        return new ProcessBuilder(
                Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-cp", System.getProperty("java.class.path"), StandInMultiMc.class.getName())
                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .start();
    }

    public boolean isAsked() {
        return !asks.isEmpty();
    }

    public Path onlyFile(String glob) throws IOException {
        PathMatcher matcher = instances.getFileSystem().getPathMatcher("glob:**/" + glob);
        try (Stream<Path> files = Files.walk(instances)) {
            List<Path> found = files.filter(matcher::matches).toList();
            assertEquals(1, found.size(), found.toString());
            return found.getFirst();
        }
    }

    public UUID request() throws InterruptedException {
        UUID launchId = asks.poll(SOON.toSeconds(), TimeUnit.SECONDS);
        assertNotNull(launchId, "MultiMC was not asked for a game");
        return launchId;
    }

    public Game game() throws Exception {
        return new Game(LaunchTicket.take(request()), java());
    }

    public static final class Game implements AutoCloseable {

        public final LaunchTicket ticket;
        public final Process process;
        private final Socket lifeline;

        private Game(LaunchTicket ticket, Process process) throws IOException {
            this.ticket = ticket;
            this.process = process;
            this.lifeline = new Socket(InetAddress.getByAddress(new byte[] {127, 0, 0, 1}),
                    ticket.lifelinePort());
            lifeline.setSoTimeout((int) SOON.toMillis());
        }

        public Game introduce(String player, String name) throws IOException {
            say(new LifelineLine.GameSecret(ticket.gameSecret()));
            assertTrue(ticket.isServerSecret(
                    assertInstanceOf(LifelineLine.ServerSecret.class, hear()).secret()));
            say(new LifelineLine.Game(process.pid(),
                    process.info().startInstant().orElseThrow().toEpochMilli(),
                    UUID.fromString(player), name));
            return this;
        }

        public Game start() throws IOException {
            assertEquals(new LifelineLine.Start(), hear());
            return this;
        }

        public Game join() throws IOException {
            say(new LifelineLine.Joining());
            assertEquals(new LifelineLine.Join(), hear());
            return this;
        }

        public void announce(String instanceId) throws IOException {
            say(new LifelineLine.Instance(UUID.fromString(instanceId)));
        }

        public void say(LifelineLine line) throws IOException {
            line.write(lifeline.getOutputStream());
        }

        public LifelineLine hear() throws IOException {
            return LifelineLine.read(lifeline.getInputStream());
        }

        public boolean isGone() {
            return process.onExit().thenApply(ended -> true)
                    .completeOnTimeout(false, SOON.toSeconds(), TimeUnit.SECONDS).join();
        }

        @Override
        public void close() throws IOException {
            lifeline.close();
            process.destroyForcibly();
            assertTrue(isGone());
        }
    }
}
