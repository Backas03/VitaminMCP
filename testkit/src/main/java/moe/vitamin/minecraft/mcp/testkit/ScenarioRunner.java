package moe.vitamin.minecraft.mcp.testkit;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.BooleanSupplier;
import moe.vitamin.minecraft.mcp.bot.core.BotRunner;
import moe.vitamin.minecraft.mcp.bot.spi.ClientMessage;
import moe.vitamin.minecraft.mcp.contract.client.ScreenshotRequest;
import moe.vitamin.minecraft.mcp.contract.client.WaitRequest;

/** Runs a declarative scenario against a server. */
public final class ScenarioRunner {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    /** Long enough for a real condition, short enough that a wedged one fails the run. */
    private static final Duration DEFAULT_WAIT = Duration.ofSeconds(15);

    /** How often a bot is asked again whether the message it is waiting for has arrived. */
    private static final long MESSAGE_POLL_MILLIS = 100;

    /** Long enough for a short walk, but finite so an impossible route names its failure. */
    private static final long DEFAULT_MOVE_TIMEOUT_MILLIS = Duration.ofSeconds(30).toMillis();

    private static final int EVIDENCE_LIMIT = 40;

    private static final String LIMIT_REPEATED_BY_OLDER_PLUGINS = "recentLimit=" + EVIDENCE_LIMIT
            + ", |, recentLimit=" + EVIDENCE_LIMIT + "| \\{recentLimit=" + EVIDENCE_LIMIT + "}";

    public static final String READ_ONLY = "Bot actions are unavailable: this agent is running "
            + "read-only. Only the person who runs the server can let players or scenarios change "
            + "it, with 'read-only: false' in the plugin's config.yml and a restart: ask them, "
            + "and do not change that file for them.";

    public static final String PAIRED = "paired";

    private static final String UNKNOWN_MODE = "Bot actions are unavailable: the agent did not "
            + "say whether it still allows them, so they are refused until it does; ";

    private final BotSource bots;
    private final AgentClient agent;
    private final ClientSteps clients;
    private final String whyReadOnly;
    private final BooleanSupplier cancelled;

    public ScenarioRunner(BotRunner bots, AgentClient agent) {
        this(() -> bots, agent,
                ClientSteps.unavailable("this run has no real client to use"), null);
    }

    public ScenarioRunner(
            BotSource bots, AgentClient agent, ClientSteps clients, String whyReadOnly) {
        this(bots, agent, clients, whyReadOnly, () -> false);
    }

    public ScenarioRunner(BotSource bots, AgentClient agent, ClientSteps clients,
            String whyReadOnly, BooleanSupplier cancelled) {
        this.bots = bots;
        this.agent = agent;
        this.clients = clients;
        this.whyReadOnly = whyReadOnly;
        this.cancelled = cancelled;
    }

    public static String whyReadOnly(JsonNode serverInfo) {
        JsonNode readOnly = serverInfo.path("readOnly");
        if (!readOnly.isBoolean()) {
            return UNKNOWN_MODE + "its server_info has no 'readOnly'.";
        }
        return readOnly.asBoolean() ? READ_ONLY : null;
    }

    public static String whyReadOnly(RuntimeException notAsked) {
        return UNKNOWN_MODE + "asking it failed: " + notAsked.getMessage();
    }

    public ScenarioResult run(String scenarioJson) {
        try {
            return steps(scenarioJson);
        } finally {
            clients.release();
        }
    }

