package moe.vitamin.minecraft.mcp.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.common.net.InetAddresses;
import com.google.gson.Gson;
import com.google.gson.JsonObject;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.Supplier;
import moe.vitamin.minecraft.mcp.client.access.ModConfig;
import moe.vitamin.minecraft.mcp.client.access.Place;
import moe.vitamin.minecraft.mcp.client.access.ServerAccess;
import moe.vitamin.minecraft.mcp.client.access.Visit;
import moe.vitamin.minecraft.mcp.client.capture.Sighting;
import moe.vitamin.minecraft.mcp.client.control.GameState;
import moe.vitamin.minecraft.mcp.client.control.Refusal;
import moe.vitamin.minecraft.mcp.client.input.InputRunner;
import moe.vitamin.minecraft.mcp.client.launch.FakeTool;
import moe.vitamin.minecraft.mcp.client.launch.LaunchedGame;
import moe.vitamin.minecraft.mcp.contract.client.ActRequest;
import moe.vitamin.minecraft.mcp.contract.client.ActStep;
import moe.vitamin.minecraft.mcp.contract.client.ClientDiagnostics;
import moe.vitamin.minecraft.mcp.contract.client.ClientError;
import moe.vitamin.minecraft.mcp.contract.client.ClientHandshake;
import moe.vitamin.minecraft.mcp.contract.client.ClientHello;
import moe.vitamin.minecraft.mcp.contract.client.ClientPhase;
import moe.vitamin.minecraft.mcp.contract.client.ClientWire;
import moe.vitamin.minecraft.mcp.contract.client.DiagnosticsQuery;
import moe.vitamin.minecraft.mcp.contract.client.LifelineLine;
import moe.vitamin.minecraft.mcp.contract.client.PersonStop;
import moe.vitamin.minecraft.mcp.contract.client.Screenshot;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.entrypoint.EntrypointContainer;
import net.fabricmc.loader.api.entrypoint.PreLaunchEntrypoint;
import net.minecraft.client.ResourceLoadStateTracker;
import net.minecraft.network.chat.Component;
import net.minecraft.server.packs.PackLocationInfo;
import net.minecraft.server.packs.PackResources;
import net.minecraft.server.packs.repository.PackSource;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.LoggerContext;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.LoggerConfig;
import org.apache.logging.log4j.core.config.Property;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.LoggerFactory;

class ClientControlTest {

    private static final Gson JSON = new Gson();
    private static final String ENDED = "f3c1c7de-2d0f-4c0e-8f3a-1b1f7d0f9a20";
    private static final String HOLDER = "0a4c8a52-61cb-4a53-9d5c-3f1f2f6f4b11";

    @AfterEach
    void stopListening() {
        gameLog().removeAppender("VitaminMCP-client");
    }

    private static LoggerConfig gameLog() {
        return ((LoggerContext) LogManager.getContext(false)).getConfiguration().getRootLogger();
    }

