package moe.vitamin.minecraft.mcp.orchestrator.client;

import java.io.Closeable;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.channels.FileChannel;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.DirectoryIteratorException;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;
import java.util.regex.Pattern;
import moe.vitamin.minecraft.mcp.contract.LocalHandshake;
import moe.vitamin.minecraft.mcp.contract.client.LaunchTicket;
import moe.vitamin.minecraft.mcp.contract.client.OwnerOnly;
import moe.vitamin.minecraft.mcp.contract.client.PersonStop;

public final class ClientLauncher implements AutoCloseable {

    private static final byte[] LOOPBACK = {127, 0, 0, 1};
    private static final int WAITING_CONNECTIONS = 50;

    @FunctionalInterface
    public interface PlayerCheck {
        boolean isOnline(UUID player, String name) throws Exception;
    }

    public record Request(
            String session,
            int serverPort,
            String minecraftVersion,
            Path modJar,
            boolean control,
            PlayerCheck playerCheck) {

        private static final Pattern VERSION = Pattern.compile("\\d{1,4}(\\.\\d{1,4}){1,3}");

        public Request {
            Objects.requireNonNull(session, "session");
            if (serverPort < 1 || serverPort > 65535) {
                throw new IllegalArgumentException("serverPort out of range: " + serverPort);
            }
            if (!VERSION.matcher(Objects.requireNonNull(minecraftVersion, "minecraftVersion")).matches()) {
                throw new IllegalArgumentException("Not a Minecraft version: " + minecraftVersion);
            }
            Objects.requireNonNull(modJar, "modJar");
            Objects.requireNonNull(playerCheck, "playerCheck");
        }
    }

    public enum Phase {
        WAITING_FOR_LAUNCHER,
        NOT_TAKEN,
        STARTING,
        JOINING,
        STOPPED,
        FAILED
    }

    public record Player(UUID id, String name) {
    }

    public record Status(
            Phase phase,
            Duration elapsed,
            String message,
            boolean control,
            Optional<String> controlRefusedBy,
            Optional<Player> player,
            Optional<UUID> instanceId,
            Optional<LaunchException> failure) {
    }

    @FunctionalInterface
    interface Rights {
        boolean areOrdinary() throws IOException;
    }

    @FunctionalInterface
    interface Starter {
        Started start(Path executable, List<String> arguments) throws IOException;
    }

    @FunctionalInterface
    interface Started extends AutoCloseable {
        OptionalInt exit();

        default boolean isRunning() {
            return exit().isEmpty();
        }

        @Override
        default void close() {
        }
    }

    @FunctionalInterface
    interface Ending {
        boolean end(ProcessHandle game, Duration patience);
    }

    record Limits(
            Duration notice,
            Duration poll,
            Duration person,
            Duration launcher,
            Duration connection,
            Duration line,
            Duration playerCheck,
            Duration ending,
            Duration handover,
            Duration longestHandover) {

        static final Limits USUAL = new Limits(
                Duration.ofSeconds(3), Duration.ofSeconds(1), Duration.ofSeconds(60), Duration.ofMinutes(15),
                Duration.ofMinutes(2), Duration.ofSeconds(5), Duration.ofSeconds(10), Duration.ofSeconds(8),
                Duration.ofSeconds(5), Duration.ofSeconds(15));
    }

    private final String launcher;
    private final String launcherData;
    private final Rights rights;
    private final Starter starter;
    private final Ending ending;
    private final Limits limits;

    private Launch launch;
    private boolean closed;

    public ClientLauncher(String launcher, String launcherData) {
        this(launcher, launcherData, SystemTool::hasOrdinaryRights, DetachedStart::start, GameProcess::end,
                Limits.USUAL);
    }

    ClientLauncher(
            String launcher, String launcherData, Rights rights, Starter starter, Ending ending, Limits limits) {
        this.launcher = launcher;
        this.launcherData = launcherData;
        this.rights = rights;
        this.starter = starter;
        this.ending = ending;
        this.limits = limits;
    }

    public synchronized Status begin(Request request) throws LaunchException {
        if (closed) {
            throw new LaunchException(LaunchError.LAUNCH_FAILED, "VitaminMCP is ending, so no game is started.");
        }
        if (launch != null && launch.isFor(request.session()) && !launch.endsUntaken()) {
            return launch.answer();
        }
        if (launch != null && !launch.isOver()) {
            throw new LaunchException(LaunchError.BUSY, launch.isStillOpen()
                    ? Launch.STILL_OPEN
                    : "A game started for another session is still open, or the last one is still closing. Stop that one or "
                            + "wait a few seconds, and call again.");
        }
        refuseAfterTheStopOfAPerson();
        refuseRaisedRights();
        launch = prepare(request, MultiMc.find(launcher, launcherData));
        launch.begin();
        return launch.answer();
    }