    private ScenarioResult steps(String scenarioJson) {
        JsonNode steps;
        try {
            steps = MAPPER.readTree(scenarioJson);
        } catch (IOException e) {
            return new ScenarioResult(false, List.of(ScenarioResult.StepResult.failed(
                    0, "parse", "the scenario is not valid JSON: " + e.getMessage(), "")));
        }
        if (!steps.isArray()) {
            return new ScenarioResult(false, List.of(ScenarioResult.StepResult.failed(
                    0, "parse", "a scenario is an array of steps", "")));
        }

        if (whyReadOnly != null) {
            refuseUnlessOnlyReading(steps);
        }

        long scenarioStart = currentEventSequence();

        List<ScenarioResult.StepResult> results = new ArrayList<>();
        int index = 0;

        for (JsonNode step : steps) {
            index++;
            String action = step.path("action").asText("");
            if (action.isEmpty()) {
                results.add(ScenarioResult.StepResult.failed(
                        index, "?", "step has no 'action'", step.toString()));
                return new ScenarioResult(false, results);
            }
            if (cancelled.getAsBoolean()) {
                results.add(ScenarioResult.StepResult.failed(
                        index, action, "the scenario was cancelled before this step", ""));
                return new ScenarioResult(false, results);
            }

            // Where the streams stand before this step, so a failure can be shown the window it
            // happened in rather than everything the server has retained.
            Moment before = moment();
            long startedAt = System.currentTimeMillis();

            ScenarioResult.StepResult result;
            try {
                if (before.whyReadOnly() != null && !ONLY_READING.contains(action)) {
                    throw new IllegalStateException(before.whyReadOnly() + " Step " + index
                            + " ('" + action + "') was not run"
                            + (index == 1 ? "." : "; the steps before it were."));
                }
                result = execute(index, action, step, scenarioStart, before);
            } catch (RuntimeException e) {

                result = ScenarioResult.StepResult.failed(
                        index, action, String.valueOf(e.getMessage()), snapshot(before));
            }

            if (!result.passed()) {
                results.add(cancelled.getAsBoolean()
                        ? result : withClientEvidence(result, startedAt));
                return new ScenarioResult(false, results);
            }
            results.add(result);
        }
        return new ScenarioResult(true, results);
    }

    private ScenarioResult.StepResult withClientEvidence(
            ScenarioResult.StepResult failed, long startedAt) {
        String seen;
        try {
            seen = clients.evidence(startedAt);
        } catch (RuntimeException e) {
            return failed;
        }
        if (seen.isEmpty()) {
            return failed;
        }
        return ScenarioResult.StepResult.failed(failed.index(), failed.action(), failed.detail(),
                failed.evidence().isEmpty() ? seen : failed.evidence() + "\n" + seen);
    }

    private static final Set<String> ONLY_READING = Set.of(
            "wait_for", "assert_block", "assert_player", "assert_inventory", "assert_event",
            "screenshot", "client_settled", "client_pack_loaded", "client_screen_open");

    private void refuseUnlessOnlyReading(JsonNode steps) {
        int index = 0;
        for (JsonNode step : steps) {
            index++;
            String action = step.path("action").asText("");
            if (!ONLY_READING.contains(action)) {
                throw new IllegalStateException(whyReadOnly + " Nothing was "
                        + "run: step " + index + " ('" + action + "') is not one of the steps "
                        + "that only read, " + ONLY_READING.stream().sorted().toList() + ".");
            }
        }
    }

