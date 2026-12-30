package moe.vitamin.minecraft.mcp.smoke;

import static moe.vitamin.minecraft.mcp.smoke.Checks.require;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.SocketTimeoutException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.LongPredicate;
import java.util.function.Supplier;
import javax.imageio.ImageIO;

final class LaunchRun {

    private static final String SESSION = "marker";
    private static final int LONG_WAIT_TICKS = 1_200;
    private static final String WINDOW_LINE = "Backend library: LWJGL";
    private static final String ENDS_LINE = "ends it now";

    record Site(Transport server, int port, int agentPort, Pack pack) {
    }

    interface Pack {

        void hold();

        void release();

        List<String> requests();
    }

    interface Markers {

        void show(LaunchCalls calls) throws IOException;
    }

    record Limits(Duration ready, Duration ends, Duration absent, Duration answers, Duration survives, Duration gone,
            Duration closes, Duration held) {
        static final Limits USUAL = new Limits(Duration.ofMinutes(10), Duration.ofSeconds(60), Duration.ofSeconds(10),
                Duration.ofSeconds(90), Duration.ofSeconds(30), Duration.ofSeconds(10), Duration.ofSeconds(25),
                Duration.ofSeconds(1));
    }

    record Servers(Supplier<Mcp> jar, Supplier<Mcp> packaged, Supplier<Mcp> withoutDisplay) {
    }

    private static final String RAISED = "the runner has high integrity and the launcher refuses to start anything "
            + "there, and this run was given no way to medium integrity";

    private final Spec spec;
    private final Servers servers;
    private final StandInData standIn;
    private final Site site;
    private final Path home;
    private final Path out;
    private final Hands hands;
    private final boolean raised;
    private final Path minecraft;
    private final Limits limits;
    private final Checks checks = new Checks();
    Consumer<Long> kill = LaunchRun::destroy;
    Runnable forget = this::forgetTraces;
    LongPredicate running = pid -> ProcessHandle.of(pid).map(ProcessHandle::isAlive).orElse(false);
    Markers markers = this::markers;
    private final LaunchCalls.Stall stall = new LaunchCalls.Stall(this::startedAgain);
    Consumer<List<String>> byHandUntilItEnds = more -> waitFor(byHand(more.toArray(String[]::new)));
    Checks.Body personsGame = this::survives;
    private long longestGoneMillis;
    private long longestEndMillis;

    LaunchRun(Spec spec, Servers servers, StandInData standIn, Site site, Path home, Path out,
            Hands hands, boolean raised, Path minecraft, Limits limits) {
        this.spec = spec;
        this.servers = servers;
        this.standIn = standIn;
        this.site = site;
        this.home = home;
        this.out = out;
        this.hands = hands;
        this.raised = raised;
        this.minecraft = minecraft;
        this.limits = limits;
    }

    Checks checks() {
        return checks;
    }

    static List<Object> windowOptions(Spec spec) {
        return List.copyOf(Json.object(spec.get("clientOptions", "values")).entrySet().stream()
                .filter(option -> !option.getKey().equals("resourcePacks"))
                .map(option -> (Object) (option.getKey() + ":" + option.getValue()))
                .toList());
    }

    void play() {
        if (raised) {
            refusesRaisedRights("ready", "picture", "playerOnline", "notOnServer", "serversDat", "transfer", "escape");
            return;
        }
        prepare();
        if (servers.withoutDisplay() == null) {
            checks.skip("noDisplayIsRefused", "only Linux names its display to a program in the environment");
        } else {
            starting("noDisplayIsRefused", () -> {
                try (Mcp mcp = session(servers.withoutDisplay())) {
                    noDisplay(calls(mcp));
                }
            });
        }
        play("quickPlay");
        play("server");
    }

    void prepare() {
        standIn.set("options", windowOptions(spec));
        standIn.set("username", player());
    }

    private void startedAgain(String reason) {
        System.out.println("::warning::" + checks.running() + ": started the game once more after "
                + reason.replace("%", "%25").replace("\r", "%0D").replace("\n", "%0A"));
        checks.note("startedAgainAfterAStallInConfiguration", Map.of("check", checks.running(), "reason", reason));
    }

