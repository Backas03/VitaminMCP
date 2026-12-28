package moe.vitamin.minecraft.mcp.smoke;

import static moe.vitamin.minecraft.mcp.smoke.Checks.require;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import javax.imageio.ImageIO;

final class PairingRun {

    record Backend(String session, Transport transport, int gamePort, int agentPort, String set) {
    }

    interface Inside {
        void run(Mcp mcp, RunningClient client) throws IOException;
    }

    static final String BEHIND_PROXY = "PairingProxy";
    static final String DIRECT = "PairingDirect";
    static final String PACKED = "PairingPacked";
    static final String PROMPTED = "PairingPrompt";
    static final String TRANSFERRED = "PairingTransfer";
    static final String PACK_PROMPT = "requires the use of a custom resource pack";

    private static final long PAUSE_MILLIS = 50;
    private static final String RESPAWN_AT = "32 -60 32";
    private static final Duration RESPAWN_WITHIN = Duration.ofSeconds(60);

    private final Spec spec;
    private final Launcher launcher;
    private final Supplier<Mcp> servers;
    private final Path out;
    private final Path pack;
    private final SmokeRun.Timeouts timeouts;
    private final Function<String, ModConfigFile> configs;
    private final Consumer<String> proxyConsole;
    private final Scene.Patience patience;
    private final String mc;
    private final Checks checks;
    private int unsettledRetries;
    private final List<Object> switchAnswers = new ArrayList<>();

    PairingRun(Spec spec, Launcher launcher, Supplier<Mcp> servers, Path out, Path pack,
            SmokeRun.Timeouts timeouts, Function<String, ModConfigFile> configs, Consumer<String> proxyConsole,
            Scene.Patience patience, String mc) {
        this(spec, launcher, servers, out, pack, timeouts, configs, proxyConsole, patience, mc, new Checks());
    }

    PairingRun(Spec spec, Launcher launcher, Supplier<Mcp> servers, Path out, Path pack,
            SmokeRun.Timeouts timeouts, Function<String, ModConfigFile> configs, Consumer<String> proxyConsole,
            Scene.Patience patience, String mc, Checks checks) {
        this.checks = checks;
        this.mc = mc;
        this.configs = configs;
        this.proxyConsole = proxyConsole;
        this.patience = patience;
        this.spec = spec;
        this.launcher = launcher;
        this.servers = servers;
        this.out = out;
        this.pack = pack;
        this.timeouts = timeouts;
    }

    Checks checks() {
        return checks;
    }