    private ScenarioResult.StepResult execute(
            int index, String action, JsonNode step, long scenarioStart, Moment before) {
        if (ClientActions.knows(action) && step.hasNonNull("client")) {
            return onClient(index, action, step, before);
        }
        if (ClientActions.needsClient(action)) {
            throw new IllegalArgumentException("only a real client can do '" + action
                    + "'. Give 'client' instead of 'bot': \"" + PAIRED + "\", or the start of an "
                    + "instanceId.");
        }
        return switch (action) {
            case "spawn" -> {
                String name = required(step, "bot");
                try {

                    BotRunner.BotHandle bot = bots.spawn(
                            bots(),
                            name,
                            step.hasNonNull("clientIp") ? step.get("clientIp").asText() : null,
                            step.path("auth").asText("offline"),
                            step.path("account").asText(null));
                    yield ScenarioResult.StepResult.ok(index, action,
                            bot.playerName() + " joined at " + bot.x() + ", " + bot.y()
                                    + ", " + bot.z());
                } catch (java.io.IOException e) {

                    throw new IllegalStateException(
                            "could not spawn " + name + ": " + e.getMessage(), e);
                }
            }

            case "despawn" -> {
                try {
                    bots().despawn(required(step, "bot"));
                } catch (java.io.IOException e) {
                    throw new IllegalStateException(String.valueOf(e.getMessage()), e);
                }
                yield ScenarioResult.StepResult.ok(index, action, "disconnected");
            }

            case "move_to" -> {
                String mode = step.path("mode").asText("path");
                long timeout = step.has("timeoutMillis")
                        ? step.path("timeoutMillis").asLong()
                        : step.path("timeout").asLong(DEFAULT_MOVE_TIMEOUT_MILLIS);
                act(step, bot -> bot.moveTo(
                        step.path("x").asDouble(), step.path("y").asDouble(),
                        step.path("z").asDouble(), mode, timeout));
                yield ScenarioResult.StepResult.ok(index, action,
                        "arrived using " + mode.toLowerCase(java.util.Locale.ROOT));
            }

            case "break_block" -> {
                String[] outcome = new String[1];
                act(step, bot -> outcome[0] = bot.breakBlock(
                        step.path("x").asInt(), step.path("y").asInt(), step.path("z").asInt()));
                yield ScenarioResult.StepResult.ok(index, action, outcome[0]);
            }

            case "attack_entity" -> {
                String[] hit = new String[1];
                act(step, bot -> hit[0] = bot.attackEntity(
                        step.path("x").asDouble(), step.path("y").asDouble(),
                        step.path("z").asDouble(), step.path("radius").asDouble(2.0),
                        step.path("entityType").asText(null)));
                yield ScenarioResult.StepResult.ok(index, action,
                        "sent to entity " + (hit[0] == null ? "" : hit[0]));
            }

            case "hold_item" -> {
                act(step, bot -> bot.holdItem(step.path("slot").asInt()));
                yield ScenarioResult.StepResult.ok(index, action, "holding hotbar slot "
                        + step.path("slot").asInt());
            }

            case "drop_item" -> {
                String[] outcome = new String[1];
                act(step, bot -> outcome[0] = bot.dropItem(step.hasNonNull("count")
                        ? step.path("count").asInt() : null));
                yield ScenarioResult.StepResult.ok(index, action, outcome[0]);
            }

            case "place_block" -> {
                act(step, bot -> bot.placeBlock(
                        step.path("x").asInt(), step.path("y").asInt(), step.path("z").asInt(),
                        step.path("face").asText("up")));
                yield ScenarioResult.StepResult.ok(index, action, "placed");
            }

            case "jump" -> {
                act(step, BotRunner.BotHandle::jump);
                yield ScenarioResult.StepResult.ok(index, action, "jumped");
            }

            case "sneak", "sprint" -> {
                boolean state = step.path("state").asBoolean(
                        "on".equalsIgnoreCase(step.path("state").asText("on")));
                act(step, bot -> {
                    if ("sneak".equals(action)) bot.sneak(state);
                    else bot.sprint(state);
                });
                yield ScenarioResult.StepResult.ok(index, action, state ? "on" : "off");
            }

            case "look_at" -> {
                act(step, bot -> bot.lookAt(step.path("x").asDouble(), step.path("y").asDouble(),
                        step.path("z").asDouble()));
                yield ScenarioResult.StepResult.ok(index, action, "looking");
            }

            case "assert_reachable" -> {
                long timeout = step.has("timeoutMillis")
                        ? step.path("timeoutMillis").asLong() : 5_000L;
                String botName = step.path("bot").asText("");
                boolean reachable;
                try {
                    reachable = bots().assertReachable(botName, step.path("x").asDouble(),
                            step.path("y").asDouble(), step.path("z").asDouble(), timeout);
                } catch (java.io.IOException e) {
                    throw new IllegalStateException(String.valueOf(e.getMessage()), e);
                }
                boolean expected = step.path("reachable").asBoolean(true);
                yield reachable == expected
                        ? ScenarioResult.StepResult.ok(index, action,
                                reachable ? "reachable" : "not reachable")
                        : ScenarioResult.StepResult.failed(index, action,
                                "expected reachable=" + expected + " but pathfinder returned "
                                        + reachable,
                                // Restating the assertion told a round nothing it did not already
                                // know. What it needed was what 'reachable' means here
                                // (dogfood/JOURNAL.md, 2026-08-23).
                                "This asks whether the bot can WALK there, not whether it is "
                                        + "within arm's reach. A block in mid-air, behind a gap, "
                                        + "or with no standable surface beside it is unreachable "
                                        + "however close it is. For 'can the bot act on this "
                                        + "block', move the bot next to it and try the action.");
            }

            case "command" -> {
                act(step, bot -> bot.command(required(step, "command")));
                yield ScenarioResult.StepResult.ok(index, action, "sent");
            }

            case "chat" -> {
                requireEventCursor(before);
                long[] messageSequence = new long[1];
                act(step, bot -> {
                    messageSequence[0] = bot.inspect().nextMessageSequence();
                    bot.chat(required(step, "message"));
                });
                JsonNode result = awaitChat(required(step, "bot"), step, before);
                if (result.path("matched").asBoolean()) {
                    yield ScenarioResult.StepResult.ok(index, action, "server received player chat");
                }
                List<ClientMessage> received = new ArrayList<>();
                act(step, bot -> received.addAll(bot.inspect().messages().stream()
                        .filter(message -> message.sequence() >= messageSequence[0]).toList()));
                yield ScenarioResult.StepResult.failed(index, action,
                        "chat never reached AsyncChatEvent; check the bot's messages for a refusal",
                        "messages=" + received + " events=" + result.path("recentEvents")
                                + " logs=" + result.path("recentLogs"));
            }

            case "console" -> {
                ObjectNode arguments = AgentClient.arguments();
                arguments.put("command", required(step, "command"));
                JsonNode result = agent.call("command_exec", arguments);
                boolean dispatched = result.path("dispatched").asBoolean();
                yield ScenarioResult.StepResult.ok(index, action,
                        "dispatched=" + dispatched
                                + (dispatched ? "" : " (" + result.path("reason").asText() + ")")
                                + " output=" + result.path("output"));
            }

            case "wait_for" -> {
                JsonNode result = agent.call("wait_for", waitArguments(step));
                yield result.path("matched").asBoolean()
                        ? ScenarioResult.StepResult.ok(index, action,
                                "matched after " + result.path("ticksObserved").asInt() + " ticks")
                        : ScenarioResult.StepResult.failed(index, action,
                                "timed out waiting for " + result.path("condition").asText()
                                        .replaceFirst(LIMIT_REPEATED_BY_OLDER_PLUGINS, ""),
                                "events=" + result.path("recentEvents")
                                        + " logs=" + result.path("recentLogs"));
            }

            case "assert_block" -> {
                ObjectNode arguments = AgentClient.arguments();
                arguments.put("kind", "block");
                arguments.put("world", step.path("world").asText("world"));
                arguments.put("x", step.path("x").asInt());
                arguments.put("y", step.path("y").asInt());
                arguments.put("z", step.path("z").asInt());
                String actual = agent.call("state_query", arguments).path("block").asText();
                String expected = required(step, "material").toUpperCase(java.util.Locale.ROOT);
                yield actual.equals(expected)
                        ? ScenarioResult.StepResult.ok(index, action, expected)
                        : ScenarioResult.StepResult.failed(index, action,
                                "expected " + expected + " but found " + actual, snapshot(before));
            }

            case "assert_player" -> {

                String player = player(step);
                ObjectNode arguments = waitArguments(step);
                arguments.remove("player");
                arguments.put("condition", "player_state");
                arguments.put("name", player);

                JsonNode result = agent.call("wait_for", arguments);
                if (result.path("matched").asBoolean()) {
                    yield ScenarioResult.StepResult.ok(index, action, "as expected");
                }

                ObjectNode query = AgentClient.arguments();
                query.put("kind", "player");
                query.put("target", player);
                JsonNode actual = agent.call("state_query", query);
                yield ScenarioResult.StepResult.failed(index, action,
                        "player state never matched", actual.toString());
            }

            case "use_block" -> {
                act(step, bot -> bot.useBlock(
                        step.path("x").asInt(), step.path("y").asInt(), step.path("z").asInt(),
                        step.path("face").asText(null)));
                yield ScenarioResult.StepResult.ok(index, action, "sent");
            }

            case "use_entity" -> {

                String[] hit = new String[1];
                act(step, bot -> hit[0] = bot.useEntity(
                        step.path("x").asDouble(), step.path("y").asDouble(),
                        step.path("z").asDouble(),
                        step.path("radius").asDouble(2.0),
                        step.path("entityType").asText(null)));
                yield ScenarioResult.StepResult.ok(index, action,
                        hit[0] == null || hit[0].isBlank()
                                ? "sent"
                                : "sent to entity " + hit[0]);
            }

            case "click_slot" -> {
                act(step, bot -> bot.clickSlot(
                        step.path("slot").asInt(), step.path("click").asText("left")));
                yield ScenarioResult.StepResult.ok(index, action, "sent");
            }

            case "close_menu" -> {
                act(step, BotRunner.BotHandle::closeMenu);
                yield ScenarioResult.StepResult.ok(index, action, "sent");
            }

            case "assert_inventory" -> {
                ObjectNode query = AgentClient.arguments();
                query.put("kind", "inventory");
                query.put("target", player(step));
                query.put("which", step.path("which").asText("menu"));
                JsonNode actual = agent.call("state_query", query);

                yield checkInventory(index, action, step, actual);
            }

            // Waits rather than checking once. A plugin that answers from an async task — a
            // leaderboard, a lookup, anything database-backed — replies a beat after the command,
            // and a bare assert here failed on all of them while reporting "nothing said to X",
            // which reads as "it never replied" rather than "not yet" (dogfood/JOURNAL.md,
            // 2026-08-23). `wait_for` cannot cover this: a message to a client is not something
            // the server-side agent can see.
            case "assert_message" -> {

                String bot = required(step, "bot");
                String wanted = required(step, "contains");
                long timeout = step.has("timeoutMillis")
                        ? step.path("timeoutMillis").asLong()
                        : DEFAULT_WAIT.toMillis();

                List<ClientMessage> received = List.of();
                long deadline = System.nanoTime()
                        + java.util.concurrent.TimeUnit.MILLISECONDS.toNanos(timeout);
                try {
                    do {
                        received = new BotRunner.BotHandle(bots(), bot, 0, 0, 0).inspect()
                                .messages();
                        if (received.stream()
                                .anyMatch(message -> message.text().contains(wanted))) {
                            yield ScenarioResult.StepResult.ok(index, action, "said to " + bot);
                        }
                        Thread.sleep(MESSAGE_POLL_MILLIS);
                    } while (System.nanoTime() < deadline);
                } catch (java.io.IOException e) {
                    throw new IllegalStateException(String.valueOf(e.getMessage()), e);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }

                yield ScenarioResult.StepResult.failed(index, action,
                        "nothing said to " + bot + " contained '" + wanted + "' within "
                                + timeout + "ms",
                        String.join(" | ", received.stream().map(ClientMessage::text).toList()));
            }

            case "assert_event" -> {
                ObjectNode arguments = waitArguments(step);
                arguments.put("condition", "event");
                if (!arguments.has("sinceSequence")) {
                    arguments.put("sinceSequence", scenarioStart);
                }
                JsonNode result = agent.call("wait_for", arguments);
                yield result.path("matched").asBoolean()
                        ? ScenarioResult.StepResult.ok(index, action, "seen")
                        : ScenarioResult.StepResult.failed(index, action,
                                "no " + step.path("eventType").asText() + " was recorded",
                                "events=" + result.path("recentEvents"));
            }

            case "screenshot" -> {
                String annotate = step.path("annotate").asText(ScreenshotRequest.ANNOTATE_NONE);
                if (!annotate.equals(ScreenshotRequest.ANNOTATE_NONE)
                        && !annotate.equals(ScreenshotRequest.ANNOTATE_SLOTS)) {
                    throw new IllegalArgumentException(
                            "'annotate' must be none or slots but was '" + annotate + "'");
                }
                yield ScenarioResult.StepResult.ok(index, action, clients.screenshot(
                        step.path("client").asText(""),
                        new ScreenshotRequest(clientTimeout(step), annotate, whole(step, "width"),
                                whole(step, "height"), whole(step, "guiScale"))));
            }

            case "client_settled", "client_pack_loaded", "client_screen_open" ->
                    ScenarioResult.StepResult.ok(index, action, clients.waitFor(
                            step.path("client").asText(""),
                            new WaitRequest(action.substring("client_".length()),
                                    step.path("title").asText(null), clientTimeout(step))));

            case "sleep" -> throw new IllegalArgumentException(
                    "there is no sleep step. Use wait_for and name what you are waiting for — a "
                            + "fixed wait is right on the machine that wrote it and wrong "
                            + "everywhere else.");

            default -> throw new IllegalArgumentException("unknown action '" + action + "'");
        };
    }

