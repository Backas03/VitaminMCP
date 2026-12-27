package moe.vitamin.minecraft.mcp.orchestrator.client;

import java.io.EOFException;
import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.nio.channels.FileChannel;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Locale;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Queue;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.stream.Stream;
import moe.vitamin.minecraft.mcp.contract.client.LaunchAddress;
import moe.vitamin.minecraft.mcp.contract.client.LaunchTicket;
import moe.vitamin.minecraft.mcp.contract.client.LifelineLine;
import moe.vitamin.minecraft.mcp.contract.client.PersonStop;
import moe.vitamin.minecraft.mcp.orchestrator.client.ClientLauncher.Ending;
import moe.vitamin.minecraft.mcp.orchestrator.client.ClientLauncher.Limits;
import moe.vitamin.minecraft.mcp.orchestrator.client.ClientLauncher.Phase;
import moe.vitamin.minecraft.mcp.orchestrator.client.ClientLauncher.Player;
import moe.vitamin.minecraft.mcp.orchestrator.client.ClientLauncher.Request;
import moe.vitamin.minecraft.mcp.orchestrator.client.ClientLauncher.Started;
import moe.vitamin.minecraft.mcp.orchestrator.client.ClientLauncher.Starter;
import moe.vitamin.minecraft.mcp.orchestrator.client.ClientLauncher.Status;

final class Launch {

    static final String STILL_OPEN = "The process of the game did not go away, not even by force, so the game may still be "
            + "open. Ask the person to close it. No other game is started before that.";

    private static final int CONNECTIONS_AT_ONCE = 8;
    private static final String CLOSE_WINDOWS = " If a login window of MultiMC or a game without VitaminMCP is open, "
            + "ask the person to close it before you call again.";

    private final Request request;
    private final MultiMc multimc;
    private final OwnInstance instance;
    private final Optional<String> controlRefusedBy;
    private final LaunchTicket ticket;
    private final ServerSocket door;
    private final FileChannel lock;
    private final Starter starter;
    private final Ending ending;
    private final Limits limits;
    private final Optional<Started> earlier;
    private final Semaphore places = new Semaphore(CONNECTIONS_AT_ONCE);
    private final Queue<Socket> strangers = new ArrayDeque<>();
    private final long begun = System.nanoTime();

    private Phase phase = Phase.WAITING_FOR_LAUNCHER;
    private LaunchException failure;
    private boolean settled;
    private ProcessHandle stuck;
    private boolean over;
    private boolean endedByPerson;
    private long personStopUntil;
    private Instant asked;
    private Started launcher;
    private boolean closedBeforeTheGame;
    private Socket lifeline;
    private boolean talking;
    private ProcessHandle game;
    private Player player;
    private UUID instanceId;
    private int changes;
    private int answered;

    Launch(
            Request request,
            MultiMc multimc,
            OwnInstance instance,
            Optional<String> controlRefusedBy,
            LaunchTicket ticket,
            ServerSocket door,
            FileChannel lock,
            Starter starter,
            Ending ending,
            Limits limits,
            Optional<Started> earlier) {
        this.request = request;
        this.multimc = multimc;
        this.instance = instance;
        this.controlRefusedBy = controlRefusedBy;
        this.ticket = ticket;
        this.door = door;
        this.lock = lock;
        this.starter = starter;
        this.ending = ending;
        this.limits = limits;
        this.earlier = earlier;
    }

    void begin() {
        run("client-launch-ask", this::askTheLauncher);
        run("client-launch-door", this::listen);
    }

    synchronized boolean isFor(String session) {
        return !hasEnded() && request.session().equals(session);
    }

    synchronized boolean isOver() {
        return over;
    }

    synchronized boolean isStillOpen() {
        return stuck != null && stuck.isAlive();
    }

    synchronized Duration personStopLeft() {
        return Duration.ofNanos(endedByPerson ? Math.max(0, personStopUntil - System.nanoTime()) : 0);
    }

    synchronized Status answer() {
        answered = changes;
        return status();
    }

    synchronized Status await(Duration limit) throws InterruptedException {
        long until = System.nanoTime() + limit.toNanos();
        while (!hasEnded() && changes == answered) {
            long left = TimeUnit.NANOSECONDS.toMillis(until - System.nanoTime());
            if (left <= 0) {
                break;
            }
            wait(left);
        }
        return answer();
    }

