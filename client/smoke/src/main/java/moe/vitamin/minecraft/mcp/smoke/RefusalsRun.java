package moe.vitamin.minecraft.mcp.smoke;

import static moe.vitamin.minecraft.mcp.smoke.Checks.require;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Predicate;
import java.util.function.Supplier;
import javax.imageio.ImageIO;

final class RefusalsRun {

    static final String ELSEWHERE = "192.0.2.1";

    private static final int LOST_FOCUS_TICKS = 40;

    private final Spec spec;
    private final Launcher launcher;
    private final Path out;
    private final Path pack;
    private final String server;
    private final SmokeRun.Timeouts timeouts;
    private final Duration patience;
    private final Checks checks = new Checks();
    private final Stall stall = Stall.noted(checks::running, checks::note);

    RefusalsRun(Spec spec, Launcher launcher, Path out, Path pack, String server,
            SmokeRun.Timeouts timeouts, Duration patience) {
        this.spec = spec;
        this.launcher = launcher;
        this.out = out;
        this.pack = pack;
        this.server = server;
        this.timeouts = timeouts;
        this.patience = patience;
    }

    Checks checks() {
        return checks;
    }

    void coveredAndKicked(Transport transport, Supplier<Desktop> desktops) {
        String player = spec.text("server", "username");
        checks.run("allowedClient", () -> {
            try (RunningClient client = joined(transport, "refusals-allowed", pack, null)) {
                SmokeRun run = game(transport, client);
                run.prepare(player);
                run.warmUp();
                checks.run("noPauseMenuAfterLosingFocus", () -> covered(transport, client, run, desktops.get()));
                checks.run("wrongTokenIsUnauthorized", () -> refused(client.control().probe("POST",
                        "/v1/screenshot", ClientControl.screenshotRequest(), "wrong-token", Map.of()),
                        401, "unauthorized"));
                checks.run("originIsRefused", () -> refused(client.control().probe("POST",
                        "/v1/screenshot", ClientControl.screenshotRequest(), null,
                        Map.of("Origin", "http://example.invalid")), 403, "origin_not_allowed"));
                checks.run("kickedScreenIsCaptured", () -> {
                    transport.run(List.of("kick " + player));
                    awaitPhase(client, "disconnected");
                    disconnected(client, "kicked.png");
                });
            }
        });
    }

    void transferred(Transport first, Transport second, int secondPort) {
        String player = spec.text("server", "username");
        checks.run("transferToAServerOutsideTheListGivesNoImage", () -> {
            try (RunningClient client = joined(first, "refusals-transfer", pack, server)) {
                SmokeRun run = game(first, client);
                run.prepare(player);
                run.warmUp();
                new DirectCamera(spec, first, client.control()).change("a");
                require(new Judge(spec).mismatches(decode(client.control().screenshot()), "a").isEmpty(),
                        "the first server does not show set a before the transfer");
                try (Asking asking = new Asking(client)) {
                    asking.awaitPictures(1);
                    first.run(List.of("transfer 127.0.0.1 " + secondPort + " @a"));
                    second.awaitPlayer(player);
                    Await.until("the client to say it is on a server outside the list", timeouts.join(), () -> {
                        alive(client);
                        Map<String, Object> hello = client.control().hello();
                        return "play".equals(hello.get("phase")) && hello.get("server") != null
                                && Boolean.FALSE.equals(Json.object(hello.get("server")).get("allowed"))
                                ? true : null;
                    });
                    second.run(spec.texts("server", "setup"));
                    second.awaitPlayerAt(player, 0.0, 198.38, 0.0);
                    second.run(spec.texts("server", "show", "b"));
                    asking.awaitAnswers(3);
                    checks.note("transferAnswers", asking.finish());
                }
                refused(client.control().probe("POST", "/v1/screenshot",
                        ClientControl.screenshotRequest(), null, Map.of()), 403, "server_not_allowed");
            }
        });
    }

    private final class Asking implements AutoCloseable {

        private static final long PAUSE_MILLIS = 50;

        private final RunningClient client;
        private final Thread thread;
        private final List<String> wrong = new CopyOnWriteArrayList<>();
        private volatile int pictures;
        private volatile int refusals;
        private volatile boolean stopped;

        private Asking(RunningClient client) {
            this.client = client;
            this.thread = Thread.ofPlatform().daemon().name("asking-for-screenshots").start(this::ask);
        }