    private ScenarioResult.StepResult onClient(
            int index, String action, JsonNode step, Moment before) {
        if (step.hasNonNull("bot")) {
            throw new IllegalArgumentException("step takes 'bot' or 'client', not both");
        }
        String client = step.get("client").asText("");
        if (client.isBlank()) {
            throw new IllegalArgumentException("'client' must be \"" + PAIRED + "\" or the start "
                    + "of an instanceId but was " + step.get("client"));
        }
        boolean chat = "chat".equals(action);
        if (chat) {
            requireEventCursor(before);
        }
        ClientSteps.Acted acted = clients.act(client, step);
        if (!chat) {
            return ScenarioResult.StepResult.ok(index, action, acted.detail());
        }
        JsonNode seen = awaitChat(acted.player(), step, before);
        return seen.path("matched").asBoolean()
                ? ScenarioResult.StepResult.ok(index, action,
                        "server received player chat, " + acted.detail())
                : ScenarioResult.StepResult.failed(index, action,
                        "chat never reached AsyncChatEvent; look at the client's screen for a "
                                + "refusal, " + acted.detail(),
                        "events=" + seen.path("recentEvents")
                                + " logs=" + seen.path("recentLogs"));
    }

    private static void requireEventCursor(Moment before) {
        if (!before.events().startsWith("events:")) {
            throw new IllegalStateException("could not read the event cursor to verify chat");
        }
    }

