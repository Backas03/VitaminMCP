package moe.vitamin.minecraft.mcp.smoke;

import static moe.vitamin.minecraft.mcp.smoke.Checks.require;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import java.util.function.Supplier;

final class ProxyRun {

    interface Starter {
        Transport start() throws IOException;
    }

    static final class Server implements AutoCloseable {

        private final String session;
        private final int gamePort;
        private final int agentPort;
        private final Starter starter;
        private Transport running;

        Server(String session, int gamePort, int agentPort, Starter starter) {
            this.session = session;
            this.gamePort = gamePort;
            this.agentPort = agentPort;
            this.starter = starter;
        }

        void start() throws IOException {
            running = starter.start();
        }

        void stop() {
            if (running != null) {
                running.close();
                running = null;
            }
        }

        private PairingRun.Backend backend() {
            require(running != null, "server " + session + " is not running");
            return new PairingRun.Backend(session, running, gamePort, agentPort, session);
        }

        @Override
        public void close() {
            stop();
        }
    }

    static final String RUN = "proxy";
    static final String PLAYER = "ProxyMover";
    static final String BOT = "ProxyBot";
    static final String NOWHERE = "server nowhere";
    static final int MOST_LINES_UNASKED = 10;
    static final int WAIT_MILLIS = 1_000;
    static final int BOT_WITHIN_MILLIS = 30_000;

    private static final Duration ARRIVES_WITHIN = Duration.ofSeconds(2);
    private static final List<String> CONFIRMED = List.of("uuid", "uuid_and_address");

    private final PairingRun pairing;
    private final Launcher launcher;
    private final Supplier<Mcp> servers;
    private final Supplier<Mcp> serversWithBots;
    private final Path pack;
    private final Function<String, ModConfigFile> configs;
    private final SmokeRun.Timeouts timeouts;
    private final Scene.Patience patience;
    private final Checks checks;
    private final Server first;
    private final Server second;
    private final int proxyPort;
    private final String listed;
    private Map<String, Object> firstAnswer = Map.of();

    ProxyRun(PairingRun pairing, Launcher launcher, Supplier<Mcp> servers, Supplier<Mcp> serversWithBots,
            Path pack, Function<String, ModConfigFile> configs, SmokeRun.Timeouts timeouts,
            Scene.Patience patience, Server first, Server second, int proxyPort) {
        this.pairing = pairing;
        this.launcher = launcher;
        this.servers = servers;
        this.serversWithBots = serversWithBots;
        this.pack = pack;
        this.configs = configs;
        this.timeouts = timeouts;
        this.patience = patience;
        this.checks = pairing.checks();
        this.first = first;
        this.second = second;
        this.proxyPort = proxyPort;
        this.listed = "server " + second.session;
    }

    void run() {
        checks.run("botCrossesWithTheCommandOfTheProxy", this::botCrosses);
        checks.run("proxy", () -> {
            try (RunningClient client = launcher.start(new Launch(
                    RUN, PLAYER, "127.0.0.1:" + proxyPort, pack, null));
                    Mcp mcp = servers.get()) {
                arrive(first, client);
                firstAnswer = open(mcp, second, false);
                refusals(mcp, client);
                Map<String, Checks.Body> trip = new LinkedHashMap<>();
                trip.put("listedCommandLandsOnTheOtherServer", () -> crosses(mcp, client, "proxy-arrived"));
                trip.put("confirmedSessionTakesAnyCommand", () -> takesAnyCommand(mcp, client));
                trip.put("rejoinInPlayChangesNothing", () -> rejoinInPlay(mcp, client));
                trip.put("rejoinWhileBothServersAreDownIsRefused", () -> rejoinWithoutServers(mcp, client));
                trip.put("restartedSessionStartsBriefly", () -> startsBriefly(mcp));
                trip.put("waitThatTimesOutBringsNoMoreLinesThanAskedFor", () -> waitsWithoutLines(mcp));
                trip.put("rejoinThatTheProxyRefusesSaysWhy", () -> rejoinRefusedByTheProxy(mcp, client));
                trip.put("rejoinComesBackAfterTheRestart", () -> rejoinAfterTheRestart(mcp, client));
                trip.put("listedCommandEndsWhereThePlayerWas", () -> crosses(mcp, client, "proxy-returned"));
                trip.put("kickIsNotARestart", () -> kicked(mcp, client));
                trip.put("restartOfAnotherServerIsNotThisOnes", () -> otherServerRestarted(mcp, client));
                trip.put("rejoinIntoAnotherSessionIsConfirmedAtOnce", () -> rejoinIntoAnotherSession(mcp, client));
                inOrder(trip);
            }
        });
    }