    @Test
    void leavesAHandshakeThatLeadsToAClientOnTheTitleScreen() throws Exception {
        List<ClientHandshake> before = ClientHandshake.readAll();
        ClientControl.start(false);
        List<ClientHandshake> added = new ArrayList<>(ClientHandshake.readAll());
        added.removeAll(before);
        assertEquals(1, added.size());
        ClientHandshake handshake = added.getFirst();
        assertTrue(handshake.token().matches("[0-9a-f]{64}"));
        assertEquals(ClientWire.VERSION, handshake.wire());
        assertEquals(System.getProperty("client.minecraft.version"), handshake.minecraftVersion());

        HttpResponse<String> answer = send(handshake, "GET", ClientWire.HELLO, "");
        assertEquals(200, answer.statusCode());
        ClientHello hello = JSON.fromJson(answer.body(), ClientHello.class);
        assertEquals(new ClientHello(ClientWire.VERSION, handshake.instanceId(), handshake.modVersion(),
                handshake.minecraftVersion(), List.of("screenshot", "annotate", "state", "diagnostics", "wait",
                "act", "act_joining", "resize", "proxy_command", "rejoin", "record"), ClientPhase.TITLE.wire(), 0, null, null,
                false), hello);

        for (String[] request : new String[][] {{"POST", ClientWire.SCREENSHOT, ""}, {"GET", ClientWire.STATE, ""},
                {"GET", ClientWire.DIAGNOSTICS, ""}, {"POST", ClientWire.WAIT, "{\"condition\":\"pack_loaded\"}"},
                {"POST", ClientWire.ACT, act(ENDED, 0)}}) {
            HttpResponse<String> refused = send(handshake, request[0], request[1], request[2]);
            assertEquals(403, refused.statusCode(), request[1]);
            JsonObject error = JSON.fromJson(refused.body(), JsonObject.class);
            assertEquals("server_not_allowed", error.get("error").getAsString());
            assertTrue(error.get("message").getAsString().contains(ModConfig.FILE_NAME));
        }
        assertEquals(400, send(handshake, "GET", ClientWire.DIAGNOSTICS + "?cursor=client-0b7f:0", "").statusCode());
        assertTrue(Files.exists(FabricLoader.getInstance().getConfigDir().resolve(ModConfig.FILE_NAME)));

        assertRefusalsSayWhy(ClientControl.active());
        assertTrue(gameLog().getAppenders().containsKey("VitaminMCP-client"));

        assertEquals(404, send(handshake, "GET", "/harness/state", "").statusCode());
        assertNull(ClientControl.active().state().screen());
    }

    @Test
    void aReleaseWorksOnAnyServerAndWithControlOff() throws Exception {
        List<ClientHandshake> before = ClientHandshake.readAll();
        ClientControl.start(false);
        List<ClientHandshake> added = new ArrayList<>(ClientHandshake.readAll());
        added.removeAll(before);
        HttpResponse<String> answer = send(
                added.getFirst(), "DELETE", ClientWire.ACT, "{\"holder\":\"" + ENDED + "\"}");
        assertEquals(200, answer.statusCode());
        assertEquals("{}", answer.body());
        assertFalse(ClientControl.active().dropsHumanInput());
        assertFalse(ClientControl.active().dropsKey(256, 1));
    }

    @Test
    void actsOnlyInTheVisitTheRequestNames() {
        ActRequest request = new ActRequest(ENDED, 0, 2, false, null, null, List.of(new ActStep.Wait(1)));
        assertNull(ClientControl.elsewhere(new Place(ClientPhase.PLAY, 2, null, null, null), request));
        for (Place place : List.of(new Place(ClientPhase.PLAY, 3, null, null, null),
                new Place(ClientPhase.CONFIGURATION, 2, null, null, null), Place.STARTING)) {
            assertEquals("cancelled", ClientControl.elsewhere(place, request).code());
        }
    }

    @Test
    void stepsForAPlayerWhoIsJoiningAreForThatTimeOnly() {
        ActRequest request = new ActRequest(ENDED, 0, 2, true, null, null, List.of(new ActStep.Wait(1)));
        Place joining = new Place(ClientPhase.CONFIGURATION, 2, null, null, null);
        Place joined = new Place(ClientPhase.PLAY, 3, null, null, null);
        assertNull(ClientControl.elsewhere(joining, request));
        assertFalse(ClientControl.hasJoined(joining, request));
        assertTrue(ClientControl.hasJoined(joined, request));
        assertTrue(ClientControl.elsewhere(joined, request).getMessage().contains("in the world of the server now"));
        for (Place place : List.of(joined, new Place(ClientPhase.PLAY, 2, null, null, null),
                new Place(ClientPhase.CONFIGURATION, 3, null, null, null),
                new Place(ClientPhase.PLAY, 4, null, null, null),
                new Place(ClientPhase.DISCONNECTED, 2, null, null, null), Place.STARTING)) {
            assertEquals("cancelled", ClientControl.elsewhere(place, request).code());
            assertEquals(place == joined, ClientControl.hasJoined(place, request));
            assertEquals(place == joined, ClientControl.timeIsOver(place, request) != null);
        }
        assertNull(ClientControl.timeIsOver(joining, request));
        ActRequest inPlay = new ActRequest(ENDED, 0, 2, false, null, null, List.of(new ActStep.Wait(1)));
        assertFalse(ClientControl.hasJoined(joined, inPlay));
        assertNull(ClientControl.timeIsOver(joined, inPlay));
    }