    synchronized Status status() {
        return new Status(phase, elapsed(), message(), ticket.control(), controlRefusedBy,
                Optional.ofNullable(player), Optional.ofNullable(instanceId), Optional.ofNullable(toldFailure()));
    }

    Status stop() {
        if (finish(Phase.STOPPED, null)) {
            release();
        }
        waitUntil(() -> settled);
        return answer();
    }

    boolean endsUntaken() {
        synchronized (this) {
            if (phase != Phase.NOT_TAKEN || lifeline != null) {
                return false;
            }
            finish(Phase.STOPPED, null);
        }
        release();
        return true;
    }

    private void askTheLauncher() {
        try {
            if (instance.isNew()) {
                pause(limits.notice());
            }
            MultiMc.StartSign sign = MultiMc.startSign(instance.folder());
            Instant now = SystemTool.startOfAProcessNow();
            synchronized (this) {
                if (hasEnded()) {
                    return;
                }
                asked = now;
            }
            Started started = starter.start(multimc.executable(),
                    multimc.arguments(instance.name(), LaunchAddress.of(ticket.launchId())));
            synchronized (this) {
                launcher = multimc.isMacApp() ? started : null;
            }
            try {
                watch(sign, started);
            } finally {
                if (!multimc.isMacApp() || !started.isRunning()) {
                    started.close();
                }
            }
        } catch (UnknownStartException | RuntimeException unclear) {
            failWithoutLifeline(new LaunchException(LaunchError.LAUNCH_FAILED, "It is not known whether MultiMC was "
                    + "started, because starting it gave no clear answer. Tell the person to look whether it is open."
                    + CLOSE_WINDOWS, unclear));
        } catch (IOException unable) {
            failWithoutLifeline(new LaunchException(LaunchError.LAUNCH_FAILED,
                    "MultiMC was not started. Tell the person: " + unable.getMessage(), unable));
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    synchronized Optional<Started> leftOpen() {
        for (Started started : Stream.concat(Stream.ofNullable(launcher), earlier.stream()).toList()) {
            if (started.isRunning()) {
                return Optional.of(started);
            }
            started.close();
        }
        return Optional.empty();
    }

    private void watch(MultiMc.StartSign sign, Started started) throws InterruptedException {
        long from = System.nanoTime();
        long until = from + limits.launcher().toNanos();
        Long endedSince = null;
        while (System.nanoTime() < until) {
            if (!pause(limits.poll())) {
                return;
            }
            if (!isWaiting()) {
                continue;
            }
            OptionalInt exit = started.exit();
            if (sign.isGiven()) {
                until = System.nanoTime() + limits.connection().toNanos();
                seeTheStart();
            } else if (exit.isPresent() && exit.getAsInt() != 0) {
                failWithoutLifeline(endedWith(exit.getAsInt()));
                return;
            } else if (exit.isPresent() && multimc.isMacApp()) {
                endedSince = endedSince == null ? System.nanoTime() : endedSince;
                if (System.nanoTime() - endedSince >= limits.handover().toNanos()) {
                    seeTheEnd(endedSince - from > limits.longestHandover().toNanos());
                }
            }
        }
        failWithoutLifeline(isWaiting()
                ? new LaunchException(LaunchError.LAUNCH_FAILED, "MultiMC did not start the game within "
                        + spoken(limits.launcher()) + ". " + lookAtMultiMc() + CLOSE_WINDOWS)
                : new LaunchException(LaunchError.LAUNCH_FAILED, "MultiMC started a game, but the VitaminMCP mod in it did "
                        + "not answer within " + spoken(limits.connection()) + ". The mod may be turned off or the game may "
                        + "have crashed. That game cannot be closed from here and joins no server." + CLOSE_WINDOWS));
    }

    private void listen() {
        while (!door.isClosed()) {
            try {
                Socket visitor = door.accept();
                makePlaceFor(visitor);
                run("client-launch-lifeline", () -> serve(visitor));
            } catch (IOException failed) {
                rest();
            }
        }
    }

    private void makePlaceFor(Socket visitor) {
        synchronized (this) {
            if (strangers.size() == CONNECTIONS_AT_ONCE) {
                ClientLauncher.discard(strangers.poll());
            }
            strangers.add(visitor);
        }
        places.acquireUninterruptibly();
    }

    private synchronized void forget(Socket visitor) {
        strangers.remove(visitor);
    }

    private void rest() {
        try {
            pause(limits.poll());
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private void serve(Socket visitor) {
        try {
            visitor.setTcpNoDelay(true);
            if (receive(visitor) instanceof LifelineLine.GameSecret offered && takes(offered, visitor)) {
                try {
                    talk(visitor);
                } finally {
                    stopTalking();
                }
            }
        } catch (LaunchException refused) {
            refuse(visitor, refused);
        } catch (EOFException | SocketException ended) {
            lost(visitor);
        } catch (IOException unusable) {
            if (isLifeline(visitor)) {
                refuse(visitor, unexpected());
            }
        } finally {
            ClientLauncher.discard(visitor);
            forget(visitor);
            places.release();
        }
    }

    private synchronized boolean takes(LifelineLine.GameSecret offered, Socket visitor) {
        if (hasEnded() || lifeline != null || !ticket.isGameSecret(offered.secret())) {
            return false;
        }
        lifeline = visitor;
        talking = true;
        strangers.remove(visitor);
        ClientLauncher.discard(door);
        notifyAll();
        return true;
    }

    private synchronized void stopTalking() {
        talking = false;
        notifyAll();
    }

    private void talk(Socket visitor) throws IOException, LaunchException {
        new LifelineLine.ServerSecret(ticket.serverSecret()).write(visitor.getOutputStream());
        LifelineLine first = receive(visitor);
        if (!(first instanceof LifelineLine.Game told)) {
            throw instead(first);
        }
        if (!meet(told)) {
            return;
        }
        refuseWhenOnline(told);
        new LifelineLine.Start().write(visitor.getOutputStream());

        visitor.setSoTimeout(0);
        while (true) {
            switch (LifelineLine.read(visitor.getInputStream())) {
                case LifelineLine.Joining line -> letJoin(visitor, told);
                case LifelineLine.Instance line -> announce(line);
                case LifelineLine line -> throw instead(line);
            }
        }
    }

    private void letJoin(Socket visitor, LifelineLine.Game told) throws IOException, LaunchException {
        if (!move(Phase.STARTING, Phase.JOINING)) {
            throw unexpected();
        }
        refuseWhenOnline(told);
        new LifelineLine.Join().write(visitor.getOutputStream());
    }

    private boolean meet(LifelineLine.Game told) throws LaunchException {
        ProcessHandle process = GameProcess.find(told, asked).orElseThrow(() -> new LaunchException(
                LaunchError.LAUNCH_FAILED, "The program that answered is not a game that was started for this call, so it "
                        + "was refused. Tell the person."));
        synchronized (this) {
            game = process;
            player = new Player(told.player(), told.name());
            if (!hasEnded()) {
                phase = Phase.STARTING;
            }
            changed();
            return !hasEnded();
        }
    }

    private synchronized void announce(LifelineLine.Instance line) throws LaunchException {
        if (instanceId != null) {
            throw unexpected();
        }
        instanceId = line.instanceId();
        changed();
    }

    private void refuseWhenOnline(LifelineLine.Game told) throws LaunchException {
        boolean online;
        try {
            online = CompletableFuture.supplyAsync(() -> isOnline(told), task -> run("client-launch-player", task))
                    .orTimeout(limits.playerCheck().toMillis(), TimeUnit.MILLISECONDS)
                    .join();
        } catch (CompletionException unanswered) {
            throw new LaunchException(LaunchError.LAUNCH_FAILED, "The server did not say whether " + told.name()
                    + " is on it, so the new game was turned away before it could put anyone out. Check that the server "
                    + "and its VitaminMCP plugin answer, and call again.", unanswered.getCause());
        }
        if (online) {
            throw new LaunchException(LaunchError.PLAYER_ONLINE, told.name() + " is on the server already, and a second "
                    + "game with that account would put them out. The new game was turned away. Use the game that is "
                    + "open, or ask the person to leave the server first.");
        }
    }

    private boolean isOnline(LifelineLine.Game told) {
        try {
            return request.playerCheck().isOnline(told.player(), told.name());
        } catch (Exception unanswered) {
            throw new CompletionException(unanswered);
        }
    }

    private LifelineLine receive(Socket visitor) throws IOException {
        return LifelineLine.read(new PatientInput(visitor, limits.line()));
    }

    private void refuse(Socket visitor, LaunchException refused) {
        if (!finish(Phase.FAILED, refused)) {
            return;
        }
        try {
            new LifelineLine.Refused(refused.error().code()).write(visitor.getOutputStream());
        } catch (IOException alreadyGone) {
            ClientLauncher.discard(visitor);
        }
        release();
    }

    private void lost(Socket visitor) {
        if (!isLifeline(visitor)) {
            return;
        }
        if (!hasMet()) {
            fail(new LaunchException(LaunchError.LAUNCH_FAILED,
                    "The game ended before it was allowed to start. Its log in MultiMC says why. Tell the person."));
            return;
        }
        if (finish(Phase.FAILED, new LaunchException(LaunchError.GAME_EXITED, "The game ended and VitaminMCP did not end it: "
                + "the person closed it or it crashed. Do not start it again before you ask the person."))) {
            synchronized (this) {
                endedByPerson = true;
                personStopUntil = System.nanoTime() + PersonStop.HOLDS.toNanos();
            }
            try {
                PersonStop.write(Instant.now());
            } catch (IOException | IllegalStateException unwritten) {
                note(unwritten);
            }
            release();
        }
    }

    private void failWithoutLifeline(LaunchException why) {
        boolean finished;
        synchronized (this) {
            finished = lifeline == null && finish(Phase.FAILED, why);
        }
        if (finished) {
            release();
        }
    }

    private void fail(LaunchException why) {
        if (finish(Phase.FAILED, why)) {
            release();
        }
    }

    private synchronized boolean finish(Phase end, LaunchException why) {
        if (hasEnded()) {
            return false;
        }
        phase = end;
        failure = why;
        changed();
        return true;
    }

    private void release() {
        ProcessHandle started;
        synchronized (this) {
            ClientLauncher.discard(lifeline);
            waitUntil(() -> !talking || game != null);
            started = game;
        }
        ClientLauncher.discard(door);
        try {
            LaunchTicket.remove(ticket.launchId());
        } catch (IOException | IllegalStateException left) {
            note(left);
        }
        boolean gone = false;
        try {
            gone = started == null || ending.end(started, limits.ending());
        } finally {
            if (gone) {
                free();
            } else {
                keep(started);
                started.onExit().thenRun(this::free);
            }
        }
    }

    private synchronized void keep(ProcessHandle started) {
        stuck = started;
        settled = true;
        changed();
    }

    private void free() {
        ClientLauncher.discard(lock);
        synchronized (this) {
            settled = true;
            over = true;
            notifyAll();
        }
    }

    private synchronized void waitUntil(BooleanSupplier reached) {
        boolean interrupted = false;
        while (!reached.getAsBoolean()) {
            try {
                wait();
            } catch (InterruptedException later) {
                interrupted = true;
            }
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private synchronized boolean pause(Duration limit) throws InterruptedException {
        long until = System.nanoTime() + limit.toNanos();
        for (long left = limit.toMillis(); left > 0 && !hasEnded() && lifeline == null;
                left = TimeUnit.NANOSECONDS.toMillis(until - System.nanoTime())) {
            wait(left);
        }
        return !hasEnded() && lifeline == null;
    }

    private synchronized boolean move(Phase from, Phase to) {
        if (phase != from) {
            return false;
        }
        phase = to;
        changed();
        return true;
    }

    private synchronized boolean isWaiting() {
        return phase == Phase.WAITING_FOR_LAUNCHER || phase == Phase.NOT_TAKEN;
    }

    private synchronized void seeTheStart() {
        if (isWaiting()) {
            phase = Phase.STARTING;
            changed();
        }
    }

    private synchronized void seeTheEnd(boolean afterAWhile) {
        if (move(Phase.WAITING_FOR_LAUNCHER, Phase.NOT_TAKEN)) {
            closedBeforeTheGame = afterAWhile;
        }
    }

    private synchronized boolean isLifeline(Socket visitor) {
        return lifeline == visitor;
    }

    private synchronized boolean hasMet() {
        return game != null;
    }

    private synchronized void note(Exception problem) {
        if (failure != null) {
            failure.addSuppressed(problem);
        }
    }

    private synchronized boolean hasEnded() {
        return phase == Phase.STOPPED || phase == Phase.FAILED;
    }

    private synchronized void changed() {
        changes++;
        notifyAll();
    }

    private Duration elapsed() {
        return Duration.ofNanos(System.nanoTime() - begun);
    }

    private String message() {
        return switch (phase) {
            case WAITING_FOR_LAUNCHER -> elapsed().compareTo(limits.person()) < 0
                    ? "MultiMC was asked to start \"" + instance.title() + "\" and has not started the game yet. "
                            + "Ask the person to look at MultiMC: it may be downloading the game, ask them to sign in, or "
                            + "wait for a click." + unfinishedInstances()
                    : "MultiMC has not started the game after " + elapsed().toSeconds() + " seconds. " + lookAtMultiMc();
            case NOT_TAKEN -> notTaken();
            case STARTING -> "The game is starting.";
            case JOINING -> "The game is joining the server.";
            case STOPPED -> afterStop();
            case FAILED -> toldFailure().getMessage();
        };
    }

    private String notTaken() {
        if (closedBeforeTheGame) {
            return "MultiMC was closed before it started the game. If the person still wants the game, call again: that "
                    + "makes a new request.";
        }
        return "It looks as if MultiMC did not take the request. On a Mac that is so while it is open already"
                + (earlier.filter(Started::isRunning).isPresent()
                        ? ", and the one that VitaminMCP started earlier still is. It may be at work or wait for the person, "
                                + "such as at the window for signing in, so ask them to finish that first and then "
                        : ". Ask the person ")
                + "to quit MultiMC with Cmd+Q, because closing its window may not be enough. Once they did, call again: that "
                + "makes a new request. If the game starts all the same, it is let in.";
    }

    private static LaunchException endedWith(int exit) {
        return new LaunchException(LaunchError.LAUNCH_FAILED, "MultiMC ended with code "
                + (exit < 0 ? "0x" + Integer.toHexString(exit).toUpperCase(Locale.ROOT) : exit) + " before it started the "
                + "game. Someone may have closed a window of it, such as the one for signing in, or it cannot run here. Ask "
                + "the person to start MultiMC by hand, do what it asks, and quit it; then call again. On Linux, starting it "
                + "in a terminal shows which library is missing.");
    }

    private LaunchException toldFailure() {
        return failure == null || !isStillOpen()
                ? failure
                : new LaunchException(failure.error(), failure.getMessage() + " " + STILL_OPEN, failure);
    }

    private String afterStop() {
        if (isStillOpen()) {
            return STILL_OPEN;
        }
        if (player == null) {
            return "Nothing waits for the game any more. MultiMC cannot be told to stop, so a game may still appear for a "
                    + "moment and end by itself." + CLOSE_WINDOWS;
        }
        return settled ? "The game was closed. MultiMC stays open." : "The game is being closed.";
    }

    private String unfinishedInstances() {
        return instance.unfinished().isEmpty() ? "" : " An earlier call was cut off and left unfinished folders in "
                + instance.folder().getParent() + ": " + String.join(", ", instance.unfinished())
                + ". Tell the person that they can delete them; do not do that for them.";
    }

    private String lookAtMultiMc() {
        return "Tell the person to look at the MultiMC window. Common reasons: the login expired, there is no default "
                + "account, a first setup window or an update is waiting, there is no Java "
                + (request.minecraftVersion().startsWith("1.") ? "21" : "25") + ", files are still being downloaded, or the "
                + "instance \"" + instance.title() + "\" is already open. Do not click there for them.";
    }

    private static String spoken(Duration limit) {
        return limit.toMinutes() + " minutes";
    }

    private static LaunchException instead(LifelineLine line) {
        return line instanceof LifelineLine.Refused refused
                ? new LaunchException(LaunchError.LAUNCH_FAILED, "The VitaminMCP mod in the game could not do its work and "
                        + "gave up (" + refused.reason() + "), so that game was turned away. The log of the game in MultiMC "
                        + "says why. Tell the person.")
                : unexpected();
    }

    private static LaunchException unexpected() {
        return new LaunchException(LaunchError.LAUNCH_FAILED, "The VitaminMCP mod in the game does not speak as expected, "
                + "so that game was turned away. The mod and this server may be of different versions. Tell the person.");
    }

    private static void run(String name, Runnable task) {
        Thread thread = new Thread(task, name);
        thread.setDaemon(true);
        thread.start();
    }
}