    private JsonNode awaitChat(String player, JsonNode step, Moment before) {
        ObjectNode arguments = AgentClient.arguments();
        arguments.put("condition", "event");
        arguments.put("eventType", "AsyncChatEvent");
        arguments.put("player", player);
        arguments.put("sinceSequence", Long.parseLong(before.events().substring(7)));
        arguments.put("timeoutMillis", step.path("timeoutMillis").asLong(DEFAULT_WAIT.toMillis()));
        arguments.put("recentLimit", EVIDENCE_LIMIT);
        return agent.call("wait_for", arguments);
    }

    /** Checks a menu against what the step said should be in it. */
    private ScenarioResult.StepResult checkInventory(
            int index, String action, JsonNode step, JsonNode snapshot) {

        String view = snapshot.path("view").asText();
        if (step.hasNonNull("title") || "menu".equals(step.path("which").asText("menu"))) {

            if (!moe.vitamin.minecraft.mcp.contract.InventorySnapshot.isMenu(view)) {
                return ScenarioResult.StepResult.failed(index, action,
                        "no menu is open for " + player(step)
                                + " — the view is " + view + ". If a command should have opened "
                                + "one, wait_for inventory_open first.",
                        snapshot.toString());
            }
        }

        String wantedTitle = step.path("title").asText(null);
        if (wantedTitle != null && !plain(snapshot.path("title").asText("")).contains(wantedTitle)) {
            return ScenarioResult.StepResult.failed(index, action,
                    "expected the title to contain '" + wantedTitle + "' but it was '"
                            + snapshot.path("title").asText("") + "'",
                    snapshot.toString());
        }

        if (step.hasNonNull("size") && snapshot.path("size").asInt() != step.path("size").asInt()) {
            return ScenarioResult.StepResult.failed(index, action,
                    "expected " + step.path("size").asInt() + " slots but the menu has "
                            + snapshot.path("size").asInt(),
                    snapshot.toString());
        }

        int checked = 0;
        for (JsonNode expected : step.path("slots")) {
            int slot = expected.path("slot").asInt();
            JsonNode actual = slotIn(snapshot, slot);
            checked++;

            if (expected.path("empty").asBoolean(false)) {
                if (actual != null) {
                    return ScenarioResult.StepResult.failed(index, action,
                            "expected slot " + slot + " to be empty but it held "
                                    + actual.path("material").asText(),
                            snapshot.toString());
                }
                continue;
            }

            if (actual == null) {
                return ScenarioResult.StepResult.failed(index, action,
                        "slot " + slot + " is empty, expected "
                                + expected.path("material").asText("something"),
                        snapshot.toString());
            }

            String material = expected.path("material").asText(null);
            if (material != null
                    && !material.equalsIgnoreCase(actual.path("material").asText())) {
                return ScenarioResult.StepResult.failed(index, action,
                        "slot " + slot + " expected " + material.toUpperCase(java.util.Locale.ROOT)
                                + " but held " + actual.path("material").asText(),
                        snapshot.toString());
            }

            String name = expected.path("name").asText(null);
            if (name != null && !plain(actual.path("displayName").asText("")).contains(name)) {
                return ScenarioResult.StepResult.failed(index, action,
                        "slot " + slot + " expected a name containing '" + name + "' but it was '"
                                + actual.path("displayName").asText("") + "'",
                        snapshot.toString());
            }

            if (expected.hasNonNull("amount")
                    && actual.path("amount").asInt() != expected.path("amount").asInt()) {
                return ScenarioResult.StepResult.failed(index, action,
                        "slot " + slot + " expected " + expected.path("amount").asInt()
                                + " of them but found " + actual.path("amount").asInt(),
                        snapshot.toString());
            }

            String lore = expected.path("lore").asText(null);
            if (lore != null && !plain(actual.path("lore").toString()).contains(lore)) {
                return ScenarioResult.StepResult.failed(index, action,
                        "slot " + slot + " expected lore containing '" + lore + "' but it was "
                                + actual.path("lore"),
                        snapshot.toString());
            }

            String modelString = expected.path("modelDataString").asText(null);
            if (modelString != null) {
                JsonNode strings = actual.path("modelData").path("strings");
                boolean found = false;
                for (JsonNode candidate : strings) {
                    found = found || candidate.asText().equals(modelString);
                }
                if (!found) {
                    return ScenarioResult.StepResult.failed(index, action,
                            "slot " + slot + " expected model data string '" + modelString
                                    + "' but the item has " + (strings.isMissingNode()
                                            ? "no custom_model_data component" : strings.toString()),
                            snapshot.toString());
                }
            }

            if (expected.hasNonNull("customModelData")) {
                JsonNode found = actual.path("customModelData");
                if (found.isNull() || found.isMissingNode()
                        || found.asInt() != expected.path("customModelData").asInt()) {

                    return ScenarioResult.StepResult.failed(index, action,
                            "slot " + slot + " expected customModelData "
                                    + expected.path("customModelData").asInt() + " but "
                                    + (found.isNull() || found.isMissingNode()
                                            ? "the item has none" : "it was " + found.asInt()),
                            snapshot.toString());
                }
            }
        }

        return ScenarioResult.StepResult.ok(index, action,
                view + " '" + snapshot.path("title").asText("") + "', "
                        + checked + " slot(s) as expected");
    }