    private void botCrosses() {
        try (Mcp mcp = serversWithBots.get()) {
            open(mcp, first, true);
            open(mcp, second, true);
            scenario(mcp, Map.of("action", "spawn", "bot", BOT),
                    Map.of("action", "command", "bot", BOT, "command", listed));
            Map<String, Object> arrival = waited(mcp, "player_online", BOT, BOT_WITHIN_MILLIS, Map.of());
            require(Boolean.TRUE.equals(arrival.get("matched")), "after '" + listed + "' " + BOT
                    + (isOn(first, BOT) ? " is still on server " + first.session : " is on neither server")
                    + ": " + Json.write(arrival));
            require(isOn(second, BOT), "wait_for found " + BOT + ", but server " + second.session
                    + " does not have it");
            scenario(mcp, Map.of("action", "despawn", "bot", BOT));
            Map<String, Object> departure = waited(mcp, "player_offline", BOT, BOT_WITHIN_MILLIS, Map.of());
            require(Boolean.TRUE.equals(departure.get("matched")),
                    BOT + " did not leave: " + Json.write(departure));
            require(!isOn(first, BOT) && !isOn(second, BOT), BOT + " is still on a server after it left");
        }
    }

    @SafeVarargs
    @SuppressWarnings("varargs")
    private final void scenario(Mcp mcp, Map<String, Object>... steps) {
        Map<String, Object> answer = new Inspector(mcp, first.session).scenario(List.of(steps));
        require(Boolean.TRUE.equals(answer.get("passed")), "the scenario of the bot: " + Json.write(answer));
    }

    private void inOrder(Map<String, Checks.Body> steps) {
        String[] failed = {null};
        steps.forEach((name, body) -> {
            if (failed[0] != null) {
                checks.skip(name, "it goes on from " + failed[0] + ", which failed");
            } else if (!checks.run(name, body)) {
                failed[0] = name;
            }
        });
    }

    private void refusals(Mcp mcp, RunningClient client) {
        Map<String, Object> cross = ActCalls.command("/" + listed);
        checks.run("controlOffRefusesTheListedCommand", () -> {
            configs.apply(RUN).apply(false, List.of(listed), client, patience);
            refused(mcp, ActAnswers.CONTROL_DISABLED, ActAnswers.CONTROL_REASON, cross);
            stays();
        });
        checks.run("commandThatIsNotListedIsNotSent", () -> {
            String other = "server " + first.session;
            allow(client, other);
            String said = refused(mcp, ActAnswers.NOT_PAIRED, ModConfigFile.PROXY_COMMANDS, cross);
            require(said.contains(ModConfigFile.NAME) && said.contains(other),
                    "the refusal does not name the file and the listed command '" + other + "': " + said);
            stays();
        });
        checks.run("onlyTheListedCommandAloneIsSent", () -> {
            allow(client, listed, NOWHERE);
            refused(mcp, ActAnswers.NOT_PAIRED, "", ActCalls.clickAt(10, 10, picture(mcp, client)));
            refused(mcp, ActAnswers.NOT_PAIRED, "", ActCalls.jump());
            refused(mcp, ActAnswers.NOT_PAIRED, "", cross, ActCalls.waitTicks(1));
            stays();
        });
        checks.run("commandThatLeadsNowhereSaysItWasSent", () -> {
            allow(client, listed, NOWHERE);
            String said = refused(mcp, ActAnswers.NOT_PAIRED, ActAnswers.WAS_SENT,
                    ActCalls.command("/" + NOWHERE));
            require(!said.toLowerCase(Locale.ROOT).contains("nothing was"),
                    "the refusal says that nothing was done: " + said);
            stays();
        });
    }