    void run(Backend first, Backend second, Backend packed, int proxyPort, Runnable stopProxy) {
        checks.note("unsettledRetries", unsettledRetries);
        checks.run("pairing", () -> {
            try (RunningClient moving = launcher.start(new Launch(
                    "pairing-proxy", BEHIND_PROXY, "127.0.0.1:" + proxyPort, pack, null))) {
                SmokeRun movingGame = game(first, moving);
                movingGame.join(BEHIND_PROXY);
                show(first, BEHIND_PROXY, movingGame);
                RunningClient[] direct = new RunningClient[1];
                try {
                    try (Mcp mcp = servers.get()) {
                        open(mcp, first, second);
                        checks.run("behindProxyPairsByUuid",
                                () -> paired(mcp, first, moving, "uuid", "play", "proxy-first"));
                        checks.run("serverWithoutTheClientRefuses", () -> noClient(mcp, second));
                        checks.run("pairFollowsAServerSwitch", () -> {
                            switchServer(moving, second);
                            second.transport().awaitPlayer(BEHIND_PROXY);
                            SmokeRun arrived = game(second, moving);
                            arrived.join(BEHIND_PROXY);
                            show(second, BEHIND_PROXY, arrived);
                            paired(mcp, second, moving, "uuid", "play", "proxy-second");
                            noClient(mcp, first);
                        });
                        direct[0] = launcher.start(new Launch(
                                "pairing-direct", DIRECT, "localhost:" + first.gamePort(), pack, null));
                        SmokeRun directGame = game(first, direct[0]);
                        directGame.join(DIRECT);
                        show(first, DIRECT, directGame);
                        checks.run("twoServersTwoClients", () -> {
                            paired(mcp, first, direct[0], "uuid", "play", "two-first");
                            paired(mcp, second, moving, "uuid", "play", "two-second");
                        });
                    }
                    require(direct[0] != null, "the second client never started");
                    checks.run("kickedBeforeAttachingIsPairedByAddress", () -> {
                        first.transport().run(List.of("kick " + DIRECT));
                        Await.until("the kicked client to show the disconnect screen", timeouts.join(),
                                () -> "disconnected".equals(direct[0].control().phase()) ? true : null);
                        Object typed = Json.object(direct[0].control().hello().get("server")).get("typed");
                        require(String.valueOf(typed).startsWith("localhost"),
                                "the client was meant to have typed localhost, not " + typed);
                        try (Mcp later = servers.get()) {
                            open(later, first, second);
                            paired(later, first, direct[0], "address", "disconnected", null);
                            paired(later, second, moving, "uuid", "play", "after-kick");
                        }
                    });
                    direct[0].close();
                    direct[0] = null;
                    try (Mcp last = servers.get()) {
                        open(last, first, second);
                        Backend[] at = {second};
                        checks.run("pictureStaysWithItsSessionDuringASwitch", () -> {
                            for (Backend target : List.of(first, second, first, second)) {
                                switchWhileAsking(last, moving, at[0], target);
                                at[0] = target;
                            }
                        });
                        checks.run("visitGrowsByOneWithEveryServerSwitch", () -> {
                            for (int hop = 0; hop < 2; hop++) {
                                Backend target = at[0] == first ? second : first;
                                long before = visit(moving);
                                switchServer(moving, target);
                                target.transport().awaitPlayer(BEHIND_PROXY);
                                game(target, moving).join(BEHIND_PROXY);
                                at[0] = target;
                                sameVisit(moving, before + 1, "after the switch to " + target.session());
                            }
                        });
                        checks.run("visitStaysThroughRespawnAndDimensions",
                                () -> respawnAndTravel(moving, at[0]));
                        checks.run("serverSwitchStopsTheAction", () -> {
                            Backend origin = at[0];
                            at[0] = origin == first ? second : first;
                            switchStopsTheAction(moving, origin, at[0]);
                        });
                        checks.run("packScreenBehindTheProxyIsTheLastPair", () -> {
                            if (at[0] != second) {
                                switchServer(moving, second);
                                second.transport().awaitPlayer(BEHIND_PROXY);
                                game(second, moving).join(BEHIND_PROXY);
                                at[0] = second;
                            }
                            packBehindTheProxy(last, first, packed, proxyPort);
                        });
                        long[] beforeTheProxyStopped = {-1};
                        checks.run("lostProxyKeepsTheLastPair", () -> {
                            Backend joined = at[0];
                            paired(last, joined, moving, "uuid", "play", null);
                            beforeTheProxyStopped[0] = visit(moving);
                            stopProxy.run();
                            Await.until("the client to lose the proxy", timeouts.join(),
                                    () -> "disconnected".equals(moving.control().phase()) ? true : null);
                            paired(last, joined, moving, "last_pair", "disconnected", null);
                            noClient(last, joined == first ? second : first);
                        });
                        checks.run("disconnectScreenKeepsTheVisit", () -> {
                            require(beforeTheProxyStopped[0] >= 0, "the proxy was never stopped");
                            require("disconnected".equals(moving.control().phase()),
                                    "the client is not on the disconnect screen");
                            sameVisit(moving, beforeTheProxyStopped[0], "on the disconnect screen");
                        });
                    }
                } finally {
                    if (direct[0] != null) {
                        direct[0].close();
                    }
                }
            }
            checks.run("packScreenOfAnotherAddressIsNotTheFirstServer",
                    () -> packAfterATransfer(first, packed));
            promptOfTheFirstServer(packed);
        });
    }

    void promptOfTheFirstServer(Backend packed) {
        promptOfTheFirstServer(packed, (mcp, client) -> {
        });
    }

    void promptOfTheFirstServer(Backend packed, Inside then) {
        checks.run("packPromptOfTheFirstServerIsClickedOnceControlIsOn", () -> packOfTheFirstServer(packed, then));
    }