    /** The listed item at a slot, or {@code null} — empty slots are omitted from the snapshot. */
    private static JsonNode slotIn(JsonNode snapshot, int slot) {
        for (JsonNode item : snapshot.path("items")) {
            if (item.path("slot").asInt() == slot) {
                return item;
            }
        }
        return null;
    }

    /** Drops legacy colour codes. */
    private static String plain(String text) {
        return text == null ? "" : text.replaceAll("§[0-9a-fk-orA-FK-OR]", "");
    }

    /** Copies a step's parameters into wait_for arguments, dropping the ones it does not take. */
    private ObjectNode waitArguments(JsonNode step) {
        ObjectNode arguments = AgentClient.arguments();
        step.fields().forEachRemaining(field -> {
            if (field.getKey().equals("action") || field.getKey().equals("bot")) {
                return;
            }
            arguments.set(field.getKey(), field.getValue());
        });
        if (!arguments.has("timeoutMillis")) {
            arguments.put("timeoutMillis", DEFAULT_WAIT.toMillis());
        }
        arguments.put("recentLimit", EVIDENCE_LIMIT);
        return arguments;
    }

    /** Runs an action against a named bot, turning a runner failure into a step failure. */
    private void act(JsonNode step, BotAction action) {
        String name = required(step, "bot");
        BotRunner runner = bots();
        if (!runner.bots().contains(name)) {
            throw new IllegalStateException(
                    "no bot named " + name + " — spawn it before acting with it");
        }
        try {
            action.perform(new BotRunner.BotHandle(runner, name, 0, 0, 0));
        } catch (java.io.IOException e) {
            throw new IllegalStateException(String.valueOf(e.getMessage()), e);
        }
    }