        private void ask() {
            try {
                while (!stopped) {
                    ClientControl.Response response = client.control().probe("POST", "/v1/screenshot",
                            ClientControl.screenshotRequest(), null, Map.of());
                    if (response.status() == 200) {
                        judge(response);
                        pictures++;
                    } else {
                        if (response.status() != 403
                                || !"server_not_allowed".equals(ClientControl.code(response.body()))) {
                            wrong.add("HTTP " + response.status() + " " + abbreviated(response.body()));
                        }
                        refusals++;
                        Thread.sleep(PAUSE_MILLIS);
                    }
                }
            } catch (SmokeException | IOException | IllegalArgumentException | ClassCastException e) {
                wrong.add(String.valueOf(e.getMessage()));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }

        private void judge(ClientControl.Response response) throws IOException {
            Screenshot shot = Screenshot.of(Json.object(Json.parse(response.body())));
            Judge judge = new Judge(spec);
            BufferedImage image = decode(shot);
            List<String> mismatches = judge.mismatches(image, "a");
            if (!mismatches.isEmpty()) {
                ClientControl.save(shot, out.resolve("extra").resolve("transfer-" + wrong.size() + ".png"));
                wrong.add(judge.worldMismatches(image, "b").isEmpty()
                        ? "a picture shows the second server"
                        : "a picture does not show the first server: " + mismatches.getFirst());
            }
        }

        private void awaitPictures(int count) {
            Await.until("a screenshot before the transfer", timeouts.warmup(), () -> {
                requireRight();
                alive(client);
                return pictures >= count ? true : null;
            });
        }

        private void awaitAnswers(int more) {
            int until = pictures + refusals + more;
            Await.until("more answers on the second server", timeouts.warmup(), () -> {
                requireRight();
                alive(client);
                return pictures + refusals >= until ? true : null;
            });
        }

        private void requireRight() {
            require(wrong.isEmpty(), "during the transfer: " + wrong.stream().limit(5).toList());
        }

        private Map<String, Object> finish() {
            close();
            requireRight();
            return Map.of("pictures", pictures, "refusals", refusals);
        }

        @Override
        public void close() {
            stopped = true;
            try {
                thread.join();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    void menus(Transport transport) {
        String player = spec.text("server", "username");
        String run = "refusals-menus-" + Long.toString(System.currentTimeMillis(), 36);
        checks.run("menusClient", () -> {
            try (RunningClient client = joined(transport, run, null, null)) {
                boolean listed = checks.run("serverListAfterADisconnectIsRefused", () -> {
                    transport.run(List.of("kick " + player));
                    awaitPhase(client, "disconnected");
                    disconnected(client, "menus-disconnected.png");
                    awaitScreen(client, "Multiplayer", () -> {
                        if ("disconnected".equals(client.control().phase())) {
                            client.control().inputUnlessLoading(keys("key.keyboard.tab", "key.keyboard.enter"));
                        }
                    });
                    refusedOutsideAServer(client);
                });
                if (listed) {
                    checks.run("singleplayerIsRefused", () -> {
                        client.control().input(keys("key.keyboard.escape"));
                        awaitScreen(client, "Title");
                        refusedOutsideAServer(client);
                        client.control().input(keys("key.keyboard.enter"));
                        awaitScreen(client, "Create New World");
                        client.control().input(keys("key.keyboard.enter"));
                        awaitShowing(client, "the singleplayer world", timeouts.join(), state ->
                                "singleplayer".equals(client.control().phase())
                                        && Boolean.TRUE.equals(state.get("inWorld")));
                        refusedOutsideAServer(client);
                    });
                }
            }
        });
    }

    private static List<Map<String, Object>> keys(String... keys) {
        List<Map<String, Object>> steps = new ArrayList<>();
        for (String key : keys) {
            steps.add(Map.of("type", "press", "key", key, "ticks", 1));
            steps.add(Map.of("type", "wait", "ticks", 5));
        }
        return steps;
    }

    private void awaitScreen(RunningClient client, String title) {
        awaitScreen(client, title, () -> {
        });
    }

    private void awaitScreen(RunningClient client, String title, Runnable meanwhile) {
        awaitShowing(client, "the screen '" + title + "'", timeouts.warmup(), state -> {
            boolean there = String.valueOf(state.get("screen")).contains(title);
            if (!there) {
                meanwhile.run();
            }
            return there;
        });
    }

    private void awaitShowing(RunningClient client, String what, Duration within,
            Predicate<Map<String, Object>> reached) {
        Object[] screen = {"never read"};
        try {
            Await.until(what, within, () -> {
                alive(client);
                Map<String, Object> state = client.control().state();
                screen[0] = state.get("screen");
                return reached.test(state) ? true : null;
            });
        } catch (SmokeException e) {
            throw new SmokeException(e.getMessage() + "; the last screen was "
                    + (screen[0] == null ? "none, the game itself" : "'" + screen[0] + "'"));
        }
    }

    private void refusedOutsideAServer(RunningClient client) {
        refused(client.control().probe("POST", "/v1/screenshot",
                ClientControl.screenshotRequest(), null, Map.of()), 403, "server_not_allowed");
    }

    void nothingListening(String address, Supplier<Mcp> servers) {
        checks.run("serverThatIsNotThereLeavesNoServerAndNoImage", () -> {
            try (RunningClient client = launcher.start(new Launch(
                    "refusals-down", spec.text("server", "username"), address, null, null))) {
                awaitPhase(client, "disconnected");
                Map<String, Object> hello = client.control().hello();
                require(hello.get("server") == null, "hello names a server: " + Json.write(hello.get("server")));
                require(hello.get("player") == null, "hello names a player: " + Json.write(hello.get("player")));
                refusedOutsideAServer(client);
                try (Mcp mcp = servers.get()) {
                    Mcp.Reply reply = mcp.call("client_inspect", Map.of("what", "screenshot"));
                    require(reply.error() && reply.text().startsWith("no_client:")
                                    && reply.text().contains("The game could not connect to a server"),
                            "client_inspect did not say the game never connected: " + abbreviated(reply.text()));
                }
            }
        });
    }

    private void covered(Transport transport, RunningClient client, SmokeRun run, Desktop desktop)
            throws IOException {
        try (desktop) {
            new DirectCamera(spec, transport, client.control()).change("a");
            ControlRun focus = new ControlRun(spec, transport, client.control(), desktop,
                    out.resolve("extra"), run::takeAside, patience);
            focus.beforeCaptures();
            client.control().input(List.of(Map.of("type", "wait", "ticks", LOST_FOCUS_TICKS)));
            Path file = out.resolve("extra").resolve("covered.png");
            Screenshot shot = client.control().capture(file);
            require(shot.screen() == null, "the first capture shows the screen " + shot.screen());
            require(!shot.focused(), "the capture says the game is focused");
            require(shot.unready().isEmpty(), shot.unready().toString());
            List<String> mismatches = new Judge(spec).mismatches(decode(shot), "a");
            require(mismatches.isEmpty(), "the first capture does not show set a: " + mismatches);
        }
    }

    void withoutPack(Transport transport) {
        String player = spec.text("server", "username");
        checks.run("judgeFailsWithoutThePack", () -> {
            try (RunningClient client = joined(transport, "refusals-nopack", null, null)) {
                SmokeRun run = game(transport, client);
                run.prepare(player);
                DirectCamera camera = new DirectCamera(spec, transport, client.control());
                try {
                    for (String set : List.of("a", "b")) {
                        camera.change(set);
                        Path file = out.resolve("extra").resolve("nopack-" + set + ".png");
                        Screenshot shot = client.control().capture(file);
                        require(shot.unready().isEmpty(), shot.unready().toString());
                        List<String> mismatches = new Judge(spec).mismatches(decode(shot), set);
                        require(!mismatches.isEmpty(), "set " + set + " matched without the pack");
                        require(mismatches.stream().noneMatch(line -> line.startsWith("size ")),
                                "the capture has the wrong size: " + mismatches);
                    }
                } finally {
                    transport.run(spec.texts("server", "reset"));
                }
            }
        });
    }

    void elsewhere(Transport transport) {
        String player = spec.text("server", "username");
        checks.run("serverOutsideTheAllowListGivesNoImage", () -> {
            try (RunningClient client = stall.arrived(transport.joins(), player,
                    () -> launch("refusals-elsewhere", null, ELSEWHERE), started -> {
                        awaitPhase(started, "play", () -> transport.joins().requireNoStall(player));
                        transport.awaitPlayer(player);
                    })) {
                ClientControl.Response hello = client.control().probe("GET", "/v1/hello", "", null, Map.of());
                require(hello.status() == 200, "hello -> HTTP " + hello.status());
                Map<String, Object> said = Json.object(Json.parse(hello.body()));
                require(said.get("player") == null, "hello names the player: " + hello.body());
                Map<String, Object> where = Json.object(said.get("server"));
                require(Boolean.FALSE.equals(where.get("allowed"))
                                && where.get("typed") == null && where.get("connected") == null,
                        "hello says more than allowed=false: " + hello.body());
                String port = server.substring(server.lastIndexOf(':'));
                require(!hello.body().contains(player) && !hello.body().contains(port),
                        "hello leaks the name or address: " + hello.body());
                ClientControl.Response shot = client.control().probe("POST", "/v1/screenshot",
                        ClientControl.screenshotRequest(), null, Map.of());
                refused(shot, 403, "server_not_allowed");
                require(!shot.body().contains(port), "the refusal names the address: " + shot.body());
            }
        });
    }

    void declinedPack(Transport transport) {
        checks.run("declinedRequiredPackScreenIsCaptured", () -> {
            try (RunningClient client = stall.arrived(transport.joins(), spec.text("server", "username"),
                    () -> launch("refusals-declined", null, null), started -> decline(transport, started))) {
                disconnected(client, "declined.png");
            }
        });
    }

    private void decline(Transport transport, RunningClient client) {
        boolean[] asked = new boolean[1];
        String[] last = {"never asked"};
        try {
            Await.until("the client to decline the required pack and disconnect", timeouts.join(), () -> {
                alive(client);
                String phase = client.control().phase();
                last[0] = "phase " + phase + (asked[0] ? " after" : " without") + " the pack prompt";
                transport.joins().requireNoStall(spec.text("server", "username"));
                if (asked[0] && "disconnected".equals(phase)) {
                    return true;
                }
                if ("configuration".equals(phase)
                        && String.valueOf(client.control().state().get("screen")).contains(PairingRun.PACK_PROMPT)) {
                    asked[0] = true;
                    client.control().inputUnlessLoading(List.of(
                            Map.of("type", "press", "key", "key.keyboard.escape", "ticks", 1),
                            Map.of("type", "wait", "ticks", 5)));
                }
                return null;
            });
        } catch (Await.TimedOut e) {
            throw new SmokeException(e.getMessage() + "; last seen " + last[0]);
        }
    }

    private RunningClient joined(Transport transport, String run, Path enabled, String allowed) throws IOException {
        String player = spec.text("server", "username");
        return stall.arrived(transport.joins(), player, () -> launch(run, enabled, allowed),
                client -> game(transport, client).join(player));
    }

    private RunningClient launch(String run, Path enabled, String allowed) {
        return launcher.start(new Launch(run, spec.text("server", "username"), server, enabled, allowed));
    }

    private SmokeRun game(Transport transport, RunningClient client) {
        return new SmokeRun(spec, transport, client.control(), out, client::alive, timeouts);
    }

    private void awaitPhase(RunningClient client, String phase) {
        awaitPhase(client, phase, () -> {
        });
    }

    private void awaitPhase(RunningClient client, String phase, Runnable meanwhile) {
        Await.until("the client to reach the phase " + phase, timeouts.join(), () -> {
            alive(client);
            meanwhile.run();
            return phase.equals(client.control().phase()) ? true : null;
        });
    }

    private static void alive(RunningClient client) {
        require(client.alive(), "the client process exited");
    }

    private void disconnected(RunningClient client, String name) throws IOException {
        Screenshot shot = client.control().capture(out.resolve("extra").resolve(name));
        require("disconnected".equals(shot.phase()), "the capture was taken in the phase " + shot.phase());
        require(shot.screen() != null, "the capture names no screen");
        require(!shot.synced() && "not_in_play".equals(shot.syncSkipped()),
                "expected synced false with not_in_play, got " + shot.synced() + " " + shot.syncSkipped());
        require(shot.settled(), "settled is false, waiting for " + shot.waitingFor());
        BufferedImage image = decode(shot);
        require(image.getWidth() == spec.integer("image", "width")
                        && image.getHeight() == spec.integer("image", "height"),
                "the capture is " + image.getWidth() + "x" + image.getHeight());
    }

    private static void refused(ClientControl.Response response, int status, String code) {
        require(response.status() == status && code.equals(ClientControl.code(response.body())),
                "expected HTTP " + status + " " + code + ", got " + response.status() + " "
                        + abbreviated(response.body()));
        require(!response.body().contains("\"png\""), "the refusal carries an image");
    }

    private static String abbreviated(String body) {
        return body.length() <= 300 ? body : body.substring(0, 300) + "...";
    }

    private static BufferedImage decode(Screenshot shot) throws IOException {
        BufferedImage image = ImageIO.read(new ByteArrayInputStream(shot.png()));
        require(image != null, "the screenshot is not an image");
        return image;
    }
}