    void starting(String name, Checks.Body body) {
        check(name, () -> {
            endLeftovers(name);
            body.run();
        });
    }

    void check(String name, Checks.Body body) {
        checks.run(name, () -> {
            Map<String, String> before = minecraftFolder();
            body.run();
            requireUntouched(before);
        });
    }

    private void endLeftovers(String before) {
        List<Long> left = standIn.games().stream().filter(this::alive).map(StandInData.Game::pid).toList();
        if (!left.isEmpty()) {
            left.forEach(kill);
            checks.note("gamesLeftBefore " + before, left);
        }
    }

    private boolean alive(StandInData.Game game) {
        return game.exit() == null && running.test(game.pid());
    }

    private static void destroy(long pid) {
        ProcessHandle.of(pid).ifPresent(process -> {
            process.descendants().forEach(ProcessHandle::destroyForcibly);
            process.destroyForcibly();
        });
    }

    Map<String, String> minecraftFolder() {
        if (!Files.exists(minecraft)) {
            return Map.of();
        }
        Map<String, String> found = new TreeMap<>();
        try (var all = Files.walk(minecraft)) {
            for (Path one : all.toList()) {
                found.put(minecraft.relativize(one).toString(), Files.isDirectory(one) ? "folder"
                        : Files.getLastModifiedTime(one).toMillis() + " " + Arrays.hashCode(Files.readAllBytes(one)));
            }
        } catch (IOException e) {
            throw new SmokeException("cannot look at " + minecraft + ": " + e);
        }
        return found;
    }

    void requireUntouched(Map<String, String> before) {
        Map<String, String> after = minecraftFolder();
        require(before.equals(after), minecraft + " changed: " + before.size() + " entries before, "
                + after.size() + " after");
    }

    private void seedMinecraftFolderOfTheRunner() {
        if (System.getenv("CI") == null || Files.exists(minecraft)) {
            return;
        }
        try {
            Files.createDirectories(minecraft);
            Files.writeString(minecraft.resolve("vitaminmcp-must-not-change"), "as it was");
        } catch (IOException e) {
            throw new SmokeException("cannot seed " + minecraft + ": " + e);
        }
    }

    private void forgetTraces() {
        if (!hasInstance()) {
            return;
        }
        Path folder = standIn.instance().resolve("minecraft");
        delete(folder.resolve("logs").resolve("latest.log"));
        delete(folder.resolve("crash-reports"));
    }

    private static void delete(Path path) {
        if (!Files.exists(path)) {
            return;
        }
        try (var all = Files.walk(path)) {
            for (Path one : all.sorted(Comparator.reverseOrder()).toList()) {
                Files.delete(one);
            }
        } catch (IOException e) {
            throw new SmokeException("cannot delete " + path + ": " + e);
        }
    }

    void noDisplay(LaunchCalls calls) {
        int before = standIn.games().size();
        Mcp.Reply reply = calls.raw(false);
        require(reply.error() && reply.text().contains("launch_failed") && reply.text().contains("WAYLAND_DISPLAY"),
                "expected a refusal for want of a display, got " + reply.text());
        require(standIn.games().size() == before, "a game was started without a display");
    }

    private void toldFailureThenANewStart(LaunchCalls calls) {
        calls.stop();
        LaunchCalls.Answer again = calls.confirmed(limits.answers());
        require(List.of("waiting_for_launcher", "starting", "joining").contains(again.status()),
                "after a told failure and a stop, a new call did not start anew: " + again.reply().text());
        calls.until("ready", limits.ready());
        calls.stop();
        ended();
    }

    private void slowJoin(LaunchCalls calls) {
        forgetDownloadedPacks();
        site.pack().hold();
        try {
            calls.until("joining", limits.ready());
            LaunchCalls.Answer later = calls.confirmed(limits.answers());
            require("joining".equals(later.status()),
                    "while the join was held back client_launch said " + later.reply().text());
        } finally {
            site.pack().release();
        }
    }

    private void refusesRaisedRights(String... notRun) {
        starting("raisedRightsAreRefused", () -> {
            try (Mcp mcp = session()) {
                Mcp.Reply reply = calls(mcp).raw(false);
                require(reply.error() && reply.text().contains("launch_failed")
                        && reply.text().contains("administrator rights"), "expected a refusal of the rights, got "
                                + reply.text());
            }
        });
        for (String name : notRun) {
            checks.skip(name, RAISED);
        }
    }