    private void switchStopsTheAction(RunningClient moving, Backend origin, Backend target) {
        configs.apply("pairing-proxy").apply(true, moving, patience);
        Walker from = new Walker(origin.transport(), BEHIND_PROXY, moving.control(), patience.answers());
        Walker to = new Walker(target.transport(), BEHIND_PROXY, moving.control(), patience.answers());
        CompletableFuture<ClientControl.Response> walking = from.walking(Walker.holder());
        proxyConsole.accept("send " + BEHIND_PROXY + " " + target.session());
        target.transport().awaitPlayer(BEHIND_PROXY);
        Walker.cancelled(walking, "after the proxy moved the player");
        game(target, moving).join(BEHIND_PROXY);
        to.standsStill("the player to stand still on " + target.session() + " after the switch");
    }

    private static String fresh(String run) {
        return run + "-" + Long.toString(System.currentTimeMillis(), 36);
    }

    private void packBehindTheProxy(Mcp mcp, Backend home, Backend packed, int proxyPort) throws IOException {
        String run = fresh("pairing-pack-proxy");
        try (RunningClient client = launcher.start(new Launch(
                run, PROMPTED, "127.0.0.1:" + proxyPort, pack, null))) {
            SmokeRun game = game(home, client);
            game.join(PROMPTED);
            show(home, PROMPTED, game);
            paired(mcp, home, client, "uuid", "play", null);
            switchServer(client, packed);
            awaitPackPrompt(client);
            packPrompt(paired(mcp, home, client, "last_pair", "configuration", null), "pack-behind-proxy");
            checks.run("packPromptBehindTheProxyIsClickedOnlyForItsOwnServer", () -> {
                configs.apply(run).apply(true, client, patience);
                PackPrompt prompt = new PackPrompt(mcp, client);
                prompt.refuses(home.session(), PackPrompt.PROCEED, ActAnswers.NOT_PAIRED, ActAnswers.STILL_JOINING);
                open(mcp, packed);
                prompt.proceed(packed.session());
                entered(mcp, packed, client, PROMPTED);
            });
        }
    }

    private void packAfterATransfer(Backend home, Backend packed) throws IOException {
        String run = fresh("pairing-transfer");
        try (RunningClient client = launcher.start(new Launch(
                run, TRANSFERRED, "localhost:" + home.gamePort(), pack, null));
                Mcp mcp = servers.get()) {
            SmokeRun game = game(home, client);
            game.join(TRANSFERRED);
            show(home, TRANSFERRED, game);
            open(mcp, home, packed);
            paired(mcp, home, client, "uuid", "play", null);
            home.transport().run(List.of("transfer localhost " + packed.gamePort() + " " + TRANSFERRED));
            awaitPackPrompt(client);
            pairedUnasked(mcp, packed, client);
            noClient(mcp, home);
            packPrompt(paired(mcp, packed, client, "uuid", "configuration", null), "pack-after-transfer");
            awaitPackPrompt(client);
            checks.run("packPromptAfterATransferTakesAClickButNoWorldStep", () -> {
                configs.apply(run).apply(true, client, patience);
                PackPrompt prompt = new PackPrompt(mcp, client);
                prompt.refuses(packed.session(), ActCalls.jump(), ActAnswers.BAD_REQUEST, ActAnswers.NO_WORLD_YET);
                prompt.proceedUnasked(packed.session());
                entered(mcp, packed, client, TRANSFERRED);
            });
        }
    }

    private void packOfTheFirstServer(Backend packed, Inside then) throws IOException {
        String run = fresh("pairing-packed");
        try (RunningClient client = launcher.start(new Launch(
                run, PACKED, "localhost:" + packed.gamePort(), pack, null));
                Mcp mcp = servers.get()) {
            awaitPackPrompt(client);
            open(mcp, packed);
            packPrompt(paired(mcp, packed, client, "uuid", "configuration", null), "pack-first-server");
            PackPrompt prompt = new PackPrompt(mcp, client);
            configs.apply(run).apply(false, client, patience);
            prompt.refuses(packed.session(), PackPrompt.PROCEED,
                    ActAnswers.CONTROL_DISABLED, ActAnswers.CONTROL_REASON);
            configs.apply(run).apply(true, client, patience);
            prompt.proceed(packed.session());
            entered(mcp, packed, client, PACKED);
            then.run(mcp, client);
        }
    }

    void entered(Mcp mcp, Backend backend, RunningClient client, String player) throws IOException {
        SmokeRun game = game(backend, client);
        game.join(player);
        show(backend, player, game);
        paired(mcp, backend, client, "uuid", "play", null);
    }

