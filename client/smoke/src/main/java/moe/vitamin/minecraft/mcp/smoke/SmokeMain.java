package moe.vitamin.minecraft.mcp.smoke;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.stream.Stream;

final class SmokeMain {

    private static final SmokeRun.Timeouts TIMEOUTS = new SmokeRun.Timeouts(
            Duration.ofMinutes(15), Duration.ofMinutes(5), Duration.ofMinutes(3));
    private static final Duration PATIENCE = Duration.ofSeconds(8);
    private static final Duration BORDER_FADES = Duration.ofSeconds(40);
    private static final Duration RECORDED_FOR = Duration.ofSeconds(4);
    private static final Duration LISTED_WITHIN = Duration.ofSeconds(60);
    private static final Duration ANSWERS = Duration.ofMinutes(1);
    private static final Duration ACT_ANSWERS = Duration.ofSeconds(20);
    private static final Duration BOOT = Duration.ofMinutes(10);
    private static final Duration MCP_REPLY = Duration.ofMinutes(3);
    private static final int SECOND_AGENT_PORT_OFFSET = 1;
    private static final int PACK_PORT_OFFSET = 2;
    private static final int PROXY_PORT_OFFSET = 12;

    private SmokeMain() {
    }

    public static void main(String[] args) {
        System.exit(run());
    }

    private static int run() {
        try {
            Spec spec = Spec.load(Path.of(System.getProperty("smoke.spec")));
            Settings settings = Settings.from(spec, System::getProperty);
            return smoke(spec, settings);
        } catch (IOException | SmokeException | IllegalArgumentException e) {
            System.err.println("smoke: " + e.getMessage());
            return Judge.UNUSABLE;
        }
    }

    static int smoke(Spec spec, Settings settings) throws IOException {
        SmokeRun.requireNoCaptures(settings.out());
        return switch (settings.check()) {
            case CAPTURE, CONTROL, ATTACH -> pictures(spec, settings);
            case REFUSALS -> refusals(spec, settings);
            case PAIRING -> pairing(spec, settings);
            case PROXY, PROXY_BUNGEE -> proxy(spec, settings);
            case DIAGNOSE -> diagnose(spec, settings);
            case ACT -> act(spec, settings);
            case LAUNCH, LAUNCH_ENDS, LAUNCH_PERSON -> launch(spec, settings);
        };
    }

    private static int pictures(Spec spec, Settings settings) throws IOException {
        boolean attach = settings.check() == Settings.Check.ATTACH;
        Launcher launcher = new GradleLauncher(settings, TIMEOUTS.start());
        try (Transport transport = attach
                ? paper(spec, settings, settings.serverDirectory(), settings.serverPort(), agentPort(spec),
                        "server.log", List.of(), false)
                : transport(spec, settings)) {
            Map<String, Object> report = new LinkedHashMap<>();
            SmokeRun run = null;
            RunningClient client = null;
            Mcp mcp = null;
            try {
                client = launcher.start(new Launch(
                        null, null, settings.server(), settings.pack(), null));
                RunningClient launched = client;
                Camera camera;
                if (attach) {
                    mcp = mcpServer(settings);
                    camera = attached(spec, settings, mcp, client, report, LISTED_WITHIN);
                } else {
                    camera = new DirectCamera(spec, transport, client.control());
                }
                run = new SmokeRun(spec, transport, client.control(), camera, settings.out(),
                        launched::alive, TIMEOUTS);
                run.report().putAll(report);
                if (settings.check() == Settings.Check.CONTROL) {
                    return controlled(spec, settings, transport, run, client);
                }
                SmokeRun.Stage stage = settings.check() == Settings.Check.CAPTURE
                        ? new TerrainChurn(transport, client.control(), run.report(), TerrainChurn.READY_WITHIN,
                                run::warmUpAgain)
                        : new SmokeRun.Stage() {
                        };
                return judged(settings, run.run(settings.shots(), stage));
            } finally {
                if (mcp != null) {
                    mcp.close();
                }
                finish(settings, client, run == null ? report : run.report());
            }
        }
    }

