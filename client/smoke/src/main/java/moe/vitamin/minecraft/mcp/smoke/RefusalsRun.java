package moe.vitamin.minecraft.mcp.smoke;

import static moe.vitamin.minecraft.mcp.smoke.Checks.require;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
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
            try (RunningClient client = launch("refusals-allowed", pack, null)) {
                SmokeRun run = game(transport, client);
                run.join(player);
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
            try (RunningClient client = launch("refusals-nopack", null, null)) {
                SmokeRun run = game(transport, client);
                run.join(player);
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
            try (RunningClient client = launch("refusals-elsewhere", null, ELSEWHERE)) {
                awaitPhase(client, "play");
                transport.awaitPlayer(player);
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
            try (RunningClient client = launch("refusals-declined", null, null)) {
                Await.until("the client to decline the required pack and disconnect", timeouts.join(), () -> {
                    alive(client);
                    String phase = client.control().phase();
                    if ("disconnected".equals(phase)) {
                        return true;
                    }
                    if ("configuration".equals(phase) && client.control().state().get("screen") != null) {
                        client.control().input(List.of(
                                Map.of("type", "press", "key", "key.keyboard.escape", "ticks", 1),
                                Map.of("type", "wait", "ticks", 5)));
                    }
                    return null;
                });
                disconnected(client, "declined.png");
            }
        });
    }

    private RunningClient launch(String run, Path enabled, String allowed) {
        return launcher.start(new Launch(run, spec.text("server", "username"), server, enabled, allowed));
    }

    private SmokeRun game(Transport transport, RunningClient client) {
        return new SmokeRun(spec, transport, client.control(), out, client::alive, timeouts);
    }

    private void awaitPhase(RunningClient client, String phase) {
        Await.until("the client to reach the phase " + phase, timeouts.join(), () -> {
            alive(client);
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