    private void pairedUnasked(Mcp mcp, Backend expected, RunningClient client) {
        Mcp.Reply reply = mcp.call("client_inspect", Map.of("what", "screenshot",
                "timeoutMillis", ClientControl.SCREENSHOT_TIMEOUT_MILLIS));
        require(!reply.error(), "client_inspect without a session failed: " + reply.text());
        Inspection inspection = new Inspection(Json.object(Json.parse(reply.text())), reply);
        Map<String, Object> facts = inspection.facts();
        require(client.instanceId().equals(facts.get("client"))
                        && expected.session().equals(facts.get("session"))
                        && "uuid".equals(facts.get("pairedBy")),
                "without a session expected " + expected.session() + " by uuid, got session "
                        + facts.get("session") + " by " + facts.get("pairedBy") + " for " + facts.get("client"));
        packPrompt(inspection, "pack-after-transfer-unasked");
    }

    private void awaitPackPrompt(RunningClient client) {
        String[] last = {"never asked"};
        try {
            Await.until("the pack prompt", timeouts.join(), () -> {
                require(client.alive(), "the client process exited");
                String phase = client.control().phase();
                Object screen = client.control().state().get("screen");
                last[0] = "phase " + phase + ", screen " + screen;
                return PackPrompt.isOpen(phase, screen) ? true : null;
            });
        } catch (Await.TimedOut e) {
            throw new SmokeException(e.getMessage() + "; last seen " + last[0]);
        }
    }

    private void packPrompt(Inspection inspection, String name) {
        inspection.copyTo(out.resolve("extra").resolve(name + ".png"));
        require(String.valueOf(inspection.facts().get("screen")).contains(PACK_PROMPT),
                "the picture is not of the pack prompt: " + inspection.facts().get("screen"));
    }

    private void respawnAndTravel(RunningClient moving, Backend backend) {
        Transport server = backend.transport();
        SmokeRun game = game(backend, moving);
        long before = visit(moving);
        server.run(List.of(GameRule.IMMEDIATE_RESPAWN.set(mc, true), "gamemode survival " + BEHIND_PROXY,
                "spawnpoint " + BEHIND_PROXY + " " + RESPAWN_AT, "kill " + BEHIND_PROXY));
        respawned(server);
        server.run(List.of("gamemode spectator " + BEHIND_PROXY));
        game.join(BEHIND_PROXY);
        sameVisit(moving, before, "after a respawn");
        for (String dimension : List.of("minecraft:the_nether", "minecraft:overworld")) {
            server.run(List.of("execute in " + dimension + " run tp " + BEHIND_PROXY + " 0.0 198.38 0.0 0 0"));
            reach(server, "entity @a[name=" + BEHIND_PROXY + ",nbt={Dimension:\"" + dimension + "\"}]");
            game.join(BEHIND_PROXY);
            sameVisit(moving, before, "after going to " + dimension);
        }
    }

    private void respawned(Transport server) {
        String away = "entity @a[name=" + BEHIND_PROXY + ",x=0,y=198,z=0,distance=20..]";
        Duration within = timeouts.join().compareTo(RESPAWN_WITHIN) < 0 ? timeouts.join() : RESPAWN_WITHIN;
        if (!server.reaches(away, within)) {
            throw new SmokeException("the server never reached: " + away + "; the player is at: "
                    + server.whereIs(BEHIND_PROXY));
        }
    }

    private void reach(Transport server, String condition) {
        require(server.reaches(condition, timeouts.join()), "the server never reached: " + condition);
    }

    static long visit(RunningClient client) {
        Object visit = client.control().hello().get("visit");
        require(visit instanceof Number, "hello carries no visit");
        return ((Number) visit).longValue();
    }

    private static void sameVisit(RunningClient client, long expected, String when) {
        Screenshot shot = client.control().screenshot();
        long hello = visit(client);
        require(hello == expected, when + " hello says visit " + hello + ", expected " + expected);
        require(shot.visit() != null && shot.visit() == expected,
                when + " the screenshot says visit " + shot.visit() + ", expected " + expected);
    }