    static Camera attached(Spec spec, Settings settings, Mcp mcp, RunningClient client,
            Map<String, Object> report, Duration listedWithin) {
        Supplier<Map<String, Object>> start = () -> Sessions.open(mcp, "marker", agentPort(spec));
        Map<String, Object> started = listing(start, client.instanceId(), report, listedWithin);
        report.put("sessionClients", started.get("clients"));
        report.put("sessionBots", started.get("bots"));
        return new McpCamera(spec, mcp, "marker", client, settings.home().resolve("shots"));
    }

    private static Map<String, Object> listing(Supplier<Map<String, Object>> start, String instanceId,
            Map<String, Object> report, Duration listedWithin) {
        Predicate<Map<String, Object>> lists =
                answer -> Json.write(answer.get("clients")).contains(instanceId);
        Map<String, Object> first = start.get();
        Object note = first.get("clientsNote");
        report.put("sessionClientsNote", note);
        if (lists.test(first)) {
            report.put("sessionListedAtAttempt", 1);
            return first;
        }
        String missing = "session_start does not list the client " + instanceId + " in 'clients'";
        Consumer<Map<String, Object>> requireSilentClient = answer -> {
            if (!(answer.get("clientsNote") instanceof String said
                    && said.contains(instanceId + " did not answer"))) {
                throw new SmokeException(missing + " and does not say it did not answer: " + Json.write(answer));
            }
        };
        requireSilentClient.accept(first);
        List<Map<String, Object>> answers = new ArrayList<>(List.of(first));
        try {
            return Await.until("session_start to list the client", listedWithin, () -> {
                Map<String, Object> answer = start.get();
                answers.add(answer);
                if (!lists.test(answer)) {
                    requireSilentClient.accept(answer);
                    return null;
                }
                report.put("sessionListedAtAttempt", answers.size());
                return answer;
            });
        } catch (Await.TimedOut e) {
            throw new SmokeException(missing + " after " + answers.size() + " calls, last answer: "
                    + Json.write(answers.getLast()));
        }
    }

    private static int controlled(Spec spec, Settings settings, Transport transport, SmokeRun run,
            RunningClient client) throws IOException {
        try (Desktop desktop = new RealDesktop(() -> client.process() == null
                ? Stream.empty()
                : client.process().toHandle().descendants())) {
            ControlRun checks = new ControlRun(spec, transport, client.control(), desktop,
                    settings.out().resolve("extra"), run::takeAside, PATIENCE);
            WindowRun window = new WindowRun(spec, new DirectCamera(spec, transport, client.control()),
                    client.control(), () -> mcpServer(settings), client.instanceId(),
                    settings.out().resolve("extra"), PATIENCE, BORDER_FADES);
            run.report().put("control", checks.report());
            run.report().put("window", window.report());
            RecordRun record = new RecordRun(spec, new DirectCamera(spec, transport, client.control()),
                    client.control(), () -> mcpServer(settings), client.instanceId(),
                    settings.ffmpeg() == null ? VideoFile.GIF : VideoFile.MP4, VideoFile.player(settings.ffmpeg()),
                    settings.out().resolve("extra"), RECORDED_FOR);
            run.report().put("record", record.report());
            int exit = judged(settings, run.run(settings.shots(), new SmokeRun.Stage() {
                @Override
                public void beforeCaptures() {
                    checks.beforeCaptures();
                }

                @Override
                public void afterCaptures() {
                    window.afterCaptures();
                    record.afterCaptures();
                    checks.afterCaptures();
                }
            }));
            return exit == 0 && !(checks.passed() && window.passed() && record.passed()) ? 1 : exit;
        }
    }