    @Test
    void checksControlThenTheVisitThenWhoHoldsIt(@TempDir Path folder) throws Exception {
        List<ClientHandshake> before = ClientHandshake.readAll();
        ClientControl.start(false);
        List<ClientHandshake> added = new ArrayList<>(ClientHandshake.readAll());
        added.removeAll(before);
        ClientHandshake handshake = added.getFirst();
        ClientControl control = ClientControl.active();
        InetSocketAddress server = new InetSocketAddress(InetAddresses.forString("192.0.2.7"), 25565);
        Path servers = Files.writeString(folder.resolve(ModConfig.FILE_NAME), "allowed-servers=192.0.2.7\n");
        hidden(control, "place").set(control, new Place(ClientPhase.PLAY, 2, "192.0.2.7",
                new ServerAccess(servers, name -> List.of(), Runnable::run).enter(server, server), null));
        Path config = FabricLoader.getInstance().getConfigDir().resolve(ModConfig.FILE_NAME);
        String kept = Files.readString(config);
        InputRunner input = (InputRunner) hidden(control, "input").get(control);
        try {
            HttpResponse<String> disabled = send(handshake, "POST", ClientWire.ACT, act(ENDED, 7));
            assertEquals(403, disabled.statusCode());
            assertTrue(disabled.body().contains("control_disabled"), disabled.body());
            assertTrue(disabled.body().contains(ModConfig.FILE_NAME), disabled.body());

            Files.writeString(config, "allowed-servers=localhost\ncontrol=true\n");
            HttpResponse<String> moved = send(handshake, "POST", ClientWire.ACT, act(ENDED, 1));
            assertEquals(409, moved.statusCode());
            assertTrue(moved.body().contains("cancelled"), moved.body());
            assertFalse(input.held());

            CompletableFuture<HttpResponse<String>> first = CompletableFuture.supplyAsync(() -> {
                try {
                    return send(handshake, "POST", ClientWire.ACT, act(HOLDER, 2));
                } catch (IOException | InterruptedException failure) {
                    throw new IllegalStateException(failure);
                }
            });
            assertTimeoutPreemptively(Duration.ofSeconds(20), () -> {
                while (!input.held()) {
                    Thread.onSpinWait();
                }
            });
            HttpResponse<String> busy = send(handshake, "POST", ClientWire.ACT, act(ENDED, 2));
            assertTrue(busy.body().contains("\"busy\""), busy.body());
            assertFalse(busy.body().contains(HOLDER), busy.body());
            assertFalse(control.dropsHumanInput());

            assertTrue(control.dropsKey(256, 1));
            input.frame();
            JsonObject stopped = JSON.fromJson(first.get(20, TimeUnit.SECONDS).body(), JsonObject.class);
            assertEquals("cancelled", stopped.get("error").getAsString());
            assertEquals(0, stopped.get("ticks").getAsInt());
            assertFalse(input.held());
            for (String holder : List.of(HOLDER, ENDED)) {
                String stillStopped = send(handshake, "POST", ClientWire.ACT, act(holder, 2)).body();
                assertTrue(stillStopped.contains("cancelled"), stillStopped);
                assertTrue(stillStopped.contains("more seconds"), stillStopped);
            }

            Place now = (Place) hidden(control, "place").get(control);
            ActRequest request = new ActRequest(ENDED, 0, 2, false, null, null, List.of(new ActStep.Wait(1)));
            assertNull(control.barred(now, request));
            assertNull(control.interruption(now, request));
            Place next = new Place(ClientPhase.PLAY, 3, now.typed(), now.visit(), null);
            ActRequest joining = new ActRequest(ENDED, 0, 2, true, null, null, List.of(new ActStep.Wait(1)));
            assertEquals("cancelled", control.barred(next, joining).code());
            assertNull(control.interruption(next, joining));
            assertEquals("cancelled", control.interruption(next, request).code());
            assertEquals("cancelled", control.interruption(now, joining).code());
            Files.writeString(config, "allowed-servers=localhost\ncontrol=false\n");
            send(handshake, "GET", ClientWire.HELLO, "");
            assertEquals("control_disabled", control.barred(now, request).code());
            assertEquals("control_disabled", control.interruption(next, joining).code());
        } finally {
            Files.writeString(config, kept);
        }
    }