    private void switchWhileAsking(Mcp mcp, RunningClient moving, Backend origin, Backend target)
            throws IOException {
        try (Watch watch = new Watch(mcp, origin, target)) {
            try {
                watch.await("a picture of " + origin.session() + " before the switch", () -> watch.own > 0);
                watch.moving = true;
                switchServer(moving, target);
                target.transport().awaitPlayer(BEHIND_PROXY);
                game(target, moving).join(BEHIND_PROXY);
                int asked = watch.answers;
                watch.await("an answer after the switch", () -> watch.answers >= asked + 2);
                watch.finish();
            } finally {
                watch.stop();
                switchAnswers.add(watch.summary());
                checks.note("switchAnswers", switchAnswers);
            }
        }
        arrived(mcp, target);
        paired(mcp, target, moving, "uuid", "play", null);
    }

    private void arrived(Mcp mcp, Backend target) {
        String[] last = {"never asked"};
        try {
            Await.until("a picture of " + target.session() + " after the switch", timeouts.warmup(), () -> {
                Mcp.Reply reply = ask(mcp, target);
                if (reply.error()) {
                    last[0] = reply.text();
                    return null;
                }
                Inspection inspection = new Inspection(Json.object(Json.parse(reply.text())), reply);
                Path file = out.resolve("extra").resolve("arrived-" + target.session() + ".png");
                inspection.copyTo(file);
                last[0] = "a picture that does not show set " + target.set();
                return target.session().equals(inspection.facts().get("session"))
                        && new Judge(spec).worldMismatches(read(file), target.set()).isEmpty() ? true : null;
            });
        } catch (SmokeException e) {
            throw new SmokeException(e.getMessage() + "; the last answer: " + last[0]);
        }
    }

    private static Mcp.Reply ask(Mcp mcp, Backend backend) {
        return mcp.call("client_inspect", Map.of("session", backend.session(), "what", "screenshot",
                "timeoutMillis", ClientControl.SCREENSHOT_TIMEOUT_MILLIS));
    }

    private final class Watch implements AutoCloseable {

        private final Mcp mcp;
        private final Backend origin;
        private final Backend target;
        private final Thread thread;
        private final List<String> wrong = new CopyOnWriteArrayList<>();
        private volatile int answers;
        private final List<String> during = new ArrayList<>();
        private final List<Integer> repeats = new ArrayList<>();
        private volatile int own;
        private volatile boolean moving;
        private volatile boolean stopped;

        private Watch(Mcp mcp, Backend origin, Backend target) {
            this.mcp = mcp;
            this.origin = origin;
            this.target = target;
            this.thread = Thread.ofPlatform().daemon().name("asking-during-a-switch").start(this::ask);
        }

