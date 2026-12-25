package moe.vitamin.minecraft.mcp.smoke;

import static moe.vitamin.minecraft.mcp.smoke.Checks.require;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import javax.imageio.ImageIO;

final class PairingRun {

    record Backend(String session, Transport transport, int gamePort, int agentPort, String set) {
    }

    static final String BEHIND_PROXY = "PairingProxy";
    static final String DIRECT = "PairingDirect";

    private final Spec spec;
    private final Launcher launcher;
    private final Supplier<Mcp> servers;
    private final Path out;
    private final Path pack;
    private final SmokeRun.Timeouts timeouts;
    private final Checks checks = new Checks();
    private int unsettledRetries;

    PairingRun(Spec spec, Launcher launcher, Supplier<Mcp> servers, Path out, Path pack,
            SmokeRun.Timeouts timeouts) {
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

    void run(Backend first, Backend second, int proxyPort) {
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
                } finally {
                    if (direct[0] != null) {
                        direct[0].close();
                    }
                }
            }
        });
    }

    private SmokeRun game(Backend backend, RunningClient client) {
        return new SmokeRun(spec, backend.transport(), client.control(), out, client::alive, timeouts);
    }

    private void show(Backend backend, String player, SmokeRun game) {
        game.prepare(player);
        new DirectCamera(spec, backend.transport(), null).change(backend.set());
    }

    private void open(Mcp mcp, Backend first, Backend second) {
        for (Backend backend : List.of(first, second)) {
            Map<String, Object> started = Sessions.open(
                    mcp, backend.session(), backend.agentPort(), out.resolve("no-bot-runner"));
            require(started.get("clients") != null, "session_start answered without 'clients'");
        }
    }

    private void paired(Mcp mcp, Backend backend, RunningClient expected, String pairedBy, String phase,
            String name) throws IOException {
        Path shots = out.resolve("home").resolve("shots");
        Await.until("client_inspect " + backend.session() + " to settle", timeouts.warmup(), () -> {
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
            return true;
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
        client.control().input(List.of(
                Map.of("type", "press", "key", "key.keyboard.t", "ticks", 1),
                Map.of("type", "wait", "ticks", 5),
                Map.of("type", "text", "text", "/server " + target.session()),
                Map.of("type", "wait", "ticks", 5),
                Map.of("type", "press", "key", "key.keyboard.enter", "ticks", 1),
                Map.of("type", "wait", "ticks", 5)));
    }
}