    @Test
    void sendsOnlyTheCommandsThatAreListedNow(@TempDir Path folder) throws Exception {
        Path config = FabricLoader.getInstance().getConfigDir().resolve(ModConfig.FILE_NAME);
        String kept = Files.exists(config) ? Files.readString(config) : null;
        List<ClientHandshake> before = ClientHandshake.readAll();
        ClientControl.start(false);
        List<ClientHandshake> added = new ArrayList<>(ClientHandshake.readAll());
        added.removeAll(before);
        ClientControl control = ClientControl.active();
        standOnAnAllowedServer(control, folder.resolve("servers"));
        Place now = (Place) hidden(control, "place").get(control);
        ActRequest wanted = new ActRequest(ENDED, 0, 2, false, null, null,
                List.of(new ActStep.ProxyCommand("/server survival")));
        try {
            Files.writeString(config, "allowed-servers=localhost\ncontrol=true\n");
            HttpResponse<String> none = send(added.getFirst(), "POST", ClientWire.ACT, command("server survival", 2));
            assertEquals(403, none.statusCode());
            JsonObject refused = JSON.fromJson(none.body(), JsonObject.class);
            assertEquals("command_not_listed", refused.get("error").getAsString());
            assertEquals("This command is not in proxy-commands. Only the person at the game may add it, in "
                    + config.toAbsolutePath().normalize() + ". Listed: none.", refused.get("message").getAsString());

            Files.writeString(config, "allowed-servers=localhost\ncontrol=true\n"
                    + "proxy-commands=/server survival,server lobby\n");
            for (String other : List.of("server skyblock", "Server survival", "server survival now", "server")) {
                String body = send(added.getFirst(), "POST", ClientWire.ACT, command(other, 2)).body();
                assertTrue(body.contains("command_not_listed"), body);
                assertTrue(body.contains("Listed: server survival, server lobby."), body);
            }
            assertNull(control.barred(now, wanted));
            assertNull(control.interruption(now, wanted));
            String moved = send(added.getFirst(), "POST", ClientWire.ACT, command("server survival", 1)).body();
            assertTrue(moved.contains("cancelled"), moved);

            Files.writeString(config, "allowed-servers=localhost\ncontrol=true\nproxy-commands=server lobby\n");
            send(added.getFirst(), "GET", ClientWire.HELLO, "");
            assertEquals("command_not_listed", control.interruption(now, wanted).code());
            Files.writeString(config, "allowed-servers=localhost\nproxy-commands=server survival\n");
            send(added.getFirst(), "GET", ClientWire.HELLO, "");
            assertEquals("control_disabled", control.interruption(now, wanted).code());
            Files.writeString(config, "allowed-servers=localhost\ncontrol=true\nproxy-commands=server survival,\n");
            send(added.getFirst(), "GET", ClientWire.HELLO, "");
            assertEquals("control_disabled", control.interruption(now, wanted).code());
        } finally {
            if (kept == null) {
                Files.deleteIfExists(config);
            } else {
                Files.writeString(config, kept);
            }
        }
    }