        private void ask() {
            try {
                while (!stopped) {
                    Mcp.Reply reply = PairingRun.ask(mcp, origin);
                    String answer = reply.error()
                            ? reply.text().split(":", 2)[0]
                            : judge(new Inspection(Json.object(Json.parse(reply.text())), reply));
                    if (moving) {
                        record(answer);
                    }
                    answers++;
                    if (reply.error()) {
                        Thread.sleep(PAUSE_MILLIS);
                    }
                }
            } catch (SmokeException | IllegalArgumentException | ClassCastException e) {
                wrong.add(String.valueOf(e.getMessage()));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }

        private void record(String answer) {
            int last = during.size() - 1;
            if (last >= 0 && during.get(last).equals(answer)) {
                repeats.set(last, repeats.get(last) + 1);
            } else {
                during.add(answer);
                repeats.add(1);
            }
        }

        private Map<String, Object> summary() {
            List<String> inOrder = new ArrayList<>();
            for (int i = 0; i < during.size(); i++) {
                inOrder.add(during.get(i) + " x" + repeats.get(i));
            }
            Map<String, Object> summary = new LinkedHashMap<>();
            summary.put("from", origin.session());
            summary.put("to", target.session());
            summary.put("callsDuringTheMove", repeats.stream().mapToInt(Integer::intValue).sum());
            summary.put("answersInOrder", inOrder);
            return summary;
        }

        private String judge(Inspection inspection) {
            Object session = inspection.facts().get("session");
            if (session == null) {
                return "a picture without a session";
            }
            Backend claimed = origin.session().equals(session) ? origin : target;
            Backend other = claimed == origin ? target : origin;
            Path file = out.resolve("extra").resolve("switch-" + origin.session() + ".png");
            inspection.copyTo(file);
            BufferedImage picture = read(file);
            Judge judge = new Judge(spec);
            if (judge.worldMismatches(picture, other.set()).isEmpty()) {
                inspection.copyTo(out.resolve("extra").resolve("mislabelled-" + wrong.size() + ".png"));
                wrong.add("session " + session + " came with the picture of " + other.session());
                return "session " + session + " with the picture of " + other.session();
            }
            if (judge.worldMismatches(picture, claimed.set()).isEmpty()) {
                if (claimed == origin) {
                    own++;
                }
                return "session " + session + " with its own picture";
            }
            return "session " + session + " with neither world";
        }

        private void await(String what, BooleanSupplier reached) {
            Await.until(what, timeouts.warmup(), () -> {
                requireRight();
                return reached.getAsBoolean() ? true : null;
            });
        }

        private void requireRight() {
            require(wrong.isEmpty(), "switching from " + origin.session() + " to " + target.session() + ": "
                    + wrong.stream().limit(5).toList());
        }

        private void finish() {
            stop();
            requireRight();
        }

        @Override
        public void close() {
            stop();
        }

        private void stop() {
            stopped = true;
            try {
                thread.join();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private static BufferedImage read(Path file) {
        try {
            BufferedImage image = ImageIO.read(file.toFile());
            if (image == null) {
                throw new SmokeException("unreadable capture " + file);
            }
            return image;
        } catch (IOException e) {
            throw new SmokeException("unreadable capture " + file + ": " + e);
        }
    }

    SmokeRun game(Backend backend, RunningClient client) {
        return new SmokeRun(spec, backend.transport(), client.control(), out, client::alive, timeouts);
    }

    void show(Backend backend, String player, SmokeRun game) {
        game.prepare(player);
        new DirectCamera(spec, backend.transport(), null).change(backend.set());
    }

    private void open(Mcp mcp, Backend... backends) {
        for (Backend backend : backends) {
            Map<String, Object> started = Sessions.open(mcp, backend.session(), backend.agentPort());
            require(started.get("clients") != null, "session_start answered without 'clients'");
        }
    }

    Inspection paired(Mcp mcp, Backend backend, RunningClient expected, String pairedBy, String phase,
            String name) throws IOException {
        Path shots = out.resolve("home").resolve("shots");
        return Await.until("client_inspect " + backend.session() + " to settle", timeouts.warmup(), () -> {
            Inspection inspection = Inspection.take(mcp, backend.session());
            List<String> problems = new ArrayList<>(inspection.problems(expected, pairedBy, phase, shots));
            if (!backend.session().equals(inspection.facts().get("session"))) {
                problems.add("session is " + inspection.facts().get("session")
                        + ", expected " + backend.session());
            }
            boolean unsettled = Boolean.FALSE.equals(inspection.facts().get("settled"));
            if (unsettled) {
                problems.removeIf(problem -> problem.startsWith("settled is "));
            }
            require(problems.isEmpty(), "client_inspect " + backend.session() + ": " + problems);
            if (unsettled) {
                checks.note("unsettledRetries", ++unsettledRetries);
                return null;
            }
            if (name != null) {
                Path file = out.resolve("extra").resolve(name + ".png");
                inspection.copyTo(file);
                List<String> mismatches = picture(file, backend.set());
                require(mismatches.isEmpty(), "the picture of " + backend.session()
                        + " does not show set " + backend.set() + ": " + mismatches);
            }
            return inspection;
        });
    }

    private List<String> picture(Path file, String set) {
        try {
            return new Judge(spec).mismatches(ImageIO.read(file.toFile()), set);
        } catch (IOException e) {
            throw new SmokeException("unreadable capture " + file + ": " + e);
        }
    }

    private void noClient(Mcp mcp, Backend backend) {
        String refusal = Inspection.refusal(mcp, backend.session());
        require(refusal.contains("no_client"), "expected no_client for " + backend.session() + ": " + refusal);
    }

    private void switchServer(RunningClient client, Backend target) {
        client.control().inputOnceLoaded(timeouts.join(), List.of(
                Map.of("type", "press", "key", "key.keyboard.t", "ticks", 1),
                Map.of("type", "wait", "ticks", 5),
                Map.of("type", "text", "text", "/server " + target.session()),
                Map.of("type", "wait", "ticks", 5),
                Map.of("type", "press", "key", "key.keyboard.enter", "ticks", 1),
                Map.of("type", "wait", "ticks", 5)));
    }
}