    public Status await(Duration limit) throws InterruptedException {
        Launch waited = current();
        return waited == null ? nothingStarted() : waited.await(limit);
    }

    public Status status() {
        Launch asked = current();
        return asked == null ? nothingStarted() : asked.status();
    }

    public Status stop() {
        Launch stopped = current();
        if (stopped == null || stopped.isOver()) {
            return nothingStarted();
        }
        Status ended = stopped.stop();
        return ended.phase() == Phase.FAILED && stopped.isOver() ? nothingStarted() : ended;
    }

    @Override
    public void close() {
        Launch stopped;
        synchronized (this) {
            closed = true;
            stopped = launch;
        }
        if (stopped != null) {
            stopped.stop();
            stopped.leftOpen().ifPresent(Started::close);
        }
    }

    private synchronized Launch current() {
        return launch;
    }

    private static Status nothingStarted() {
        return new Status(Phase.STOPPED, Duration.ZERO, "No game started by VitaminMCP is open.", false,
                Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty());
    }

    private void refuseAfterTheStopOfAPerson() throws LaunchException {
        Duration left = launch == null ? Duration.ZERO : launch.personStopLeft();
        try {
            Duration written = PersonStop.left(Instant.now());
            left = written.compareTo(left) > 0 ? written : left;
        } catch (IOException | IllegalStateException unreadable) {
            throw new LaunchException(LaunchError.PERSON_STOPPED, "Whether the person stopped the last game cannot be "
                    + "read, so none is started. Tell the person.", unreadable);
        }
        if (left.isPositive()) {
            throw new LaunchException(LaunchError.PERSON_STOPPED, "The person pressed Esc or the last game ended without "
                    + "being asked to. Do not start another one on your own. Ask the person; if they agree, call again in "
                    + (left.toSeconds() + 1) + " seconds.");
        }
    }

    private void refuseRaisedRights() throws LaunchException {
        IOException cause = null;
        try {
            if (rights.areOrdinary()) {
                return;
            }
        } catch (IOException unknown) {
            cause = unknown;
        }
        throw new LaunchException(LaunchError.LAUNCH_FAILED, "VitaminMCP runs with administrator rights, or it cannot "
                + "tell that it does not, and the game with its mods would get them too. Ask the person to start this "
                + "app without administrator rights. Where that is not possible, they start the game themselves and "
                + "join the server; the client tools work with that game.", cause);
    }

    private Launch prepare(Request request, MultiMc multimc) throws LaunchException {
        FileChannel lock = lock();
        ServerSocket door = null;
        Launch prepared = null;
        try {
            refuseAfterTheStopOfAPerson();
            LaunchTicket.removeAll();
            OwnInstance instance = OwnInstance.prepare(multimc.instances(), request.minecraftVersion());
            instance.place(request.modJar());
            Optional<String> refusedBy = request.control()
                    ? OwnInstance.refusingControl(multimc.instances())
                    : Optional.empty();
            door = new ServerSocket(0, WAITING_CONNECTIONS, InetAddress.getByAddress(LOOPBACK));
            LaunchTicket ticket = LaunchTicket.create(door.getLocalPort(), request.serverPort(),
                    request.control() && refusedBy.isEmpty(), LocalHandshake.directory().toAbsolutePath().getParent());
            ticket.write();
            prepared = new Launch(request, multimc, instance, refusedBy, ticket, door, lock, starter, ending,
                    limits, launch == null ? Optional.empty() : launch.leftOpen());
            return prepared;
        } catch (IOException | IllegalStateException | DirectoryIteratorException failure) {
            throw unprepared(failure);
        } finally {
            if (prepared == null) {
                discard(door);
                discard(lock);
            }
        }
    }

    private static FileChannel lock() throws LaunchException {
        FileChannel file = null;
        try {
            Path directory = LaunchTicket.directory();
            OwnerOnly.createDirectory(directory);
            file = FileChannel.open(directory.resolve("launch.lock"),
                    StandardOpenOption.CREATE, StandardOpenOption.WRITE);
            if (file.tryLock() != null) {
                return file;
            }
        } catch (OverlappingFileLockException takenInThisProcess) {
            discard(file);
            throw busy();
        } catch (IOException | IllegalStateException failure) {
            discard(file);
            throw unprepared(failure);
        }
        discard(file);
        throw busy();
    }

    private static LaunchException unprepared(Exception failure) {
        return new LaunchException(LaunchError.LAUNCH_FAILED,
                "The start could not be prepared. Tell the person: " + failure.getMessage(), failure);
    }

    private static LaunchException busy() {
        return new LaunchException(LaunchError.BUSY, "Another VitaminMCP of this person has a game open. Only one game is "
                + "started at a time. Ask the person which one to keep.");
    }

    static void discard(Closeable resource) {
        if (resource != null) {
            try {
                resource.close();
            } catch (IOException alreadyGone) {
                return;
            }
        }
    }
}