    @FunctionalInterface
    private interface BotAction {
        void perform(BotRunner.BotHandle bot) throws java.io.IOException;
    }

    private BotRunner bots() {
        try {
            return bots.bots();
        } catch (IOException e) {
            throw new IllegalStateException(String.valueOf(e.getMessage()), e);
        }
    }

    private static String player(JsonNode step) {
        if (step.hasNonNull("bot") && step.hasNonNull("player")) {
            throw new IllegalArgumentException("step takes 'bot' or 'player', not both");
        }
        return required(step, step.hasNonNull("player") ? "player" : "bot");
    }

    private static int clientTimeout(JsonNode step) {
        JsonNode given = step.path("timeoutMillis");
        if (given.isMissingNode() || given.isNull()) {
            return (int) DEFAULT_WAIT.toMillis();
        }
        if (!given.isIntegralNumber() || !given.canConvertToInt()) {
            throw new IllegalArgumentException(
                    "'timeoutMillis' must be an integer but was " + given);
        }
        return given.asInt();
    }

    private static Integer whole(JsonNode step, String field) {
        JsonNode given = step.path(field);
        if (given.isMissingNode() || given.isNull()) {
            return null;
        }
        if (!given.isIntegralNumber() || !given.canConvertToInt()) {
            throw new IllegalArgumentException("'" + field + "' must be an integer but was " + given);
        }
        return given.asInt();
    }