    private void crosses(Mcp mcp, RunningClient client, String picture) throws IOException {
        allow(client, listed, NOWHERE);
        taken(mcp, client, second, "/" + listed);
        pairing.entered(mcp, second.backend(), client, PLAYER);
        pairing.paired(mcp, second.backend(), client, "uuid", "play", picture);
    }

    private void takesAnyCommand(Mcp mcp, RunningClient client) throws IOException {
        long before = PairingRun.visit(client);
        taken(mcp, client, second, "/" + listed);
        taken(mcp, client, second, "/list");
        pairing.paired(mcp, second.backend(), client, "uuid", "play", null);
        sameVisit(client, before);
    }

    private void rejoinInPlay(Mcp mcp, RunningClient client) throws IOException {
        long before = PairingRun.visit(client);
        String said = rejoin(mcp).text();
        require(said.toLowerCase(Locale.ROOT).contains(ActAnswers.STILL_CONNECTED),
                "rejoin in play does not say '" + ActAnswers.STILL_CONNECTED + "': " + said);
        pairing.paired(mcp, second.backend(), client, "uuid", "play", null);
        sameVisit(client, before);
    }

    private void rejoinWithoutServers(Mcp mcp, RunningClient client) {
        first.stop();
        second.stop();
        awaitDisconnected(client);
        Mcp.Reply reply = rejoin(mcp);
        if (reply.error()) {
            ActAnswers.refused(reply, ActAnswers.NOT_RESTARTED, "");
        } else {
            turnedAway(reply);
        }
        requireDisconnected(client);
    }

    private void startsBriefly(Mcp mcp) throws IOException {
        second.start();
        Map<String, Object> brief = open(mcp, second, true);
        Map<String, Object> before = Json.object(firstAnswer.get("server"));
        require(before.get("plugins") instanceof List<?> plugins && !plugins.isEmpty()
                        && firstAnswer.get("agentTools") != null,
                "session_start without 'brief' left out the plugins or agentTools: " + firstAnswer.keySet());
        Map<String, Object> server = Json.object(brief.get("server"));
        require(!server.containsKey("plugins") && !brief.containsKey("agentTools"),
                "session_start with brief=true still has the plugins or agentTools: " + brief.keySet()
                        + ", server: " + server.keySet());
        require(server.get("pluginCount") instanceof Number count && count.intValue() > 0,
                "session_start with brief=true counts no plugins: " + server.get("pluginCount"));
        require(brief.get("clients") != null && brief.get("sessions") != null,
                "session_start with brief=true lost the clients or the sessions: " + brief.keySet());
        require(brief.get("note") instanceof String note && note.contains("agentTools"),
                "session_start with brief=true does not say what it left out: " + brief.get("note"));
        require(!Boolean.TRUE.equals(brief.get("agentToolsChanged")),
                "session_start says that the tools of the same plugin changed over the restart");
    }

    private void waitsWithoutLines(Mcp mcp) {
        Map<String, Object> none = timedOut(mcp, Map.of("recentLimit", 0));
        require(lines(none, "recentEvents") == 0 && lines(none, "recentLogs") == 0,
                "wait_for with recentLimit=0 still has events or log lines: " + Json.write(none));
        require(String.valueOf(none.get("note")).contains("same call again"),
                "wait_for does not say that the same call goes on waiting: " + none.get("note"));
        Map<String, Object> unasked = timedOut(mcp, Map.of());
        int logs = lines(unasked, "recentLogs");
        require(logs > 0 && logs <= MOST_LINES_UNASKED && lines(unasked, "recentEvents") <= MOST_LINES_UNASKED,
                "wait_for without recentLimit has " + logs + " log lines and " + lines(unasked, "recentEvents")
                        + " events, expected 1 to " + MOST_LINES_UNASKED + " lines and at most as many events");
    }