    private static String command(String command, long visit) {
        return "{\"holder\":\"" + ENDED + "\",\"visit\":" + visit
                + ",\"steps\":[{\"type\":\"proxy_command\",\"command\":\"" + command + "\"}]}";
    }

    @Test
    void aGameOfTheToolIsControlledAsItsTicketSaysAndTellsWhoStoppedIt(@TempDir Path folder) throws Exception {
        Path config = FabricLoader.getInstance().getConfigDir().resolve(ModConfig.FILE_NAME);
        String kept = Files.exists(config) ? Files.readString(config) : null;
        try (FakeTool tool = new FakeTool(folder)) {
            for (boolean launched : new boolean[] {false, true}) {
                Files.deleteIfExists(config);
                List<ClientHandshake> before = ClientHandshake.readAll();
                if (launched) {
                    tool.launch();
                }
                ClientControl.start(false);
                List<ClientHandshake> added = new ArrayList<>(ClientHandshake.readAll());
                added.removeAll(before);
                assertEquals(launched ? 0 : 1, added.size());
                if (launched) {
                    LifelineLine.Instance told = assertInstanceOf(LifelineLine.Instance.class, tool.read());
                    Path file = tool.ticket.home().resolve("clients").resolve(told.instanceId() + ".properties");
                    Properties handshake = new Properties();
                    try (InputStream in = Files.newInputStream(file)) {
                        handshake.load(in);
                    }
                    added.add(new ClientHandshake(told.instanceId().toString(),
                            Integer.parseInt(handshake.getProperty("port")), handshake.getProperty("token"),
                            ClientWire.VERSION, null, null));
                }
                ClientControl control = ClientControl.active();
                standOnAnAllowedServer(control, folder.resolve("servers-" + launched));
                InputRunner input = (InputRunner) hidden(control, "input").get(control);

                ActRequest request = new ActRequest(ENDED, 0, 2, false, null, null, List.of(new ActStep.Wait(1)));
                Place now = (Place) hidden(control, "place").get(control);
                if (!launched) {
                    assertEquals("control_disabled", control.barred(now, request).code());
                    Files.writeString(config, "allowed-servers=localhost\ncontrol=true\n");
                }
                CompletableFuture<HttpResponse<String>> acting = CompletableFuture.supplyAsync(() -> {
                    try {
                        return send(added.getFirst(), "POST", ClientWire.ACT, act(HOLDER, 2));
                    } catch (IOException | InterruptedException failure) {
                        throw new IllegalStateException(failure);
                    }
                });
                await(input::held);
                assertTrue(control.dropsKey(256, 1));
                input.frame();
                assertTrue(acting.get(20, TimeUnit.SECONDS).body().contains("cancelled"));
                if (launched) {
                    await(() -> Files.exists(PersonStop.file()));
                    Files.writeString(config, "allowed-servers=localhost\ncontrol=false\n");
                    send(added.getFirst(), "GET", ClientWire.HELLO, "");
                    Refusal off = control.barred(now, request);
                    assertEquals("control_disabled", off.code());
                    assertTrue(off.getMessage().contains("VITAMINMCP_CLIENT_CONTROL"), off.getMessage());
                    assertTrue(off.getMessage().contains("counts from the next game"), off.getMessage());
                    assertTrue(off.getMessage().contains(config.toAbsolutePath().normalize() + ", is also looked at"),
                            off.getMessage());
                } else {
                    assertFalse(Files.exists(PersonStop.file()));
                }
            }
        } finally {
            if (kept == null) {
                Files.deleteIfExists(config);
            } else {
                Files.writeString(config, kept);
            }
        }
    }