    private static int refusals(Spec spec, Settings settings) throws IOException {
        List<RunningClient> started = new ArrayList<>();
        Launcher gradle = new GradleLauncher(settings, TIMEOUTS.start());
        Launcher launcher = launch -> {
            RunningClient client = gradle.start(launch);
            started.add(client);
            return client;
        };
        RefusalsRun run = new RefusalsRun(spec, launcher, settings.out(), settings.pack(), settings.server(),
                TIMEOUTS, PATIENCE);
        try {
            try (Transport transport = transport(spec, settings)) {
                run.coveredAndKicked(transport, () -> new RealDesktop(() -> {
                    Process process = started.getLast().process();
                    return process == null ? Stream.empty() : process.toHandle().descendants();
                }));
                run.withoutPack(transport);
                run.elsewhere(transport);
                int targetPort = Guard.port(settings.serverPort() + SECOND_AGENT_PORT_OFFSET);
                try (Transport target = StdinTransport.start(
                        paperCommand(settings, "-Xmx1G"),
                        targetServer(settings, targetPort),
                        settings.out().resolve("server-target.log"),
                        BOOT)) {
                    run.transferred(transport, target, targetPort);
                }
                run.menus(transport);
                run.nothingListening("127.0.0.1:" + unusedPort(), () -> mcpServer(settings));
            }
            try (PackHost host = new PackHost(settings.pack());
                    Transport transport = StdinTransport.start(
                            paperCommand(settings, "-Xmx2G"),
                            packServer(settings, host),
                            settings.out().resolve("server-pack.log"),
                            BOOT)) {
                run.declinedPack(transport);
            }
        } finally {
            summarize(settings, run.checks());
        }
        return run.checks().exitCode();
    }

    private static Path packServer(Settings settings, PackHost host) throws IOException {
        Path directory = settings.serverDirectory().resolveSibling(
                settings.serverDirectory().getFileName() + "-pack");
        ServerDirectory.prepare(directory, settings.server(), settings.eula(),
                List.of("require-resource-pack=true", "resource-pack=" + host.url()));
        return directory;
    }

    private static Path targetServer(Settings settings, int port) throws IOException {
        Path directory = settings.serverDirectory().resolveSibling(
                settings.serverDirectory().getFileName() + "-target");
        ServerDirectory.prepare(directory, "127.0.0.1:" + port, settings.eula(),
                List.of("accepts-transfers=true"));
        return directory;
    }