    private Map<String, Object> timedOut(Mcp mcp, Map<String, Object> more) {
        Map<String, Object> answer = waited(mcp, "player_online", PLAYER, WAIT_MILLIS, more);
        require(Boolean.FALSE.equals(answer.get("matched")),
                "wait_for found a player who cannot be there: " + Json.write(answer));
        return answer;
    }

    private Map<String, Object> waited(Mcp mcp, String condition, String player, int millis,
            Map<String, Object> more) {
        Map<String, Object> arguments = new LinkedHashMap<>(Map.of("session", second.session,
                "condition", condition, "name", player, "timeoutMillis", millis));
        arguments.putAll(more);
        Mcp.Reply reply = mcp.call("wait_for", arguments);
        require(!reply.error(), "wait_for " + arguments + " failed: " + reply.text());
        return Json.object(Json.parse(reply.text()));
    }

    private static int lines(Map<String, Object> answer, String field) {
        return Json.array(answer.get(field)).size();
    }

    private void rejoinRefusedByTheProxy(Mcp mcp, RunningClient client) {
        Mcp.Reply reply = rejoin(mcp);
        require(!reply.error(), "rejoin was refused though the server of the session has restarted: " + reply.text());
        turnedAway(reply);
        requireDisconnected(client);
    }

    private static void turnedAway(Mcp.Reply reply) {
        Map<String, Object> answer = Json.object(Json.parse(reply.text()));
        require(Boolean.FALSE.equals(answer.get("joined")),
                "rejoin says it joined though the proxy had no server to join: " + reply.text());
        require(answer.get("reason") instanceof String reason && !reason.isBlank(),
                "rejoin does not pass on the proxy's message: " + reply.text());
    }

    private void rejoinAfterTheRestart(Mcp mcp, RunningClient client) throws IOException {
        first.start();
        Map<String, Object> answer = joined(mcp);
        Scene.requireEqual("the 'pairedBy' of rejoin on a server without a session", null, answer.get("pairedBy"));
        require(saysToSendACommand(answer),
                "rejoin does not say to send the listed command next: " + Json.write(answer));
        arrive(first, client);
    }

    private Map<String, Object> joined(Mcp mcp) {
        Mcp.Reply reply = rejoin(mcp);
        require(!reply.error(), "rejoin failed after both servers had restarted: " + reply.text());
        Map<String, Object> answer = Json.object(Json.parse(reply.text()));
        Scene.requireEqual("the 'joined' of rejoin", true, answer.get("joined"));
        Scene.requireEqual("the 'phase' of rejoin", "play", answer.get("phase"));
        require(answer.get("waitedMillis") instanceof Number, "rejoin does not say how long it took: " + reply.text());
        return answer;
    }

    private static boolean saysToSendACommand(Map<String, Object> answer) {
        return String.valueOf(answer.get("note")).contains("command");
    }

    private void kicked(Mcp mcp, RunningClient client) {
        first.stop();
        second.backend().transport().run(List.of("kick " + PLAYER));
        awaitDisconnected(client);
        notRestarted(mcp, client);
    }

    private void otherServerRestarted(Mcp mcp, RunningClient client) throws IOException {
        first.start();
        open(mcp, first, true);
        notRestarted(mcp, client);
        require(!isOn(first, PLAYER), "the kicked player is on server " + first.session + " again");
    }

    private void rejoinIntoAnotherSession(Mcp mcp, RunningClient client) throws IOException {
        second.stop();
        second.start();
        open(mcp, second, true);
        Map<String, Object> answer = joined(mcp);
        confirmed("rejoin", client, first, answer);
        require(!saysToSendACommand(answer),
                "rejoin says to send a command though it names the session: " + Json.write(answer));
        arrive(first, client);
        taken(mcp, client, first, "/list");
    }