    @Test
    void aGameOfTheToolEndsWhenTheModCannotServeIt(@TempDir Path folder) throws Exception {
        try (FakeTool tool = new FakeTool(folder)) {
            tool.launch();
            Files.writeString(tool.ticket.home(), "a file where the folder should be");
            new ClientMod().onInitializeClient();
            assertEquals(new LifelineLine.Refused("mod_failed"), tool.read());
            assertEquals("stop", tool.nextEnd());
            assertEquals("kill", tool.nextEnd());
        }
    }

    @Test
    void aGameOfTheToolEndsEvenIfNobodyReadsWhyTheModCannotServeIt(@TempDir Path folder) throws Exception {
        try (FakeTool tool = new FakeTool(folder)) {
            tool.launch();
            Files.writeString(tool.ticket.home(), "a file where the folder should be");
            tool.stopReadingItsErrors();
            Thread start = Thread.ofPlatform().daemon().start(() -> new ClientMod().onInitializeClient());
            assertEquals("kill", tool.nextEnd());
            tool.readItsErrors();
            start.join(20_000);
            assertFalse(start.isAlive());
        }
    }

    @Test
    void looksForATicketBeforeTheGameStartsAndLeavesOtherGamesAlone() {
        List<PreLaunchEntrypoint> ours = FabricLoader.getInstance()
                .getEntrypointContainers("preLaunch", PreLaunchEntrypoint.class).stream()
                .filter(container -> container.getProvider().getMetadata().getId().equals("vitaminmcp-client"))
                .map(EntrypointContainer::getEntrypoint)
                .toList();
        assertEquals(1, ours.size());
        ours.getFirst().onPreLaunch();
        assertNull(LaunchedGame.current());
    }

    private static void standOnAnAllowedServer(ClientControl control, Path list) throws Exception {
        InetSocketAddress server = new InetSocketAddress(InetAddresses.forString("192.0.2.7"), 25565);
        Files.writeString(list, "allowed-servers=192.0.2.7\n");
        hidden(control, "place").set(control, new Place(ClientPhase.PLAY, 2, "192.0.2.7",
                new ServerAccess(list, name -> List.of(), Runnable::run).enter(server, server), null));
    }

    private static void await(BooleanSupplier condition) {
        assertTimeoutPreemptively(Duration.ofSeconds(20), () -> {
            while (!condition.getAsBoolean()) {
                Thread.onSpinWait();
            }
        });
    }