    private static String required(JsonNode step, String field) {
        String value = step.path(field).asText("");
        if (value.isEmpty()) {
            throw new IllegalArgumentException("step needs '" + field + "'");
        }
        return value;
    }

    /** Where the event stream stands right now, so assertions can be scoped to this run. */
    private long currentEventSequence() {
        try {
            String cursor = agent.serverInfo()
                    .path("latestEventCursor").asText("");
            return cursor.contains(":")
                    ? Long.parseLong(cursor.substring(cursor.indexOf(':') + 1))
                    : 0;
        } catch (RuntimeException e) {

            return 0;
        }
    }

    /** Server state at the moment of an unexpected failure. */
    /** Where the event and log streams stood at some instant. */
    private record Moment(String events, String logs, String whyReadOnly) {}

    private Moment moment() {
        try {
            JsonNode info = agent.serverInfo();
            return new Moment(
                    info.path("latestEventCursor").asText(""),
                    info.path("latestLogCursor").asText(""),
                    whyReadOnly(info));
        } catch (RuntimeException unreachable) {

            return new Moment("", "", whyReadOnly(unreachable));
        }
    }

    /**
     * What the server did during the step that just failed.
     *
     * <p>This used to be {@code events_summary} with no window, which is every event the agent
     * still holds, counted by type and sorted by count. On a server that had been up for a while
     * that meant the evidence was led by whatever ambient event was most frequent, and the one
     * type that mattered sat far down a list with a count that silently included the scenario's
     * own earlier, successful attempts — so a failed run could produce evidence that read like a
     * success (dogfood/JOURNAL.md, 2026-08-23).
     *
     * <p>So it is the individual events and log lines from this step's own window, which is what
     * "what the server was doing at that moment" was always supposed to mean. Unfiltered by
     * player on purpose: the cause of a bot's step failing is often something that happened to
     * nobody in particular.
     */
    private String snapshot(Moment before) {
        try {
            ObjectNode events = AgentClient.arguments();
            events.put("cursor", before.events());
            events.put("limit", 25);

            ObjectNode logs = AgentClient.arguments();
            logs.put("cursor", before.logs());
            logs.put("limit", 15);

            return "events during this step=" + agent.call("events_query", events).path("items")
                    + " logs=" + agent.call("logs_query", logs).path("items");
        } catch (RuntimeException e) {
            return "(could not read server state: " + e.getMessage() + ")";
        }
    }
}