    private void notRestarted(Mcp mcp, RunningClient client) {
        ActAnswers.refused(rejoin(mcp), ActAnswers.NOT_RESTARTED, "");
        requireDisconnected(client);
    }

    private void arrive(Server server, RunningClient client) {
        SmokeRun game = pairing.game(server.backend(), client);
        game.join(PLAYER);
        pairing.show(server.backend(), PLAYER, game);
    }

    private Map<String, Object> open(Mcp mcp, Server server, boolean brief) {
        return Sessions.open(mcp, server.session, server.agentPort,
                brief ? Map.of("port", proxyPort, "brief", true) : Map.of("port", proxyPort));
    }

    private void allow(RunningClient client, String... commands) {
        configs.apply(RUN).apply(false, client, patience);
        configs.apply(RUN).apply(true, List.of(commands), client, patience);
    }

    private static String picture(Mcp mcp, RunningClient client) {
        Mcp.Reply reply = mcp.call("client_inspect", Map.of("client", client.instanceId(), "what", "screenshot",
                "timeoutMillis", ClientControl.SCREENSHOT_TIMEOUT_MILLIS));
        require(!reply.error(), "client_inspect of the client by name failed: " + reply.text());
        return String.valueOf(Json.object(Json.parse(reply.text())).get("file"));
    }

    private static Mcp.Reply act(Mcp mcp, Server server, List<Map<String, Object>> actions) {
        return mcp.call(ActCalls.TOOL, ActCalls.arguments(server.session, actions));
    }

    @SafeVarargs
    @SuppressWarnings("varargs")
    private final String refused(Mcp mcp, String code, String reason, Map<String, Object>... actions) {
        Mcp.Reply reply = act(mcp, second, List.of(actions));
        ActAnswers.refused(reply, code, reason);
        return reply.text();
    }

    private static void taken(Mcp mcp, RunningClient client, Server server, String command) {
        Mcp.Reply reply = act(mcp, server, List.of(ActCalls.command(command)));
        require(!reply.error(), command + " was refused: " + reply.text());
        confirmed(command, client, server, Json.object(Json.parse(reply.text())));
    }

    private static void confirmed(String action, RunningClient client, Server server, Map<String, Object> answer) {
        Scene.requireEqual("the client of " + action, client.instanceId(), answer.get("client"));
        require(CONFIRMED.contains(String.valueOf(answer.get("pairedBy"))),
                "the pairedBy of " + action + ": expected one of " + CONFIRMED + " but got " + answer.get("pairedBy"));
        Scene.requireEqual("the session of " + action, server.session, answer.get("session"));
    }

    private Mcp.Reply rejoin(Mcp mcp) {
        String[] last = {null};
        try {
            return Await.until("rejoin to be taken", patience.answers(), () -> {
                Mcp.Reply reply = act(mcp, second, List.of(ActCalls.rejoin()));
                last[0] = reply.text();
                return reply.error() && reply.text().startsWith(ActAnswers.BUSY) ? null : reply;
            });
        } catch (Await.TimedOut e) {
            throw new SmokeException(e.getMessage() + "; the last answer: " + last[0]);
        }
    }

    private void awaitDisconnected(RunningClient client) {
        Await.until("the game to show the disconnect screen", timeouts.join(), () -> {
            require(client.alive(), "the client process exited");
            return "disconnected".equals(client.control().phase()) ? true : null;
        });
    }

    private static void requireDisconnected(RunningClient client) {
        Scene.requireEqual("the game after rejoin", "disconnected", client.control().phase());
    }

    private static void sameVisit(RunningClient client, long before) {
        Scene.requireEqual("the visit", before, PairingRun.visit(client));
    }

    private void stays() {
        require(!isOn(second, PLAYER),
                "the player went to server " + second.session + " though the action was refused");
        require(isOn(first, PLAYER),
                "the player left server " + first.session + " though the action was refused");
    }

    private static boolean isOn(Server server, String player) {
        return server.backend().transport().reaches("entity @a[name=" + player + "]", ARRIVES_WITHIN);
    }
}