    private String player() {
        return spec.text("server", "username");
    }

    private LaunchCalls calls(Mcp mcp) {
        return new LaunchCalls(mcp, SESSION, System::nanoTime, stall);
    }

    private Mcp session() {
        return session(servers.jar());
    }

    private Mcp session(Supplier<Mcp> server) {
        Mcp mcp = server.get();
        try {
            Sessions.open(mcp, SESSION, site.agentPort());
        } catch (RuntimeException e) {
            mcp.close();
            throw e;
        }
        return mcp;
    }

    private void play(String form) {
        standIn.set("form", form);
        try (Mcp mcp = session()) {
            LaunchCalls calls = calls(mcp);
            if (form.equals("quickPlay")) {
                starting("playerOnlineWithABotOfTheSameName", () -> playerOnline(mcp, calls));
                starting("aNewStartAfterAToldFailure", () -> toldFailureThenANewStart(calls));
            }
            byte[] serversDat = serversDatIfMade();
            LaunchCalls.Answer[] ready = new LaunchCalls.Answer[1];
            if (form.equals("quickPlay")) {
                starting("joiningThatOutlastsACallIsNotNotOnServer", () -> slowJoin(calls));
            }
            Checks.Body getsReady = () -> {
                ready[0] = calls.until("ready", limits.ready());
                calls.millisBetween("joining", "ready").ifPresent(millis ->
                        checks.note(form + "SecondsFromJoiningToReady", millis / 1000.0));
                picture(ready[0]);
                require(Boolean.TRUE.equals(ready[0].facts().get("control")),
                        "control is off: " + ready[0].reply().text());
                site.server().awaitPlayer(player());
                require(gameLogText().contains(WINDOW_LINE), "the game log has no '" + WINDOW_LINE
                        + "', so a window that opens would go unseen");
            };
            if (form.equals("quickPlay")) {
                check(form + "Ready", getsReady);
            } else {
                starting(form + "Ready", getsReady);
            }
            if (ready[0] == null) {
                checks.skip(form + "Rest", "the game did not get ready");
                return;
            }
            check(form + "PictureShowsBothMarkers", () -> markers.show(calls));
            if (form.equals("quickPlay")) {
                check("notOnServerAfterAKick", () -> kicked(calls));
                check("stopEndsTheGame", () -> {
                    calls.stop();
                    endedByTheMod();
                });
            } else {
                escape(mcp);
                check("transferToAServerOutsideTheTicketIsRefused", () -> transfer(calls));
                check("stopAfterTheTransfer", () -> {
                    calls.stop();
                    endedByTheMod();
                });
            }
            check(form + "LeavesServersDatUnchanged", () -> {
                byte[] after = serversDat();
                require(Arrays.equals(serversDat, after), "servers.dat changed: "
                        + length(serversDat) + " bytes before, " + length(after) + " after");
            });
            checks.note(form + "LongestCallMillis", calls.longestMillis());
        }
    }

    private static int length(byte[] bytes) {
        return bytes == null ? 0 : bytes.length;
    }

    private byte[] serversDatIfMade() {
        return hasInstance() ? serversDat() : null;
    }

    private byte[] serversDat() {
        Path file = standIn.instance().resolve("minecraft").resolve("servers.dat");
        try {
            return Files.exists(file) ? Files.readAllBytes(file) : null;
        } catch (IOException e) {
            throw new SmokeException("cannot read " + file + ": " + e);
        }
    }

    private void picture(LaunchCalls.Answer answer) throws IOException {
        require(answer.reply().images().size() == 1, "ready came without one picture: " + answer.reply().text());
        BufferedImage image = ImageIO.read(new java.io.ByteArrayInputStream(answer.reply().images().getFirst().data()));
        require(image != null, "the picture of ready is not an image");
    }