    private static Field hidden(ClientControl control, String name) throws NoSuchFieldException {
        Field field = control.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    private static String act(String holder, long visit) {
        return "{\"holder\":\"" + holder + "\",\"visit\":" + visit + ",\"steps\":[{\"type\":\"wait\",\"ticks\":1}]}";
    }

    @Test
    void throwsAPictureAwayWhenItsServerIsNoLongerAllowed(@TempDir Path folder) throws IOException {
        Path file = Files.writeString(folder.resolve(ModConfig.FILE_NAME), "allowed-servers=192.0.2.7\n");
        InetSocketAddress server = new InetSocketAddress(InetAddresses.forString("192.0.2.7"), 25565);
        ServerAccess access = new ServerAccess(file, name -> List.of(), Runnable::run);
        Place place = new Place(ClientPhase.PLAY, 2, "192.0.2.7", access.enter(server, server), null);
        Screenshot picture = new Screenshot(
                "", 1, 1, 1, true, null, true, List.of(), 3, 60, "play", 2, null, true, "gpu", null, 3);
        Function<Place, Refusal> refusal = refused -> new Refusal(ClientError.SERVER_NOT_ALLOWED, "not here");
        assertSame(picture, ClientControl.whileAllowed(access, () -> place, refusal, () -> picture));

        AtomicInteger taken = new AtomicInteger();
        for (int expected : new int[] {1, 1}) {
            assertThrows(Refusal.class, () -> ClientControl.whileAllowed(access, () -> place, refusal, () -> {
                taken.incrementAndGet();
                try {
                    Files.writeString(file, "allowed-servers=localhost\n");
                } catch (IOException failure) {
                    throw new UncheckedIOException(failure);
                }
                return picture;
            }));
            assertEquals(expected, taken.get());
        }
    }

    @Test
    void keepsTheProblemsOfAWorldsOwnPackInThatWorld() throws Exception {
        ClientControl.start(false);
        assertEquals(List.of("marker:models/item/coin.json"), brokenAfterReloadOf(PackSource.DEFAULT));
        assertEquals(List.of("marker:models/item/coin.json"), brokenAfterReloadOf(PackSource.BUILT_IN));
        assertEquals(List.of(), brokenAfterReloadOf(PackSource.WORLD));
        assertEquals(List.of(), brokenAfterReloadOf(PackSource.SERVER));
    }

    private static List<String> brokenAfterReloadOf(PackSource source) {
        PackLocationInfo location = new PackLocationInfo("test", Component.literal("test"), source, Optional.empty());
        PackResources pack = (PackResources) Proxy.newProxyInstance(PackResources.class.getClassLoader(),
                new Class<?>[] {PackResources.class},
                (self, method, arguments) -> method.getName().equals("location") ? location : "test");
        new ResourceLoadStateTracker().startReload(ResourceLoadStateTracker.ReloadReason.MANUAL, List.of(pack));
        LoggerFactory.getLogger("game").error("Failed to load model {}", "marker:models/item/coin.json",
                new IllegalStateException("not in " + System.getProperty("user.home")));
        GameState state = new GameState(false, null, false, false, false, false, null, null, 1, "gpu");
        List<ClientDiagnostics.Problem> problems = ClientControl.active().diagnosis().read(
                new Sighting(state, Place.STARTING, false, 0), null, DiagnosticsQuery.latest(), null).problems();
        problems.forEach(problem -> assertEquals("not in ~", problem.detail()));
        return problems.stream().map(ClientDiagnostics.Problem::subject).toList();
    }

    @Test
    void hidesThePlayersFoldersInAFailure(@TempDir Path folder) throws Exception {
        Path home = Files.createDirectory(folder.resolve("Honggildong of Seoul"));
        List<Path> others = OtherNames.of(home);
        Map<String, String> before = Map.of(
                "user.home", System.getProperty("user.home"), "java.io.tmpdir", System.getProperty("java.io.tmpdir"));
        try {
            for (Path other : others) {
                System.setProperty("user.home", home.toString());
                System.setProperty("java.io.tmpdir", other.resolve("tmp").toString());
                ClientControl.start(false);
                for (Path hidden : List.of(home, other, FabricLoader.getInstance().getGameDir().toAbsolutePath())) {
                    assertEquals("no " + Path.of("~", "a.txt"),
                            ClientControl.active().inOneLine("no\n" + hidden.resolve("a.txt")));
                }
            }
        } finally {
            before.forEach(System::setProperty);
            OtherNames.unlink(home);
        }
    }

    @Test
    void keepsAFailureOfAnotherModsSlotForTheRequest() {
        assertEquals("slots", ClientControl.readNow(() -> "slots").get());
        for (Runnable broken : List.<Runnable>of(() -> List.of().getFirst(), () -> {
            throw new NoSuchMethodError("outdated mod");
        })) {
            Supplier<Object> read = ClientControl.readNow(() -> {
                broken.run();
                return null;
            });
            Throwable first = assertThrows(Throwable.class, read::get);
            assertSame(first, assertThrows(Throwable.class, read::get));
        }
    }

    @Test
    void answersWithoutTheGamesLogWhenItCannotBeRead() throws Exception {
        List<String> logged = new CopyOnWriteArrayList<>();
        AbstractAppender listener = new AbstractAppender("listener", null, null, true, Property.EMPTY_ARRAY) {
            @Override
            public void append(LogEvent event) {
                if (event.getLoggerName().equals("vitaminmcp-client")) {
                    logged.add(event.getMessage().getFormattedMessage());
                }
            }
        };
        listener.start();
        gameLog().addAppender(listener, null, null);
        List<ClientHandshake> before = ClientHandshake.readAll();
        try {
            ClientControl.start(false, diagnosis -> {
                throw new NoSuchMethodError("another log4j");
            });
        } finally {
            gameLog().removeAppender("listener");
        }
        assertTrue(logged.getLast().startsWith("VitaminMCP cannot read the game's log."), logged.toString());
        assertTrue(logged.stream().noneMatch(line -> line.contains("server did not start")), logged.toString());
        List<ClientHandshake> added = new ArrayList<>(ClientHandshake.readAll());
        added.removeAll(before);
        assertEquals(200, send(added.getFirst(), "GET", ClientWire.HELLO, "").statusCode());
    }

    private static void assertRefusalsSayWhy(ClientControl control) throws IOException {
        InetSocketAddress server = new InetSocketAddress(InetAddresses.forString("192.0.2.7"), 25565);
        InetSocketAddress proxy = new InetSocketAddress(InetAddresses.forString("127.0.0.1"), 1080);
        String unlisted = refusal(control, new Visit(server, server));
        assertTrue(unlisted.startsWith("This server is not in allowed-servers. Only the person at the game may add it"),
                unlisted);
        assertTrue(unlisted.contains(ModConfig.FILE_NAME + "; the game log names the address."), unlisted);

        String relayed = refusal(control, new Visit(server, proxy));
        assertTrue(relayed.contains("relays the connection"), relayed);
        assertFalse(relayed.contains("1080"), relayed);

        Path names = Files.writeString(Files.createTempFile("vitaminmcp", ".properties"),
                "allowed-servers=dev.example.com\n");
        try {
            String waiting = refusal(control,
                    new ServerAccess(names, name -> List.of(), later -> { }).enter(server, server));
            assertTrue(waiting.contains("still being looked up"), waiting);
            String unknown = refusal(control,
                    new ServerAccess(names, name -> List.of(), Runnable::run).enter(server, server));
            assertTrue(unknown.contains("could not be looked up"), unknown);
            Path folder = Files.createTempDirectory("vitaminmcp");
            String unreadable = refusal(control,
                    new ServerAccess(folder, name -> List.of(), Runnable::run).enter(server, server));
            Files.delete(folder);
            assertTrue(unreadable.contains("could not be read"), unreadable);
            assertFalse(unreadable.contains("not in allowed-servers"), unreadable);
            for (String message : List.of(relayed, waiting, unknown, unreadable)) {
                assertFalse(message.contains("may add it"), message);
            }
            for (String message : List.of(unlisted, unknown, unreadable)) {
                assertTrue(message.contains("do not change it yourself"), message);
            }
        } finally {
            Files.delete(names);
        }

        String unreachable = refusal(control, null);
        assertTrue(unreachable.startsWith("The game could not connect to the server."), unreachable);
        assertFalse(unreachable.contains("allowed-servers"), unreachable);
    }

    private static String refusal(ClientControl control, Visit visit) {
        Refusal refusal = control.refusal(new Place(ClientPhase.DISCONNECTED, 1, "secret.example.com", visit, null));
        assertEquals("server_not_allowed", refusal.code());
        assertFalse(refusal.getMessage().contains("secret"), refusal.getMessage());
        assertFalse(refusal.getMessage().contains("192.0.2.7"), refusal.getMessage());
        return refusal.getMessage();
    }

    private static HttpResponse<String> send(ClientHandshake handshake, String method, String path, String body)
            throws IOException, InterruptedException {
        try (HttpClient http = HttpClient.newHttpClient()) {
            return http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + handshake.port() + path))
                    .header("Authorization", "Bearer " + handshake.token())
                    .method(method, HttpRequest.BodyPublishers.ofString(body))
                    .build(), HttpResponse.BodyHandlers.ofString());
        }
    }
}
