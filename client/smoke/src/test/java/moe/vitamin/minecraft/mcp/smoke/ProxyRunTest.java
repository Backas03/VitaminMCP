package moe.vitamin.minecraft.mcp.smoke;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class ProxyRunTest {

    private static final String REFUSED = "not_paired: no session is confirmed for the game.";

    private enum Wrong {
        HAS_NO_BOTS("botCrossesWithTheCommandOfTheProxy", "Bots are unavailable"),
        KEEPS_THE_BOT_OUT("botCrossesWithTheCommandOfTheProxy", "could not spawn ProxyBot"),
        LEAVES_THE_BOT_WHERE_IT_IS("botCrossesWithTheCommandOfTheProxy", "is still on server a"),
        LOSES_THE_BOT_ON_THE_WAY("botCrossesWithTheCommandOfTheProxy", "is on neither server"),
        SEES_A_BOT_THAT_IS_NOT_THERE("botCrossesWithTheCommandOfTheProxy", "server b does not have it"),
        KEEPS_THE_BOT_AFTERWARDS("botCrossesWithTheCommandOfTheProxy", "did not leave"),
        CLAIMS_THAT_THE_BOT_LEFT("botCrossesWithTheCommandOfTheProxy", "is still on a server"),
        SENDS_WHILE_CONTROL_IS_OFF("controlOffRefusesTheListedCommand", "was meant to fail with control_disabled"),
        SENDS_WHAT_IS_NOT_LISTED("commandThatIsNotListedIsNotSent", "was meant to fail with not_paired"),
        MOVES_THOUGH_IT_REFUSES("commandThatIsNotListedIsNotSent", "the player went to server b"),
        HIDES_THE_LIST("commandThatIsNotListedIsNotSent", "expected 'proxy-commands='"),
        DOES_NOT_NAME_WHAT_IS_LISTED("commandThatIsNotListedIsNotSent", "the listed command 'server a'"),
        CLICKS_UNCONFIRMED("onlyTheListedCommandAloneIsSent", "was meant to fail with not_paired"),
        SENDS_IT_WITH_ANOTHER_STEP("onlyTheListedCommandAloneIsSent", "was meant to fail with not_paired"),
        SAYS_NOTHING_WAS_SENT("commandThatLeadsNowhereSaysItWasSent", "says that nothing was done"),
        CLAIMS_TO_HAVE_ARRIVED("commandThatLeadsNowhereSaysItWasSent", "was meant to fail with not_paired"),
        REFUSES_THE_LISTED_COMMAND("listedCommandLandsOnTheOtherServer", "/server b was refused"),
        ANSWERS_WITHOUT_ARRIVING("listedCommandLandsOnTheOtherServer", "no_client"),
        CONFIRMS_BY_ADDRESS("listedCommandLandsOnTheOtherServer", "expected one of [uuid, uuid_and_address]"),
        ASKS_FOR_THE_LIST_WHEN_CONFIRMED("confirmedSessionTakesAnyCommand", "/list was refused"),
        MOVES_AGAIN_WHEN_ALREADY_THERE("confirmedSessionTakesAnyCommand", "the visit"),
        REJOINS_IN_PLAY("rejoinInPlayChangesNothing", "does not say 'still connected'"),
        LEAVES_FOR_A_REJOIN_IN_PLAY("rejoinInPlayChangesNothing", "the visit"),
        CLAIMS_TO_JOIN_WITHOUT_SERVERS("rejoinWhileBothServersAreDownIsRefused", "had no server to join"),
        REFUSES_FOR_ANOTHER_REASON("rejoinWhileBothServersAreDownIsRefused", "expected not_restarted"),
        KEEPS_THE_PLUGINS("restartedSessionStartsBriefly", "still has the plugins or agentTools"),
        KEEPS_THE_TOOLS("restartedSessionStartsBriefly", "still has the plugins or agentTools"),
        COUNTS_NO_PLUGINS("restartedSessionStartsBriefly", "counts no plugins"),
        SAYS_THE_TOOLS_CHANGED("restartedSessionStartsBriefly", "tools of the same plugin changed"),
        IGNORES_RECENT_LIMIT("waitThatTimesOutBringsNoMoreLinesThanAskedFor", "recentLimit=0 still has"),
        KEEPS_THE_EVENTS("waitThatTimesOutBringsNoMoreLinesThanAskedFor", "recentLimit=0 still has"),
        SENDS_FORTY_LINES_UNASKED("waitThatTimesOutBringsNoMoreLinesThanAskedFor", "has 40 log lines"),
        NEVER_HAS_LINES("waitThatTimesOutBringsNoMoreLinesThanAskedFor", "has 0 log lines"),
        DOES_NOT_SAY_TO_CALL_AGAIN("waitThatTimesOutBringsNoMoreLinesThanAskedFor", "same call"),
        FORGETS_THE_PAIR_WITH_A_NEW_SESSION("rejoinThatTheProxyRefusesSaysWhy", "not_paired"),
        HIDES_THE_PROXYS_MESSAGE("rejoinThatTheProxyRefusesSaysWhy", "does not pass on the proxy's message"),
        TAKES_ITS_OWN_ATTEMPT_FOR_A_KICK("rejoinComesBackAfterTheRestart", "not_restarted"),
        CLAIMS_A_SESSION_AFTER_REJOINING("rejoinComesBackAfterTheRestart", "on a server without a session"),
        DOES_NOT_SAY_WHAT_COMES_NEXT("rejoinComesBackAfterTheRestart", "send the listed command next"),
        REJOINS_AFTER_A_KICK("kickIsNotARestart", "was meant to fail with not_restarted"),
        TAKES_ANOTHER_RESTART_FOR_ITS_OWN("restartOfAnotherServerIsNotThisOnes",
                "was meant to fail with not_restarted"),
        KEEPS_THE_KICKED_PLAYER_OUT("rejoinIntoAnotherSessionIsConfirmedAtOnce", "not_restarted"),
        DOES_NOT_CONFIRM_THE_OTHER_SESSION("rejoinIntoAnotherSessionIsConfirmedAtOnce",
                "expected one of [uuid, uuid_and_address] but got null"),
        NAMES_THE_WRONG_SESSION("rejoinIntoAnotherSessionIsConfirmedAtOnce",
                "the session of rejoin: expected \"a\" but got \"b\""),
        SENDS_ON_THOUGH_CONFIRMED("rejoinIntoAnotherSessionIsConfirmedAtOnce", "says to send a command"),
        REFUSES_A_COMMAND_ON_THE_OTHER_SESSION("rejoinIntoAnotherSessionIsConfirmedAtOnce", "/list was refused");

        private final String check;
        private final String because;

        Wrong(String check, String because) {
            this.check = check;
            this.because = because;
        }
    }

    private static final List<String> TRIP = List.of("listedCommandLandsOnTheOtherServer",
            "confirmedSessionTakesAnyCommand", "rejoinInPlayChangesNothing",
            "rejoinWhileBothServersAreDownIsRefused", "restartedSessionStartsBriefly",
            "waitThatTimesOutBringsNoMoreLinesThanAskedFor", "rejoinThatTheProxyRefusesSaysWhy",
            "rejoinComesBackAfterTheRestart", "listedCommandEndsWhereThePlayerWas", "kickIsNotARestart",
            "restartOfAnotherServerIsNotThisOnes", "rejoinIntoAnotherSessionIsConfirmedAtOnce");

    @TempDir
    Path out;

    private Wrong wrong;
    private FakeClient game;
    private String where = "a";
    private String botOn;
    private boolean launchedWithABot;
    private int clock;
    private int disconnected;
    private int attempted;
    private int busy;
    private final Map<String, Integer> up = new LinkedHashMap<>();
    private final Map<String, FakeTransport> transports = new LinkedHashMap<>();
    private final Map<String, Integer> starts = new LinkedHashMap<>();
    private final List<Map<String, Object>> opened = new ArrayList<>();
    private final List<String> sent = new ArrayList<>();
    private final List<String> openedForBots = new ArrayList<>();
    private final List<List<String>> scenarios = new ArrayList<>();
    private int closed;

    @AfterEach
    void stop() {
        if (game != null) {
            game.close();
        }
    }

    private boolean is(Wrong other) {
        return wrong == other;
    }

    private ModConfigFile config(String run) {
        return new ModConfigFile(out.resolve(run).resolve("config").resolve(ModConfigFile.NAME));
    }

    private Properties written() {
        Properties properties = new Properties();
        Path file = config(ProxyRun.RUN).file();
        if (Files.exists(file)) {
            try (var in = Files.newBufferedReader(file)) {
                properties.load(in);
            } catch (IOException e) {
                throw new AssertionError(e);
            }
        }
        return properties;
    }

    private boolean control() {
        return "true".equals(written().getProperty("control"));
    }

    private List<String> listed() {
        String commands = written().getProperty("proxy-commands", "");
        return commands.isEmpty() ? List.of() : List.of(commands.split(","));
    }

    private RunningClient launch(Launch launch) {
        try {
            assertEquals("127.0.0.1:25577", launch.server());
            launchedWithABot = botOn != null;
            game = new FakeClient(number -> Screens.titleScreen());
            game.control = this::control;
            return game.running();
        } catch (IOException e) {
            throw new AssertionError(e);
        }
    }

    private Transport start(String name) {
        FakeTransport transport = new FakeTransport() {
            @Override
            public void close() {
                up.remove(name);
                if (name.equals(where)) {
                    disconnect();
                }
            }
        };
        transport.reaches = condition -> condition.contains(ProxyRun.BOT) ? name.equals(botOn)
                : !condition.contains(ProxyRun.PLAYER) || name.equals(where);
        transport.onCommand = command -> {
            if (command.equals("kick " + ProxyRun.PLAYER)) {
                disconnect();
            }
        };
        up.put(name, ++clock);
        starts.merge(name, 1, Integer::sum);
        transports.put(name, transport);
        return transport;
    }

    private void disconnect() {
        where = null;
        game.phase = "disconnected";
        disconnected = ++clock;
    }

    private void move(String server) {
        where = server;
        game.phase = "play";
        game.visit++;
    }

    private static Mcp.Reply refusal(String text) {
        return new Mcp.Reply(true, text, List.of());
    }

    private Mcp.Reply acted(String session, String pairedBy) {
        return FakeMcp.text(Map.of("client", game.instanceId, "session", session, "pairedBy", pairedBy));
    }

    private Mcp.Reply act(Map<String, Object> arguments) {
        List<Map<String, Object>> steps =
                Json.array(arguments.get("steps")).stream().map(Json::object).toList();
        String action = (String) steps.getFirst().get("action");
        if (action.equals("rejoin")) {
            return rejoin();
        }
        String session = (String) arguments.get("session");
        if (session.equals(where) && isOpen(session)) {
            return onTheSessionsServer(session, steps.getFirst());
        }
        if (!control() && !is(Wrong.SENDS_WHILE_CONTROL_IS_OFF)) {
            return refusal("control_disabled: the person has to write control=true in " + ModConfigFile.NAME);
        }
        if (action.equals("click_at")) {
            assertTrue(Files.isRegularFile(Path.of((String) steps.getFirst().get("picture"))));
            return is(Wrong.CLICKS_UNCONFIRMED) ? acted("b", "uuid") : refusal(REFUSED);
        }
        if (!action.equals("command") || steps.size() > 1 && !is(Wrong.SENDS_IT_WITH_ANOTHER_STEP)) {
            return refusal(REFUSED);
        }
        return proxied(((String) steps.getFirst().get("command")).substring(1));
    }

    private boolean isOpen(String session) {
        return opened.stream().anyMatch(call -> session.equals(call.get("session")));
    }

    private Mcp.Reply onTheSessionsServer(String session, Map<String, Object> step) {
        String command = ((String) step.get("command")).substring(1);
        if (is(Wrong.ASKS_FOR_THE_LIST_WHEN_CONFIRMED) && !listed().contains(command)
                || is(Wrong.REFUSES_A_COMMAND_ON_THE_OTHER_SESSION) && session.equals("a")) {
            return refusal(REFUSED);
        }
        if (is(Wrong.MOVES_AGAIN_WHEN_ALREADY_THERE)) {
            game.visit++;
        }
        sent.add(command);
        return acted(session, "uuid");
    }

    private Mcp.Reply proxied(String command) {
        if (!listed().contains(command) && !is(Wrong.SENDS_WHAT_IS_NOT_LISTED)) {
            if (is(Wrong.MOVES_THOUGH_IT_REFUSES)) {
                move("b");
            }
            String said = REFUSED + " Listed: " + (is(Wrong.DOES_NOT_NAME_WHAT_IS_LISTED) ? "some" : listed());
            return refusal(is(Wrong.HIDES_THE_LIST) ? said
                    : said + ". Only the person adds one, in proxy-commands= of config/" + ModConfigFile.NAME);
        }
        sent.add(command);
        if (command.equals(ProxyRun.NOWHERE)) {
            return is(Wrong.CLAIMS_TO_HAVE_ARRIVED) ? acted("b", "uuid")
                    : refusal(is(Wrong.SAYS_NOTHING_WAS_SENT) ? REFUSED + " Nothing was sent."
                            : "not_paired: the command was sent, but the game is still not on session 'b'.");
        }
        if (is(Wrong.REFUSES_THE_LISTED_COMMAND)) {
            return refusal(REFUSED);
        }
        if (!is(Wrong.ANSWERS_WITHOUT_ARRIVING)) {
            move("b");
        }
        return acted("b", is(Wrong.CONFIRMS_BY_ADDRESS) ? "address" : "uuid");
    }

    private Mcp.Reply rejoin() {
        if (game.phase.equals("play")) {
            if (is(Wrong.LEAVES_FOR_A_REJOIN_IN_PLAY)) {
                game.visit++;
            }
            return is(Wrong.REJOINS_IN_PLAY) ? joined()
                    : refusal("bad_request: the game is still connected to its server.");
        }
        if (busy++ % 2 == 0) {
            return refusal("busy: the last attempt is less than 5 seconds ago. Wait 3 seconds.");
        }
        if (!up.containsKey("b")) {
            return is(Wrong.CLAIMS_TO_JOIN_WITHOUT_SERVERS) ? joined()
                    : refusal(is(Wrong.REFUSES_FOR_ANOTHER_REASON) ? "not_paired: no session is known."
                            : "not_restarted: the agent of session 'b' did not answer.");
        }
        if (is(Wrong.FORGETS_THE_PAIR_WITH_A_NEW_SESSION)) {
            return refusal("not_paired: the game was never paired with session 'b'.");
        }
        int measure = is(Wrong.TAKES_ITS_OWN_ATTEMPT_FOR_A_KICK) ? Math.max(disconnected, attempted) : disconnected;
        boolean otherRestarted = up.getOrDefault("a", 0) > measure;
        if (is(Wrong.KEEPS_THE_KICKED_PLAYER_OUT) && isOpen("a")
                || up.get("b") < measure && !is(Wrong.REJOINS_AFTER_A_KICK)
                && !(is(Wrong.TAKES_ANOTHER_RESTART_FOR_ITS_OWN) && otherRestarted)) {
            return refusal("not_restarted: the server has not restarted since the game was disconnected.");
        }
        attempted = ++clock;
        if (!up.containsKey("a")) {
            Map<String, Object> answer = joining(false, "disconnected");
            answer.put("reason", is(Wrong.HIDES_THE_PROXYS_MESSAGE) ? null : "Unable to connect you to a.");
            return FakeMcp.text(answer);
        }
        move("a");
        return joined();
    }

    private Mcp.Reply joined() {
        Map<String, Object> answer = joining(true, "play");
        if (is(Wrong.CLAIMS_A_SESSION_AFTER_REJOINING)) {
            answer.put("pairedBy", "address");
        }
        boolean confirmed = isOpen("a") && !is(Wrong.DOES_NOT_CONFIRM_THE_OTHER_SESSION);
        if (confirmed) {
            answer.put("session", is(Wrong.NAMES_THE_WRONG_SESSION) ? "b" : "a");
            answer.put("pairedBy", "uuid");
        }
        if (!confirmed || is(Wrong.SENDS_ON_THOUGH_CONFIRMED)) {
            answer.put("note", is(Wrong.DOES_NOT_SAY_WHAT_COMES_NEXT) ? "Done."
                    : "Send the listed command to reach the server of the session.");
        }
        return FakeMcp.text(answer);
    }

    private Map<String, Object> joining(boolean joined, String phase) {
        Map<String, Object> answer = new LinkedHashMap<>();
        answer.put("joined", joined);
        answer.put("waitedMillis", 1200);
        answer.put("phase", phase);
        answer.put("client", game.instanceId);
        answer.put("session", null);
        answer.put("pairedBy", null);
        return answer;
    }

    private Map<String, Object> started(Map<String, Object> arguments) {
        opened.add(arguments);
        boolean brief = Boolean.TRUE.equals(arguments.get("brief"));
        Map<String, Object> server = new LinkedHashMap<>(Map.of("version", "1.21.8"));
        if (!brief || is(Wrong.KEEPS_THE_PLUGINS)) {
            server.put("plugins", List.of(Map.of("name", "VitaminMCP")));
        }
        Map<String, Object> answer = new LinkedHashMap<>(Map.of("server", server, "sessions", List.of()));
        if (!brief || is(Wrong.KEEPS_THE_TOOLS)) {
            answer.put("agentTools", List.of(Map.of("name", "wait_for")));
        }
        if (brief) {
            server.put("pluginCount", is(Wrong.COUNTS_NO_PLUGINS) ? 0 : 1);
            answer.put("note", "Left out: the plugins and agentTools.");
            if (is(Wrong.SAYS_THE_TOOLS_CHANGED)) {
                answer.put("agentToolsChanged", true);
            }
        }
        return answer;
    }

    private Mcp.Reply waited(Map<String, Object> arguments) {
        assertEquals("b", arguments.get("session"));
        int asked = arguments.get("recentLimit") instanceof Number limit ? limit.intValue() : 10;
        int logs = is(Wrong.SENDS_FORTY_LINES_UNASKED) && !arguments.containsKey("recentLimit") ? 40
                : is(Wrong.IGNORES_RECENT_LIMIT) ? 10
                : is(Wrong.NEVER_HAS_LINES) ? 0 : asked;
        int events = is(Wrong.KEEPS_THE_EVENTS) ? 10 : Math.min(asked, 3);
        Map<String, Object> answer = new LinkedHashMap<>(Map.of("matched", false,
                "recentLogs", Collections.nCopies(logs, Map.of("message", "line")),
                "recentEvents", Collections.nCopies(events, Map.of("type", "event"))));
        if (!is(Wrong.DOES_NOT_SAY_TO_CALL_AGAIN)) {
            answer.put("note", "Make the same call again to go on waiting.");
        }
        return FakeMcp.text(answer);
    }

    private FakeMcp.Seen seen(String session) {
        if (session != null && !session.equals(where)) {
            return null;
        }
        return new FakeMcp.Seen(game.instanceId, session == null ? "explicit" : "uuid", game.phase,
                Screens.normal(transports.get(where).shown));
    }

    private Mcp connect() {
        FakeMcp mcp = new FakeMcp(out.resolve("home/shots"), this::seen);
        mcp.act = this::act;
        mcp.starts = this::started;
        mcp.waits = this::waited;
        return mcp;
    }

    private Mcp connectWithBots() {
        FakeMcp mcp = new FakeMcp(out.resolve("home/shots"), session -> null);
        mcp.onClose = () -> closed++;
        mcp.starts = arguments -> {
            assertEquals(25577, arguments.get("port"));
            openedForBots.add((String) arguments.get("session"));
            return Map.of();
        };
        mcp.scenarios = this::scenario;
        mcp.waits = this::botAwaited;
        return mcp;
    }

    private Mcp.Reply scenario(Map<String, Object> arguments) {
        assertEquals("a", arguments.get("session"));
        List<Map<String, Object>> steps =
                Json.array(Json.parse((String) arguments.get("scenario"))).stream().map(Json::object).toList();
        for (Map<String, Object> step : steps) {
            assertEquals(ProxyRun.BOT, step.get("bot"));
            String failure = botDoes(step);
            if (failure != null) {
                return FakeMcp.text(Map.of("passed", false, "summary", failure));
            }
        }
        scenarios.add(steps.stream().map(step -> (String) step.get("action")).toList());
        return FakeMcp.text(Map.of("passed", true, "summary", "scenario passed"));
    }

    private String botDoes(Map<String, Object> step) {
        switch ((String) step.get("action")) {
            case "spawn" -> {
                if (is(Wrong.HAS_NO_BOTS)) {
                    return "Bots are unavailable in this session";
                }
                if (is(Wrong.KEEPS_THE_BOT_OUT)) {
                    return "could not spawn " + ProxyRun.BOT + ": it did not join within 30000ms";
                }
                botOn = "a";
            }
            case "command" -> {
                assertEquals("server b", step.get("command"));
                botOn = is(Wrong.LEAVES_THE_BOT_WHERE_IT_IS) || is(Wrong.SEES_A_BOT_THAT_IS_NOT_THERE) ? "a"
                        : is(Wrong.LOSES_THE_BOT_ON_THE_WAY) ? null : "b";
            }
            case "despawn" -> {
                if (!is(Wrong.KEEPS_THE_BOT_AFTERWARDS) && !is(Wrong.CLAIMS_THAT_THE_BOT_LEFT)) {
                    botOn = null;
                }
            }
            default -> throw new AssertionError(step.toString());
        }
        return null;
    }

    private Mcp.Reply botAwaited(Map<String, Object> arguments) {
        assertEquals("b", arguments.get("session"));
        assertEquals(ProxyRun.BOT, arguments.get("name"));
        boolean there = "b".equals(botOn);
        boolean matched = switch ((String) arguments.get("condition")) {
            case "player_online" -> there || is(Wrong.SEES_A_BOT_THAT_IS_NOT_THERE);
            case "player_offline" -> !there || is(Wrong.CLAIMS_THAT_THE_BOT_LEFT);
            default -> throw new AssertionError(arguments.toString());
        };
        return FakeMcp.text(Map.of("matched", matched));
    }

    private Checks proxy() {
        SmokeRun.Timeouts timeouts =
                new SmokeRun.Timeouts(Duration.ofSeconds(5), Duration.ofSeconds(2), Duration.ofSeconds(2));
        Scene.Patience patience =
                new Scene.Patience(Duration.ofSeconds(2), Duration.ofSeconds(2), Duration.ofSeconds(1));
        PairingRun pairing = new PairingRun(Screens.spec(), this::launch, this::connect, out, Path.of("pack.zip"),
                timeouts, this::config, command -> {
                }, patience, "1.21.8");
        try (ProxyRun.Server first = new ProxyRun.Server("a", 25565, 25595, () -> start("a"));
                ProxyRun.Server second = new ProxyRun.Server("b", 25566, 25596, () -> start("b"))) {
            first.start();
            second.start();
            new ProxyRun(pairing, this::launch, this::connect, this::connectWithBots, Path.of("pack.zip"),
                    this::config, timeouts, patience, first, second, 25577).run();
        } catch (IOException e) {
            throw new AssertionError(e);
        }
        return pairing.checks();
    }

    @Test
    void passesWhenOnlyTheListedCommandAndARestartBringThePlayerBack() {
        Checks checks = proxy();
        assertEquals(List.of(), checks.failed(), checks.results().toString());
        assertEquals(Map.of(), checks.skipped());
        assertEquals(18, checks.results().size(), checks.results().toString());
        assertEquals(List.of("server nowhere", "server b", "server b", "list", "server b", "list"), sent);
        assertEquals(Map.of("a", 3, "b", 3), starts);
        assertTrue(Files.isRegularFile(out.resolve("extra").resolve("proxy-returned.png")));
    }

    @Test
    void sendsABotAcrossAndAwayBeforeTheGameStarts() {
        Checks checks = proxy();
        assertEquals("botCrossesWithTheCommandOfTheProxy", checks.results().keySet().iterator().next());
        assertEquals(List.of("a", "b"), openedForBots);
        assertEquals(List.of(List.of("spawn", "command"), List.of("despawn")), scenarios);
        assertEquals(1, closed);
        assertFalse(launchedWithABot);
    }

    @ParameterizedTest
    @EnumSource(value = Wrong.class, names = {"HAS_NO_BOTS", "LOSES_THE_BOT_ON_THE_WAY", "KEEPS_THE_BOT_AFTERWARDS"})
    void goesOnWithTheGameWhenTheBotFails(Wrong happens) {
        wrong = happens;
        Checks checks = proxy();
        assertEquals(List.of(happens.check), checks.failed(), checks.results().toString());
        assertEquals(Map.of(), checks.skipped());
        assertEquals(18, checks.results().size(), checks.results().toString());
        assertEquals(1, closed);
    }

    @Test
    void opensEverySessionWithThePortOfTheProxy() {
        proxy();
        assertEquals(List.of("b", "b", "a", "b"), opened.stream().map(call -> call.get("session")).toList());
        assertEquals(List.of(25577, 25577, 25577, 25577), opened.stream().map(call -> call.get("port")).toList());
        assertFalse(opened.getFirst().containsKey("brief"));
        assertEquals(true, opened.get(1).get("brief"));
    }

    @ParameterizedTest
    @EnumSource(Wrong.class)
    void failsWhen(Wrong happens) {
        wrong = happens;
        Checks checks = proxy();
        assertEquals(happens.check, checks.failed().isEmpty() ? "nothing" : checks.failed().getFirst(),
                checks.results().toString());
        String said = String.valueOf(checks.results().get(happens.check));
        assertTrue(said.contains(happens.because), said);
        assertEquals(Judge.MISMATCHED, checks.exitCode());
    }

    @Test
    void leavesOutWhatFollowsAFailedStepAndSaysSo() {
        wrong = Wrong.HIDES_THE_PROXYS_MESSAGE;
        Checks checks = proxy();
        assertEquals(List.of("rejoinThatTheProxyRefusesSaysWhy"), checks.failed());
        assertEquals(TRIP.subList(TRIP.indexOf("rejoinComesBackAfterTheRestart"), TRIP.size()),
                List.copyOf(checks.skipped().keySet()));
        assertTrue(checks.skipped().get("kickIsNotARestart").toString()
                .contains("rejoinThatTheProxyRefusesSaysWhy"), checks.skipped().toString());
    }
}