    private void markers(LaunchCalls calls) throws IOException {
        site.server().run(spec.texts("server", "setup"));
        site.server().awaitPlayerAt(player(), 0.0, 198.38, 0.0);
        site.server().run(spec.texts("server", "show", "a"));
        Judge judge = new Judge(spec);
        Path kept = out.resolve("launch-picture.png");
        List<String> last = new ArrayList<>();
        try {
            Await.until("the picture of client_launch to show set a", limits.answers(), () -> {
                LaunchCalls.Answer answer = calls.confirmed(limits.answers());
                require("ready".equals(answer.status()), "no longer ready: " + answer.reply().text());
                require(answer.facts().get("file") instanceof String, "no file: " + answer.reply().text());
                try {
                    Files.copy(Path.of((String) answer.facts().get("file")), kept,
                            java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                    last.clear();
                    last.addAll(judge.mismatches(ImageIO.read(kept.toFile()), "a"));
                } catch (IOException e) {
                    throw new SmokeException("cannot read the picture: " + e);
                }
                return last.isEmpty() ? true : null;
            });
        } catch (Await.TimedOut e) {
            throw new SmokeException(e.getMessage() + ": " + last);
        }
    }

    void playerOnline(Mcp mcp, LaunchCalls calls) {
        Mcp.Reply bot = mcp.call("bot_spawn", Map.of("session", SESSION, "name", player()));
        require(!bot.error(), "the bot did not join: " + bot.text());
        forget.run();
        calls.refused("player_online", limits.ready());
        endedByTheMod();
        requireNoWindow();
        require(site.server().reaches("entity @a[name=" + player() + "]", Duration.ZERO),
                "the bot is no longer on the server");
        Mcp.Reply reset = mcp.call("session_reset", Map.of("session", SESSION));
        require(!reset.error(), "session_reset failed: " + reset.text());
        awaitAbsent();
    }

    void kicked(LaunchCalls calls) {
        long asked = System.nanoTime();
        site.server().run(List.of("kick " + player()));
        awaitNotOnServer(calls);
        checks.note("secondsFromKickToNotOnServer", Duration.ofNanos(System.nanoTime() - asked).toMillis() / 1000.0);
        require("not_on_server".equals(calls.confirmed(limits.answers()).status()), "it did not stay not_on_server");
        require(!site.server().reaches("entity @a[name=" + player() + "]", limits.absent()),
                "the game joined again by itself");
    }

    private void awaitNotOnServer(LaunchCalls calls) {
        Await.until("not_on_server", limits.answers(),
                () -> "not_on_server".equals(calls.call().status()) ? true : null);
    }

    void transfer(LaunchCalls calls) throws IOException {
        try (ServerSocket elsewhere = new ServerSocket(0, 1, InetAddress.getByAddress(new byte[] {127, 0, 0, 1}))) {
            elsewhere.setSoTimeout((int) limits.absent().toMillis());
            site.server().run(List.of("transfer 127.0.0.1 " + Guard.port(elsewhere.getLocalPort()) + " " + player()));
            awaitNotOnServer(calls);
            require(standIn.games().stream().anyMatch(this::alive),
                    "the game is not alive after the transfer");
            awaitAbsent();
            try {
                elsewhere.accept().close();
                throw new SmokeException("the game connected to the server it was transferred to");
            } catch (SocketTimeoutException refused) {
                System.out.println("smoke: nothing connected to the other server");
            }
        }
    }

    private void escape(Mcp mcp) {
        if (hands == null) {
            checks.skip("escapeStopsControl", "this system has no way here to press a key as a person does");
            return;
        }
        check("escapeStopsControl", () -> escapeStops(mcp));
    }

    void escapeStops(Mcp mcp) {
        hands.focusGame();
        Mcp.Pending held = longAction(mcp);
        Await.until("the long action to end", limits.answers(), () -> {
            if (held.done()) {
                return true;
            }
            hands.tap("Escape");
            return null;
        });
        Mcp.Reply reply = held.await();
        require(reply.error() && reply.text().contains(ActAnswers.CANCELLED),
                "Esc did not stop the running action: " + reply.text());
    }

    private Mcp.Pending longAction(Mcp mcp) {
        site.server().run(List.of("gamemode spectator " + player(), "tp " + player() + " 0.0 198.38 0.0 0 0"));
        site.server().awaitPlayerAt(player(), 0.0, 198.38, 0.0);
        Mcp.Pending held = mcp.begin(ActCalls.TOOL,
                ActCalls.arguments(SESSION, List.of(ActCalls.pressKey("key.jump", LONG_WAIT_TICKS))));
        require(site.server().reaches("entity @a[name=" + player() + ",x=0.0,y=198.38,z=0.0,distance=1.0..]",
                limits.answers()), "the long action did not move the player, so it is not known to run");
        long until = System.nanoTime() + limits.held().toNanos();
        Await.until("the long action to stay running", limits.answers(), () -> {
            require(!held.done(), "the long action ended on its own");
            return System.nanoTime() - until >= 0 ? true : null;
        });
        return held;
    }

    void endAndTime(Mcp mcp, boolean killed) {
        long from = System.nanoTime();
        AtomicBoolean serverEnded = new AtomicBoolean();
        CompletableFuture<Long> gone = CompletableFuture.supplyAsync(() -> millisToTheLastGame(from, serverEnded),
                watch -> Thread.ofPlatform().daemon().name("smoke-game-end").start(watch));
        try {
            end(mcp, killed);
        } finally {
            serverEnded.set(true);
        }
        long closed = millisSince(from);
        longestEndMillis = Math.max(longestEndMillis, closed);
        checks.note("longestSecondsToEndTheServer", longestEndMillis / 1000.0);
        long millis = goneAfter(gone);
        longestGoneMillis = Math.max(longestGoneMillis, millis);
        checks.note("longestSecondsFromTheEndToTheGameGone", longestGoneMillis / 1000.0);
        require(millis <= limits.gone().toMillis(),
                "the game was gone only " + millis + " ms after the MCP server was ended");
        require(closed <= limits.closes().toMillis(), "the MCP server took " + closed + " ms to end");
    }

    private long millisToTheLastGame(long from, AtomicBoolean serverEnded) {
        AtomicReference<Long> none = new AtomicReference<>();
        return Await.until("every game to be gone", limits.ends(), () -> {
            boolean last = serverEnded.get();
            if (standIn.games().stream().anyMatch(this::alive)) {
                none.set(null);
                return null;
            }
            none.compareAndSet(null, millisSince(from));
            return last ? none.get() : null;
        });
    }

    private static long goneAfter(CompletableFuture<Long> gone) {
        try {
            return gone.join();
        } catch (CompletionException e) {
            if (e.getCause() instanceof RuntimeException failed) {
                throw failed;
            }
            throw e;
        }
    }

    private static long millisSince(long from) {
        return Duration.ofNanos(System.nanoTime() - from).toMillis();
    }

    private void awaitAbsent() {
        Await.until("the player to be gone from the server", limits.ends(),
                () -> site.server().reaches("entity @a[name=" + player() + "]", Duration.ZERO) ? null : true);
    }

    private StandInData.Game ended() {
        return Await.until("every game the stand-in started to end", limits.ends(), () -> {
            List<StandInData.Game> games = standIn.games();
            require(!games.isEmpty(), "the stand-in started no game");
            return games.stream().noneMatch(this::alive) && games.getLast().exit() != null
                    ? games.getLast() : null;
        });
    }

    void endedByTheMod() {
        ended();
        require(gameLogText().contains(ENDS_LINE), "the game log does not say the mod ended the game");
        Path reports = standIn.instance().resolve("minecraft").resolve("crash-reports");
        try (var all = Files.exists(reports) ? Files.list(reports) : java.util.stream.Stream.<Path>empty()) {
            List<String> found = all.map(report -> report.getFileName().toString()).toList();
            require(found.isEmpty(), "the game left a crash report: " + found);
        } catch (IOException e) {
            throw new SmokeException("cannot list " + reports + ": " + e);
        }
    }

    private void requireNoWindow() {
        require(!gameLogText().contains(WINDOW_LINE), "the game had opened its window before it ended");
    }

    void ends() {
        if (raised) {
            refusesRaisedRights("ends", "endsThroughNpx");
            return;
        }
        prepare();
        for (boolean killed : List.of(false, true)) {
            String how = killed ? "Killed" : "Closed";
            starting("serverIs" + how + "WhileTheLauncherPrepares", () -> preparing(killed));
            starting("serverIs" + how + "OnceTheGameProcessIsStarted", () -> loading(killed));
            starting("serverIs" + how + "WhileTheGameJoins", () -> joining(killed));
            starting("serverIs" + how + "WhileTheGameIsPlayed", () -> playing(killed));
            starting("serverIs" + how + "WhileTheGameActs", () -> acting(killed));
            if (servers.packaged() == null) {
                checks.skip("npxServerIs" + how, "no npm package was given to this run");
            } else {
                starting("npxServerIs" + how, () -> throughNpx(killed));
            }
        }
    }

    private static void end(Mcp mcp, boolean killed) {
        if (killed) {
            mcp.kill();
        } else {
            mcp.close();
        }
    }

    private void preparing(boolean killed) {
        forget.run();
        int before = standIn.games().size();
        standIn.hold(true);
        Mcp mcp = session();
        try {
            String status = calls(mcp).confirmed(limits.answers()).status();
            require(status.equals("waiting_for_launcher"), "expected the launcher to be waited for, got " + status);
        } finally {
            end(mcp, killed);
            standIn.hold(false);
        }
        Await.until("the launcher to start the late game", limits.ends(),
                () -> standIn.games().size() > before ? true : null);
        endedByTheMod();
        requireNoWindow();
    }

    private void loading(boolean killed) {
        forget.run();
        int before = standIn.games().size();
        Mcp mcp = session();
        try {
            LaunchCalls calls = calls(mcp);
            calls.confirmed(limits.answers());
            Await.until("the game process", limits.ready(), () -> standIn.games().size() > before ? true : null);
        } finally {
            end(mcp, killed);
        }
        endedByTheMod();
        checks.note("windowWasOpenWhenTheServerWas" + (killed ? "Killed" : "Closed") + "AfterTheGameStarted",
                gameLogText().contains(WINDOW_LINE));
        awaitAbsent();
    }

    private void joining(boolean killed) {
        forget.run();
        forgetDownloadedPacks();
        int asked = site.pack().requests().size();
        site.pack().hold();
        try {
            Mcp mcp = session();
            try {
                calls(mcp).until("joining", limits.ready());
                Await.until("the game to ask for the pack while it joins", limits.answers(),
                        () -> site.pack().requests().size() > asked ? true : null);
            } catch (RuntimeException e) {
                mcp.close();
                throw e;
            }
            endAndTime(mcp, killed);
            endedByTheMod();
        } finally {
            site.pack().release();
        }
        awaitAbsent();
    }

    private void playing(boolean killed) {
        forget.run();
        Mcp mcp = session();
        try {
            calls(mcp).until("ready", limits.ready());
            site.server().awaitPlayer(player());
        } catch (RuntimeException e) {
            mcp.close();
            throw e;
        }
        endAndTime(mcp, killed);
        endedByTheMod();
        awaitAbsent();
    }

    private void acting(boolean killed) {
        forget.run();
        Mcp mcp = session();
        try {
            calls(mcp).until("ready", limits.ready());
            site.server().awaitPlayer(player());
            longAction(mcp);
        } catch (RuntimeException e) {
            mcp.close();
            throw e;
        }
        endAndTime(mcp, killed);
        endedByTheMod();
        awaitAbsent();
    }

    private void forgetDownloadedPacks() {
        if (hasInstance()) {
            delete(standIn.instance().resolve("minecraft").resolve("downloads"));
        }
    }

    private boolean hasInstance() {
        try (var listed = Files.list(standIn.folder().resolve("instances"))) {
            return listed.findAny().isPresent();
        } catch (IOException e) {
            throw new SmokeException("cannot list the instances: " + e);
        }
    }

    private void throughNpx(boolean killed) {
        forget.run();
        Mcp mcp = session(servers.packaged());
        List<ProcessHandle> processes;
        try {
            calls(mcp).until("ready", limits.ready());
            site.server().awaitPlayer(player());
            processes = mcp.processes();
            require(processes.stream().anyMatch(process -> process.info().command().orElse("").contains("java")),
                    "the MCP server is not among the processes of npx: " + names(processes));
        } catch (RuntimeException e) {
            mcp.close();
            throw e;
        }
        endAndTime(mcp, killed);
        endedByTheMod();
        awaitAbsent();
        try {
            Await.until("every process of npx to end", limits.ends(),
                    () -> processes.stream().noneMatch(ProcessHandle::isAlive) ? true : null);
        } catch (Await.TimedOut e) {
            List<ProcessHandle> left = processes.stream().filter(ProcessHandle::isAlive).toList();
            String names = names(left);
            left.forEach(ProcessHandle::destroyForcibly);
            throw new SmokeException("processes stayed after npx was " + (killed ? "killed" : "closed") + ": " + names);
        }
    }

    private static String names(List<ProcessHandle> processes) {
        return processes.stream().map(process -> process.info().command().orElse("unknown")).toList().toString();
    }

    private Path gameLog() {
        return standIn.instance().resolve("minecraft").resolve("logs").resolve("latest.log");
    }

    private String gameLogText() {
        try {
            return Files.readString(gameLog(), java.nio.charset.StandardCharsets.ISO_8859_1);
        } catch (IOException e) {
            throw new SmokeException("cannot read the game log: " + e);
        }
    }

    void persons() {
        checks.skip("aGameStartedByLoomSurvives", "this check starts no Loom game: the job has no Loom downloads; "
                + "the game of the same instance started without an address stands for a person's game");
        if (raised) {
            refusesRaisedRights("instanceIsMade", "noWindowWithoutATicket", "aGameAPersonStartedSurvives");
            return;
        }
        prepare();
        seedMinecraftFolderOfTheRunner();
        starting("instanceIsMade", () -> {
            try (Mcp mcp = session()) {
                LaunchCalls calls = calls(mcp);
                calls.until("ready", limits.ready());
                calls.stop();
            }
            endedByTheMod();
        });
        starting("noWindowWithoutATicket", () -> {
            forget.run();
            int before = standIn.games().size();
            byHandUntilItEnds.accept(List.of("--server", UUID.randomUUID() + ".vitaminmcp.invalid:1"));
            require(standIn.games().size() > before, "the stand-in started no game");
            endedByTheMod();
            requireNoWindow();
            require(!site.server().reaches("entity @a[name=" + player() + "]", limits.absent()),
                    "a game without a ticket joined the server");
        });
        starting("aGameAPersonStartedSurvives", personsGame);
    }

    private Process byHand(String... more) {
        List<String> command = new ArrayList<>(List.of(standIn.program().toString(), "--launch",
                standIn.instance().getFileName().toString()));
        command.addAll(List.of(more));
        ProcessBuilder builder = new ProcessBuilder(command)
                .directory(standIn.folder().toFile())
                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .redirectError(ProcessBuilder.Redirect.DISCARD);
        builder.environment().put("VITAMINMCP_HOME", home.toString());
        try {
            return builder.start();
        } catch (IOException e) {
            throw new SmokeException("cannot start the stand-in: " + e);
        }
    }

    private void waitFor(Process process) {
        try {
            process.onExit().get(limits.ready().toMillis(), TimeUnit.MILLISECONDS);
        } catch (ExecutionException | TimeoutException e) {
            process.destroyForcibly();
            throw new SmokeException("the stand-in did not end: " + e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new SmokeException("interrupted waiting for the stand-in");
        }
    }

    private void survives() {
        Process launcher = byHand();
        RunningClient persons = null;
        try {
            persons = Handshakes.await(home, java.util.Set.of(), limits.ready(), launcher);
            try (Mcp mcp = session()) {
                LaunchCalls calls = calls(mcp);
                calls.until("ready", limits.ready());
                site.server().awaitPlayer(player());
            }
            awaitAbsent();
            require(!launcher.waitFor(limits.survives().toSeconds(), TimeUnit.SECONDS),
                    "the game a person started ended with the MCP server");
            require(persons.instanceId().equals(persons.control().hello().get("instanceId")),
                    "the game a person started no longer answers hello");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new SmokeException("interrupted");
        } finally {
            if (persons != null) {
                persons.close();
            }
            launcher.descendants().forEach(ProcessHandle::destroyForcibly);
            launcher.destroyForcibly();
        }
    }
}
