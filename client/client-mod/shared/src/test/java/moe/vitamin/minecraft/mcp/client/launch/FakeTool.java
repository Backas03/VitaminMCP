package moe.vitamin.minecraft.mcp.client.launch;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.lang.reflect.Field;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import moe.vitamin.minecraft.mcp.contract.client.LaunchAddress;
import moe.vitamin.minecraft.mcp.contract.client.LaunchTicket;
import moe.vitamin.minecraft.mcp.contract.client.LifelineLine;
import moe.vitamin.minecraft.mcp.contract.client.ModConfigFile;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.LoggerContext;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.LoggerConfig;
import org.apache.logging.log4j.core.config.Property;

public final class FakeTool implements AutoCloseable {

    public static final UUID PLAYER = UUID.fromString("0c5e3f1a-2b7d-4e58-9a61-7f0d2c4b8e93");
    public static final int SERVER_PORT = 25566;

    static final String TOKEN = "ey-this-login-token-is-for-nobody";

    private static final int SECONDS = 20;

    public final LaunchTicket ticket;

    final BlockingQueue<String> ended = new LinkedBlockingQueue<>();
    final List<String> logged = new CopyOnWriteArrayList<>();
    final ServerSocket door = new ServerSocket(0, 50, InetAddress.getByAddress(new byte[] {127, 0, 0, 1}));
    final Path config;

    private final String homeBefore = System.getProperty("user.home");
    private final AbstractAppender log = new AbstractAppender("fake-tool", null, null, true, Property.EMPTY_ARRAY) {
        @Override
        public void append(LogEvent event) {
            if (event.getLevel() == Level.ERROR) {
                waitForAReader();
            }
            StringWriter thrown = new StringWriter();
            if (event.getThrown() != null) {
                event.getThrown().printStackTrace(new PrintWriter(thrown, true));
            }
            logged.add(event.getMessage().getFormattedMessage() + " " + thrown);
        }
    };

    private volatile CountDownLatch reader = new CountDownLatch(0);
    private Socket line;

    public FakeTool(Path folder) throws IOException {
        this(folder, true);
    }

    FakeTool(Path folder, boolean control) throws IOException {
        System.setProperty("user.home", folder.resolve("user").toString());
        door.setSoTimeout((int) TimeUnit.SECONDS.toMillis(SECONDS));
        ticket = LaunchTicket.create(door.getLocalPort(), SERVER_PORT, control, folder.resolve("tool"));
        ticket.write();
        ModConfigFile.createWithoutControl(folder.resolve("config"), "localhost,127.0.0.1,[::1]");
        config = folder.resolve("config").resolve(ModConfigFile.NAME);
        log.start();
        gameLog().addAppender(log, null, null);
    }

    String[] arguments(String... server) {
        return argumentsOf("Some_Player", PLAYER.toString().replace("-", ""), server);
    }

    static String[] argumentsOf(String name, String player, String... server) {
        String[] login = {"--username", name, "--uuid", player, "--accessToken", TOKEN, "--version", "MultiMC5"};
        String[] all = new String[login.length + server.length];
        System.arraycopy(login, 0, all, 0, login.length);
        System.arraycopy(server, 0, all, login.length, server.length);
        return all;
    }

    String address() {
        return LaunchAddress.of(ticket.launchId());
    }

    GameEnd end() {
        return new GameEnd(() -> ended.add("stop"), () -> ended.add("kill"), Duration.ofMillis(50));
    }

    public LaunchedGame launch() throws Exception {
        CompletableFuture<LifelineLine.Game> meeting = meeting();
        LaunchedGame.begin(arguments("--quickPlayMultiplayer", address()), config, end());
        meeting.get(SECONDS, TimeUnit.SECONDS);
        return LaunchedGame.current();
    }

    CompletableFuture<LifelineLine.Game> meeting() {
        return CompletableFuture.supplyAsync(() -> {
            try {
                assertTrue(ticket.isGameSecret(assertInstanceOf(LifelineLine.GameSecret.class, accept()).secret()));
                write(new LifelineLine.ServerSecret(ticket.serverSecret()));
                LifelineLine.Game game = assertInstanceOf(LifelineLine.Game.class, read());
                write(new LifelineLine.Start());
                return game;
            } catch (IOException broken) {
                throw new CompletionException(broken);
            }
        });
    }

    LifelineLine accept() throws IOException {
        line = door.accept();
        line.setSoTimeout((int) TimeUnit.SECONDS.toMillis(SECONDS));
        return read();
    }

    public LifelineLine read() throws IOException {
        return LifelineLine.read(line.getInputStream());
    }

    public void write(LifelineLine answer) throws IOException {
        answer.write(line.getOutputStream());
    }

    void write(byte[] bytes) throws IOException {
        line.getOutputStream().write(bytes);
        line.getOutputStream().flush();
    }

    public void stopReadingItsErrors() {
        reader = new CountDownLatch(1);
    }

    public void readItsErrors() {
        reader.countDown();
    }

    private void waitForAReader() {
        try {
            assertTrue(reader.await(2 * SECONDS, TimeUnit.SECONDS));
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    public void hangUp() throws IOException {
        line.close();
    }

    public String nextEnd() throws InterruptedException {
        return ended.poll(SECONDS, TimeUnit.SECONDS);
    }

    void assertNobodyCalled() throws IOException {
        door.setSoTimeout(1);
        try (Socket caller = door.accept()) {
            throw new AssertionError("A game connected from " + caller);
        } catch (java.net.SocketTimeoutException nobody) {
            assertEquals(List.of(), List.copyOf(ended));
        }
    }

    boolean ticketIsThere() {
        return Files.exists(LaunchTicket.fileFor(ticket.launchId()));
    }

    @Override
    public void close() throws IOException, ReflectiveOperationException {
        readItsErrors();
        forgetTheGame();
        if (line != null) {
            line.close();
        }
        door.close();
        try {
            Thread.getAllStackTraces().keySet().stream()
                    .filter(thread -> thread.getName().equals("VitaminMCP-client-lifeline"))
                    .forEach(FakeTool::waitForTheEndOf);
        } finally {
            gameLog().removeAppender(log.getName());
            System.setProperty("user.home", homeBefore);
        }
        for (String secret : List.of(TOKEN, ticket.gameSecret(), ticket.serverSecret())) {
            assertFalse(logged.toString().contains(secret), logged.toString());
        }
    }

    private static void waitForTheEndOf(Thread lifeline) {
        try {
            assertTrue(lifeline.join(Duration.ofSeconds(SECONDS)), "A finished test still has its lifeline.");
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private static void forgetTheGame() throws ReflectiveOperationException {
        Field current = LaunchedGame.class.getDeclaredField("current");
        current.setAccessible(true);
        current.set(null, null);
    }

    private static LoggerConfig gameLog() {
        return ((LoggerContext) LogManager.getContext(false)).getConfiguration()
                .getLoggerConfig("vitaminmcp-client");
    }
}