    static int unusedPort() throws IOException {
        try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getByAddress(new byte[] {127, 0, 0, 1}))) {
            return Guard.port(socket.getLocalPort());
        }
    }

    @SuppressWarnings("try")
    private static int pairing(Spec spec, Settings settings) throws IOException {
        int firstPort = settings.serverPort();
        int secondPort = Guard.port(firstPort + SECOND_AGENT_PORT_OFFSET);
        int packPort = Guard.port(firstPort + PACK_PORT_OFFSET);
        int proxyPort = Guard.port(firstPort + PROXY_PORT_OFFSET);
        int firstAgent = agentPort(spec);
        int secondAgent = Guard.port(firstAgent + SECOND_AGENT_PORT_OFFSET);
        int packAgent = Guard.port(firstAgent + PACK_PORT_OFFSET);
        Path directory = settings.serverDirectory();
        StdinTransport[] console = new StdinTransport[1];
        PairingRun run = new PairingRun(spec, new GradleLauncher(settings, TIMEOUTS.start()),
                () -> mcpServer(settings), settings.out(), settings.pack(), TIMEOUTS,
                launched -> ModConfigFile.of(settings.clientDirectory(), settings.mc(), launched),
                command -> console[0].say(command), new Scene.Patience(TIMEOUTS.join(), ACT_ANSWERS, PATIENCE), settings.mc());
        try (PackHost host = new PackHost(settings.pack());
                Transport first = paper(spec, settings, directory.resolve("a"), firstPort, firstAgent,
                        "server-a.log", List.of(), false);
                Transport second = paper(spec, settings, directory.resolve("b"), secondPort, secondAgent,
                        "server-b.log", List.of(), false);
                Transport packed = paper(spec, settings, directory.resolve("pack"), packPort, packAgent,
                        "server-pack.log", List.of("require-resource-pack=true", "resource-pack=" + host.url(),
                                "accepts-transfers=true"), false)) {
            Path proxy = directory.resolve("velocity");
            ServerDirectory.velocity(proxy, proxyPort, Map.of("a", firstPort, "b", secondPort, "pack", packPort), "a");
            try (StdinTransport velocity = StdinTransport.start(
                    List.of(settings.serverJava(), "-Xmx512M", "-jar", settings.velocityJar().toString()),
                    proxy, settings.out().resolve("velocity.log"), BOOT)) {
                console[0] = velocity;
                run.run(new PairingRun.Backend("a", first, firstPort, firstAgent, "a"),
                        new PairingRun.Backend("b", second, secondPort, secondAgent, "b"),
                        new PairingRun.Backend("pack", packed, packPort, packAgent, "a"),
                        proxyPort, velocity::close);
            }
        } finally {
            summarize(settings, run.checks());
        }
        return run.checks().exitCode();
    }

    @SuppressWarnings("try")
    private static int proxy(Spec spec, Settings settings) throws IOException {
        int proxyPort = Guard.port(settings.serverPort() + PROXY_PORT_OFFSET);
        Launcher launcher = new GradleLauncher(settings, TIMEOUTS.start());
        Function<String, ModConfigFile> configs =
                launched -> ModConfigFile.of(settings.clientDirectory(), settings.mc(), launched);
        Scene.Patience patience = new Scene.Patience(TIMEOUTS.join(), ACT_ANSWERS, PATIENCE);
        PairingRun pairing = new PairingRun(spec, launcher, () -> mcpServer(settings), settings.out(),
                settings.pack(), TIMEOUTS, configs, command -> {
                }, patience, settings.mc());
        try (ProxyRun.Server first = behindAProxy(spec, settings, "a", 0);
                ProxyRun.Server second = behindAProxy(spec, settings, "b", SECOND_AGENT_PORT_OFFSET)) {
            first.start();
            second.start();
            try (StdinTransport proxy = proxyInFront(settings, proxyPort, Map.of("a", settings.serverPort(),
                    "b", Guard.port(settings.serverPort() + SECOND_AGENT_PORT_OFFSET)))) {
                new ProxyRun(pairing, launcher, () -> mcpServer(settings), () -> mcpServerWithBots(settings),
                        settings.pack(), configs, TIMEOUTS, patience, first, second, proxyPort).run();
            }
        } finally {
            summarize(settings, pairing.checks());
        }
        return pairing.checks().exitCode();
    }

    private static ProxyRun.Server behindAProxy(Spec spec, Settings settings, String name, int offset) {
        int port = Guard.port(settings.serverPort() + offset);
        int agent = Guard.port(agentPort(spec) + offset);
        int[] starts = {0};
        return new ProxyRun.Server(name, port, agent, () -> paper(spec, settings,
                settings.serverDirectory().resolve(name), port, agent,
                "server-" + name + "-" + ++starts[0] + ".log", List.of(), false));
    }

    private static StdinTransport proxyInFront(Settings settings, int port, Map<String, Integer> backends)
            throws IOException {
        if (settings.check() == Settings.Check.PROXY_BUNGEE) {
            Path directory = settings.serverDirectory().resolve("bungeecord");
            ServerDirectory.bungeecord(directory, port, backends, "a");
            return StdinTransport.start(
                    List.of(settings.serverJava(), "-Xmx512M", "-jar", settings.bungeeJar().toString()),
                    directory, settings.out().resolve("bungeecord.log"), BOOT, Map.of(),
                    StdinTransport.Console.BUNGEECORD);
        }
        Path directory = settings.serverDirectory().resolve("velocity");
        ServerDirectory.velocity(directory, port, backends, "a");
        return StdinTransport.start(
                List.of(settings.serverJava(), "-Xmx512M", "-jar", settings.velocityJar().toString()),
                directory, settings.out().resolve("velocity.log"), BOOT);
    }

    private static int diagnose(Spec spec, Settings settings) throws IOException {
        int port = settings.serverPort();
        int agent = agentPort(spec);
        int readOnlyPort = Guard.port(port + SECOND_AGENT_PORT_OFFSET);
        int readOnlyAgent = Guard.port(agent + SECOND_AGENT_PORT_OFFSET);
        Path directory = settings.serverDirectory();
        BrokenPacks packs = BrokenPacks.read(Path.of(System.getProperty("smoke.broken")));
        DiagnoseRun run = new DiagnoseRun(spec, new GradleLauncher(settings, TIMEOUTS.start()),
                () -> mcpServer(settings), settings.out(), settings.pack(),
                MenuPlan.read(Path.of(System.getProperty("smoke.menu"))), TIMEOUTS,
                new Scene.Patience(TIMEOUTS.join(), ANSWERS, PATIENCE), settings.mc());
        try (PackHost host = new PackHost(PackChecks.served(packs));
                Transport first = paper(spec, settings, directory.resolve("a"), port, agent,
                        "server-a.log", List.of(), false)) {
            run.run(new DiagnoseRun.Site("diagnose", first, port, agent), host, unusedPort(), visit -> {
                try (Transport readOnly = paper(spec, settings, directory.resolve("read-only"), readOnlyPort,
                        readOnlyAgent, "server-read-only.log", List.of("accepts-transfers=true"), true)) {
                    visit.accept(new DiagnoseRun.Site("read-only", readOnly, readOnlyPort, readOnlyAgent));
                }
            });
        } finally {
            summarize(settings, run.checks());
        }
        return run.checks().exitCode();
    }

    private static int act(Spec spec, Settings settings) throws IOException {
        int port = settings.serverPort();
        int agent = agentPort(spec);
        int readOnlyPort = Guard.port(port + SECOND_AGENT_PORT_OFFSET);
        int readOnlyAgent = Guard.port(agent + SECOND_AGENT_PORT_OFFSET);
        Path directory = settings.serverDirectory();
        ActRun.Plan plan = ActRun.Plan.of(settings.mc(), System.getProperty("os.name"));
        LinkTrap trap = plan.linux() ? new LinkTrap(settings.out().resolve("stand-in")) : null;
        if (trap != null) {
            trap.install();
        }
        Launcher launcher = new GradleLauncher(settings, TIMEOUTS.start(), trap == null ? null : trap.directory());
        Function<String, ModConfigFile> configs =
                launched -> ModConfigFile.of(settings.clientDirectory(), settings.mc(), launched);
        Scene.Patience patience = new Scene.Patience(TIMEOUTS.join(), ACT_ANSWERS, PATIENCE);
        ActRun run = new ActRun(spec, launcher, () -> mcpServer(settings), settings.out(), settings.pack(), configs,
                client -> new RealDesktop(() -> client.process() == null
                        ? Stream.empty()
                        : client.process().toHandle().descendants()),
                plan.linux() ? new XdotoolHands() : null, trap, plan, ActAnswers.SHORTEST_LOCKOUT_SECONDS, TIMEOUTS,
                patience);
        PairingRun prompts = new PairingRun(spec, launcher, () -> mcpServer(settings), settings.out(),
                settings.pack(), TIMEOUTS, configs, command -> {
                }, patience, settings.mc(), run.checks());
        int packPort = Guard.port(port + PACK_PORT_OFFSET);
        int packAgent = Guard.port(agent + PACK_PORT_OFFSET);
        try {
            try (Transport first = paper(spec, settings, directory.resolve("a"), port, agent,
                    "server-a.log", List.of(), false)) {
                run.run(new DiagnoseRun.Site("act", first, port, agent), settings.out().resolve("server-a.log"),
                        visit -> {
                            try (Transport readOnly = paper(spec, settings, directory.resolve("read-only"),
                                    readOnlyPort, readOnlyAgent, "server-read-only.log",
                                    List.of("accepts-transfers=true"), true)) {
                                visit.accept(new DiagnoseRun.Site("read-only", readOnly, readOnlyPort,
                                        readOnlyAgent));
                            }
                        });
            }
            byte[] pack = Files.readAllBytes(settings.pack());
            try (PackHost host = new PackHost(Map.of(PackHost.ONLY, pack, PackBetweenSteps.NEWER, pack));
                    Transport packed = paper(spec, settings, directory.resolve("pack"), packPort, packAgent,
                            "server-pack.log", List.of("require-resource-pack=true",
                                    "resource-pack=" + host.url(), "enable-command-block=true"), false)) {
                prompts.promptOfTheFirstServer(new PairingRun.Backend("pack", packed, packPort, packAgent, "a"),
                        (mcp, client) -> {
                            if (settings.mc().equals(PackBetweenSteps.VERSION)) {
                                run.checks().run(PackBetweenSteps.CHECK, () -> new PackBetweenSteps(
                                        mcp, "pack", PairingRun.PACKED, packed, host, patience).run());
                            } else {
                                run.checks().skip(PackBetweenSteps.CHECK, "it runs with "
                                        + PackBetweenSteps.VERSION + " only");
                            }
                        });
            }
        } finally {
            summarize(settings, run.checks());
        }
        return run.checks().exitCode();
    }

    private static int launch(Spec spec, Settings settings) throws IOException {
        int port = settings.serverPort();
        int agent = agentPort(spec);
        String system = System.getProperty("os.name");
        StandInData standIn = new StandInData(settings.launching().standIn());
        try (PackHost host = new PackHost(settings.pack());
                Transport server = paper(spec, settings, settings.serverDirectory().resolve("a"), port, agent,
                        "server-a.log", List.of("require-resource-pack=true", "resource-pack=" + host.url(),
                                "accepts-transfers=true"), false)) {
            Supplier<Mcp> packaged = settings.launching().npmPackage() == null
                    ? null : () -> packagedServer(settings);
            LaunchRun run = new LaunchRun(spec,
                    new LaunchRun.Servers(() -> launchingServer(settings), packaged,
                            system.startsWith("Linux") ? () -> serverWithoutDisplay(settings) : null), standIn,
                    new LaunchRun.Site(server, port, agent, host), settings.home(), settings.out(),
                    system.startsWith("Linux") ? new XdotoolHands() : null,
                    system.startsWith("Windows") && !settings.launching().windowsMedium(),
                    minecraftFolder(system), LaunchRun.Limits.USUAL);
            try {
                switch (settings.check()) {
                    case LAUNCH -> run.play();
                    case LAUNCH_ENDS -> run.ends();
                    default -> run.persons();
                }
            } finally {
                summarize(settings, run.checks());
            }
            return run.checks().exitCode();
        }
    }

    private static Path minecraftFolder(String system) {
        Path home = Path.of(System.getProperty("user.home"));
        if (system.startsWith("Windows")) {
            return Path.of(System.getenv("APPDATA"), ".minecraft");
        }
        return system.startsWith("Mac")
                ? home.resolve("Library").resolve("Application Support").resolve("minecraft")
                : home.resolve(".minecraft");
    }

    private static McpClient launchingServer(Settings settings) {
        return McpClient.start(
                List.of(settings.serverJava(), "-jar", settings.mcpJar().toString()),
                settings.home(), settings.out().resolve("mcp.log"), MCP_REPLY, launchingEnvironment(settings));
    }

    private static McpClient serverWithoutDisplay(Settings settings) {
        Map<String, String> environment = new LinkedHashMap<>(launchingEnvironment(settings));
        environment.put("DISPLAY", "");
        environment.put("WAYLAND_DISPLAY", "");
        return McpClient.start(
                List.of(settings.serverJava(), "-jar", settings.mcpJar().toString()),
                settings.home(), settings.out().resolve("mcp-no-display.log"), MCP_REPLY, environment);
    }

    private static McpClient packagedServer(Settings settings) {
        Map<String, String> environment = new LinkedHashMap<>(launchingEnvironment(settings));
        environment.put("VITAMINMCP_SERVER_JAR", settings.mcpJar().toString());
        String npx = System.getProperty("os.name").startsWith("Windows") ? "npx.cmd" : "npx";
        return McpClient.start(
                List.of(npx, "-y", "--package=" + settings.launching().npmPackage(), "vitaminmcp"),
                settings.home(), settings.out().resolve("mcp-npx.log"), MCP_REPLY, environment);
    }

    private static Map<String, String> launchingEnvironment(Settings settings) {
        return Map.of("VITAMINMCP_CLIENT_LAUNCH", "true",
                "VITAMINMCP_CLIENT_LAUNCHER", settings.launching().standIn().toString(),
                "VITAMINMCP_CLIENT_CONTROL", "true",
                "VITAMINMCP_CLIENT_MOD_JARS", settings.launching().modJars().toString(),
                "VITAMINMCP_RUNNER_JAR", settings.launching().runner().toString());
    }

    private static int judged(Settings settings, Judge.Verdict verdict) throws IOException {
        verdict.messages().forEach(System.out::println);
        Files.writeString(settings.out().resolve("judge.json"), Json.write(verdict.report()));
        return verdict.exitCode();
    }

    private static void finish(Settings settings, RunningClient client, Map<String, Object> report)
            throws IOException {
        if (client != null && client.process() != null) {
            report.put("memory", ProcessMemory.of(client.process().toHandle()));
        }
        if (client != null) {
            report.put("mc", settings.mc());
            write(settings, report);
            client.close();
        }
    }

    private static void summarize(Settings settings, Checks checks) throws IOException {
        Map<String, Object> report = new LinkedHashMap<>();
        report.put("mc", settings.mc());
        report.put("checks", checks.results());
        report.put("failed", checks.failed());
        report.put("skipped", checks.skipped());
        report.putAll(checks.notes());
        write(settings, report);
    }

    private static void write(Settings settings, Map<String, Object> report) throws IOException {
        String text = Json.write(report);
        Files.writeString(settings.out().resolve("smoke.json"), text);
        System.out.println("smoke: " + text);
    }

    private static int agentPort(Spec spec) {
        return Guard.port(spec.integer("run", "agentTransport", "mcpPort"));
    }

    private static Mcp mcpServer(Settings settings) {
        return McpClient.start(
                List.of(settings.serverJava(), "-jar", settings.mcpJar().toString()),
                settings.home(), settings.out().resolve("mcp.log"), MCP_REPLY);
    }

    private static Mcp mcpServerWithBots(Settings settings) {
        return McpClient.start(
                List.of(settings.serverJava(), "-jar", settings.mcpJar().toString()),
                settings.home(), settings.out().resolve("mcp-bots.log"), MCP_REPLY,
                Map.of("VITAMINMCP_RUNNER_JAR", settings.botRunner().toString()));
    }

    private static Transport transport(Spec spec, Settings settings) throws IOException {
        if (settings.commands().equals("agent")) {
            String home = System.getenv("VITAMINMCP_HOME");
            Path root = home == null || home.isBlank()
                    ? Path.of(System.getProperty("user.home"), ".vitaminmcp")
                    : Path.of(home);
            return AgentTransport.fromHandshake(root, agentPort(spec));
        }
        ServerDirectory.prepare(settings.serverDirectory(), settings.server(), settings.eula());
        return StdinTransport.start(
                paperCommand(settings, "-Xmx2G"),
                settings.serverDirectory(),
                settings.out().resolve("server.log"),
                BOOT);
    }

    private static Transport paper(Spec spec, Settings settings, Path directory, int port, int agentPort,
            String log, List<String> properties, boolean readOnly) throws IOException {
        ServerDirectory.prepare(directory, "127.0.0.1:" + port, settings.eula(), properties);
        byte[] token = new byte[24];
        new SecureRandom().nextBytes(token);
        ServerDirectory.installAgent(directory, settings.agentJar(), agentPort,
                HexFormat.of().formatHex(token), readOnly);
        if (settings.testPluginJar() != null) {
            ServerDirectory.installPlugin(directory, settings.testPluginJar(), "VitaminMCPTest.jar");
        }
        return StdinTransport.start(
                paperCommand(settings, settings.check() == Settings.Check.ATTACH ? "-Xmx2G" : "-Xmx1G"),
                directory,
                settings.out().resolve(log),
                BOOT,
                Map.of("VITAMINMCP_HOME", settings.home().toString()));
    }

    private static List<String> paperCommand(Settings settings, String heap) {
        return List.of(settings.serverJava(), heap, "-jar", settings.serverJar().toString(), "nogui");
    }
}
