package moe.vitamin.minecraft.mcp.client.launch;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.UnknownHostException;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;
import moe.vitamin.minecraft.mcp.client.access.AllowedServers;
import moe.vitamin.minecraft.mcp.client.access.ModConfig;
import moe.vitamin.minecraft.mcp.contract.client.LaunchAddress;
import moe.vitamin.minecraft.mcp.contract.client.LaunchTicket;
import moe.vitamin.minecraft.mcp.contract.client.ModConfigFile;
import moe.vitamin.minecraft.mcp.contract.client.PersonStop;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class LaunchedGame {

    private static final Logger LOGGER = LoggerFactory.getLogger("vitaminmcp-client");

    private static volatile LaunchedGame current;

    private final LaunchTicket ticket;
    private final InetSocketAddress server;
    private final Path config;
    private final Lifeline lifeline;
    private final GameEnd end;

    private boolean joining;

    private LaunchedGame(LaunchTicket ticket, Path config, Lifeline lifeline, GameEnd end) throws IOException {
        this.ticket = ticket;
        this.server = new InetSocketAddress(loopback(), ticket.serverPort());
        this.config = config;
        this.lifeline = lifeline;
        this.end = end;
    }

    public static void begin(String[] arguments, Path config, GameEnd end) {
        begin(arguments, config, end, Lifeline.PATIENCE);
    }

    static void begin(String[] arguments, Path config, GameEnd end, Duration patience) {
        LaunchArguments ours = LaunchArguments.ofOurStart(arguments).orElse(null);
        if (ours == null) {
            return;
        }
        try {
            LaunchTicket ticket = LaunchTicket.take(LaunchAddress.launchId(ours.address())
                    .orElseThrow(() -> new IOException("its address names no start")));
            Lifeline lifeline = Lifeline.open(ticket, ours.game(ProcessHandle.current()), patience);
            LaunchedGame game = new LaunchedGame(ticket, config, lifeline, end);
            Thread.ofPlatform().daemon().name("VitaminMCP-client-lifeline").start(game::watch);
            current = game;
        } catch (IOException | RuntimeException | LinkageError unusable) {
            end.now(unusable.toString());
        }
    }

    public static LaunchedGame current() {
        return current;
    }

    public static void dialing(InetSocketAddress address) {
        LaunchedGame game = current;
        if (game != null) {
            game.requireAllowed(address);
        }
    }

    public static boolean acceptsPacksOf(InetSocketAddress dialed) {
        LaunchedGame game = current;
        return game != null && game.server.equals(dialed);
    }

    public static Optional<InetSocketAddress> serverAt(String host, int port) {
        return Optional.ofNullable(current)
                .map(game -> game.server)
                .filter(server -> server.getPort() == port && server.getAddress().getHostAddress().equals(host));
    }

    static InetAddress loopback() throws UnknownHostException {
        return InetAddress.getByAddress("localhost", new byte[] {127, 0, 0, 1});
    }

    private void watch() {
        String why = "the mod failed to listen to VitaminMCP";
        try {
            lifeline.watch();
        } catch (IOException broken) {
            why = broken.toString();
        } finally {
            end.now(why);
        }
    }

    private void requireAllowed(InetSocketAddress address) {
        if (!server.equals(address)) {
            LOGGER.error("Refused to connect to {}, because VitaminMCP started this game for {} only", address, server);
            throw new IllegalStateException("VitaminMCP started this game for one server, and this is another one.");
        }
        boolean listed;
        try {
            listed = ModConfig.load(config).allowedServers().allows(address, AllowedServers::lookUp);
        } catch (IOException unreadable) {
            LOGGER.error("No server is allowed because {} cannot be read: {}", config, unreadable.toString());
            listed = false;
        }
        if (!listed) {
            throw new IllegalStateException("allowed-servers in " + config + " does not allow the server that "
                    + "VitaminMCP started this game for.");
        }
    }

    public ModConfig config(Path file) throws IOException {
        return new ModConfig(ModConfig.load(file).allowedServers(),
                ticket.control() && !ModConfigFile.refusesControl(file.getParent()), List.of());
    }

    public Path home() {
        return ticket.home();
    }

    public void stopWith(Runnable gentler) {
        end.stopWith(gentler);
    }

    public void ready(UUID instanceId) throws IOException {
        lifeline.announce(instanceId);
    }

    public synchronized void join(Consumer<InetSocketAddress> connect) {
        if (joining) {
            return;
        }
        joining = true;
        try {
            lifeline.askToJoin(() -> connect.accept(server));
        } catch (IOException broken) {
            end.now(broken.toString());
        }
    }

    public void personStopped() {
        Instant now = Instant.now();
        Thread.ofPlatform().daemon().name("VitaminMCP-client-person-stop").start(() -> {
            try {
                PersonStop.write(now);
            } catch (IOException | RuntimeException unwritten) {
                LOGGER.error("The input stopped, but VitaminMCP may start another game at once, because the stop could "
                        + "not be written down: {}", unwritten.toString());
            }
        });
    }

    public void giveUp(String why, Exception cause) {
        try {
            lifeline.giveUp();
        } catch (IOException broken) {
            cause.addSuppressed(broken);
        }
        end.now(why, cause);
    }
}
