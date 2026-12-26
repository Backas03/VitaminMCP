package moe.vitamin.minecraft.mcp.client;

import com.mojang.blaze3d.platform.NativeImage;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import moe.vitamin.minecraft.mcp.client.access.ModConfig;
import moe.vitamin.minecraft.mcp.client.access.Place;
import moe.vitamin.minecraft.mcp.client.access.ServerAccess;
import moe.vitamin.minecraft.mcp.client.access.Visit;
import moe.vitamin.minecraft.mcp.client.capture.Capture;
import moe.vitamin.minecraft.mcp.client.capture.CaptureQueue;
import moe.vitamin.minecraft.mcp.client.capture.Check;
import moe.vitamin.minecraft.mcp.client.capture.Conditions;
import moe.vitamin.minecraft.mcp.client.capture.PlainText;
import moe.vitamin.minecraft.mcp.client.capture.Sighting;
import moe.vitamin.minecraft.mcp.client.control.ControlServer;
import moe.vitamin.minecraft.mcp.client.control.GameControl;
import moe.vitamin.minecraft.mcp.client.control.GameState;
import moe.vitamin.minecraft.mcp.client.control.HandshakeKeeper;
import moe.vitamin.minecraft.mcp.client.control.RecentUse;
import moe.vitamin.minecraft.mcp.client.control.Refusal;
import moe.vitamin.minecraft.mcp.client.diagnostics.Diagnosis;
import moe.vitamin.minecraft.mcp.client.diagnostics.LogTap;
import moe.vitamin.minecraft.mcp.client.diagnostics.PrivateFolders;
import moe.vitamin.minecraft.mcp.client.game.Crosshair;
import moe.vitamin.minecraft.mcp.client.game.FrameGrabber;
import moe.vitamin.minecraft.mcp.client.game.GameInput;
import moe.vitamin.minecraft.mcp.client.game.GameWindow;
import moe.vitamin.minecraft.mcp.client.game.Png;
import moe.vitamin.minecraft.mcp.client.game.ScreenReader;
import moe.vitamin.minecraft.mcp.client.game.ServerLink;
import moe.vitamin.minecraft.mcp.client.game.StateReader;
import moe.vitamin.minecraft.mcp.client.game.Terrain;
import moe.vitamin.minecraft.mcp.client.input.InputOutcome;
import moe.vitamin.minecraft.mcp.client.input.InputRunner;
import moe.vitamin.minecraft.mcp.client.input.InputScript;
import moe.vitamin.minecraft.mcp.contract.client.ClientDiagnostics;
import moe.vitamin.minecraft.mcp.contract.client.ClientError;
import moe.vitamin.minecraft.mcp.contract.client.ClientHandshake;
import moe.vitamin.minecraft.mcp.contract.client.ClientHello;
import moe.vitamin.minecraft.mcp.contract.client.ClientPhase;
import moe.vitamin.minecraft.mcp.contract.client.ClientState;
import moe.vitamin.minecraft.mcp.contract.client.ClientWire;
import moe.vitamin.minecraft.mcp.contract.client.DiagnosticsQuery;
import moe.vitamin.minecraft.mcp.contract.client.Screenshot;
import moe.vitamin.minecraft.mcp.contract.client.ScreenshotRequest;
import moe.vitamin.minecraft.mcp.contract.client.SlotArea;
import moe.vitamin.minecraft.mcp.contract.client.WaitReply;
import moe.vitamin.minecraft.mcp.contract.client.WaitRequest;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.ping.ServerboundPingRequestPacket;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class ClientControl implements GameControl, CaptureQueue.Camera {

    private static final Logger LOGGER = LoggerFactory.getLogger("vitaminmcp-client");
    private static final Duration INPUT_LIMIT = Duration.ofSeconds(30);
    private static final int TOKEN_BYTES = 32;
    private static final List<String> FEATURES = List.of(
            ClientHello.FEATURE_SCREENSHOT,
            ClientHello.FEATURE_ANNOTATE,
            ClientHello.FEATURE_STATE,
            ClientHello.FEATURE_DIAGNOSTICS,
            ClientHello.FEATURE_WAIT);

    private static volatile ClientControl active;

    private final String instanceId = UUID.randomUUID().toString();
    private final String modVersion = version("vitaminmcp-client");
    private final String minecraftVersion = version("minecraft");
    private final Path configFile = FabricLoader.getInstance().getConfigDir()
            .resolve(ModConfig.FILE_NAME).toAbsolutePath().normalize();
    private final ServerLink link = new ServerLink(configFile);
    private final GameInput keyboardAndMouse = new GameInput();
    private final InputRunner input = new InputRunner(keyboardAndMouse);
    private final CaptureQueue captures = new CaptureQueue(this, System::nanoTime);
    private final RecentUse use = new RecentUse(System::nanoTime);
    private final Terrain terrain = new Terrain();
    private final Diagnosis diagnosis = new Diagnosis(instanceId, link::stay, PrivateFolders.of(
            FabricLoader.getInstance().getGameDir(),
            System.getProperty("user.home"),
            System.getProperty("java.io.tmpdir")));
    private final ExecutorService writer = Executors.newSingleThreadExecutor(task -> {
        Thread thread = new Thread(task, "VitaminMCP-client-writer");
        thread.setDaemon(true);
        return thread;
    });

    private final boolean harness;

    private long frame;
    private String renderer;
    private boolean marksTitle;
    private Supplier<List<SlotArea>> drawnSlots = List::of;
    private volatile GameState state = GameState.STARTING;
    private volatile Place place = Place.STARTING;

    private ClientControl(boolean harness) {
        this.harness = harness;
    }

    static void start(boolean harness) throws IOException {
        start(harness, diagnosis -> LogTap.open(diagnosis));
    }

    static void start(boolean harness, Consumer<Diagnosis> log) throws IOException {
        ClientControl control = new ClientControl(harness);
        byte[] secret = new byte[TOKEN_BYTES];
        new SecureRandom().nextBytes(secret);
        String token = HexFormat.of().formatHex(secret);
        ControlServer server = new ControlServer(token, harness, control, INPUT_LIMIT);
        server.start();
        try {
            HandshakeKeeper handshake = new HandshakeKeeper(new ClientHandshake(control.instanceId, server.port(),
                    token, ClientWire.VERSION, control.modVersion, control.minecraftVersion));
            Runtime.getRuntime().addShutdownHook(new Thread(() -> remove(handshake), "VitaminMCP-client-exit"));
            handshake.write();
            Executors.newSingleThreadScheduledExecutor(
                            task -> Thread.ofPlatform().daemon().name("VitaminMCP-client-handshake").unstarted(task))
                    .scheduleWithFixedDelay(handshake::restore, 1, 1, TimeUnit.MINUTES);
        } catch (IOException | RuntimeException failure) {
            server.stop();
            throw failure;
        }
        active = control;
        try {
            log.accept(control.diagnosis);
        } catch (RuntimeException | LinkageError failure) {
            LOGGER.error("VitaminMCP cannot read the game's log. Diagnostics will hold no log lines and no problems "
                    + "that the game only logs; everything else works", failure);
        }
    }

    public static ClientControl active() {
        return active;
    }

    public void connecting(String host, int port) {
        link.connecting(host, port);
    }

    public void opened(Connection connection) {
        link.opened(connection);
    }

    public boolean onAllowedServer() {
        return link.onAllowedServer();
    }

    public Diagnosis diagnosis() {
        return diagnosis;
    }

    public boolean marksTitle() {
        return marksTitle;
    }

    public boolean ownsPing(long id) {
        return captures.ownsPing(id);
    }

    public void answered(long ping) {
        captures.answered(ping);
    }

    public void frameStarted() {
        Place now = link.look();
        frame = captures.frameStarted(now.allowed() && now.phase() == ClientPhase.PLAY ? link.playing() : null);
        drawnSlots = List::of;
        diagnosis.frameStarted();
    }

    public void frameDrawn() {
        if (captures.wantsSlots()) {
            drawnSlots = readNow(() -> ScreenReader.slots(Minecraft.getInstance().screen));
        }
    }

    static <T> Supplier<T> readNow(Supplier<T> reader) {
        try {
            T read = reader.get();
            return () -> read;
        } catch (RuntimeException | LinkageError failure) {
            return () -> {
                throw failure;
            };
        }
    }

    public void frameFinished() {
        boolean terrainReady = terrain.ready();
        place = link.look();
        if (harness || captures.waiting()) {
            state = observe(terrainReady);
            captures.frameFinished(state, place);
        }
        if (marksTitle != use.recent()) {
            marksTitle = !marksTitle;
            Minecraft.getInstance().updateTitle();
        }
    }

    private GameState observe(boolean terrainReady) {
        Minecraft minecraft = Minecraft.getInstance();
        if (renderer == null) {
            renderer = GameWindow.renderer();
        }
        return new GameState(
                minecraft.level != null && minecraft.player != null,
                GameWindow.describe(minecraft.screen),
                GameWindow.focused(),
                GameWindow.minimized(),
                minecraft.getOverlay() != null,
                terrainReady,
                Crosshair.block(),
                harness ? ScreenReader.hoveredSlot(minecraft.screen) : null,
                frame,
                renderer);
    }

    public void tick() {
        boolean running = input.running();
        input.tick();
        if (running && !input.running()) {
            Minecraft.getInstance().mouseHandler.setIgnoreFirstMove();
        }
    }

    public boolean holdsKey(int keyCode) {
        return keyboardAndMouse.holds(keyCode);
    }

    public boolean dropsMouseMove() {
        return !keyboardAndMouse.dispatching()
                && (input.running() || link.onAllowedServer() && !GameWindow.focused());
    }

    @Override
    public void authenticated() {
        use.used();
    }

    @Override
    public ClientHello hello() {
        link.access().refresh();
        Place now = place;
        return new ClientHello(
                ClientWire.VERSION,
                instanceId,
                modVersion,
                minecraftVersion,
                FEATURES,
                now.phase().wire(),
                now.visitNumber(),
                now.player(),
                now.server(),
                link.access().control());
    }

    @Override
    public Screenshot screenshot(ScreenshotRequest request) {
        boolean slots = request.annotate().equals(ScreenshotRequest.ANNOTATE_SLOTS);
        return whileAllowed(() -> captures.take(request.timeoutMillis(), slots));
    }

    @Override
    public ClientState look() {
        return whileAllowed(() -> captures.read(StateReader::read));
    }

    @Override
    public ClientDiagnostics diagnose(DiagnosticsQuery query) {
        if (query.cursor() != null && !query.cursor().instanceId().equals(instanceId)) {
            throw Refusal.badRequest("This cursor belongs to another game. Leave it out to read this one's log.");
        }
        return whileAllowed(() -> captures.read(now -> diagnosis.read(
                now, link.connection(), query, ScreenReader.disconnect(Minecraft.getInstance().screen))));
    }

    @Override
    public WaitReply await(WaitRequest request) {
        return whileAllowed(() -> switch (request.condition()) {
            case WaitRequest.SETTLED -> captures.settled(request.timeoutMillis());
            case WaitRequest.PACK_LOADED -> captures.await(request.timeoutMillis(), now -> Conditions.packsLoaded(
                    diagnosis.packs().statuses(link.connection()), now.state().reloading()));
            default -> captures.await(request.timeoutMillis(), now -> screenOpen(now, request.title()));
        });
    }

    private static Check screenOpen(Sighting now, String wanted) {
        Screen screen = Minecraft.getInstance().screen;
        return Conditions.screenOpen(
                screen == null ? null : screen.getTitle().getString(PlainText.LONGEST_READ),
                GameWindow.loadingTerrain(screen), now.place().phase(), wanted);
    }

    private <T> T whileAllowed(Supplier<T> answer) {
        return whileAllowed(link.access(), () -> place, this::refusal, answer);
    }

    static <T> T whileAllowed(
            ServerAccess access, Supplier<Place> place, Function<Place, Refusal> refusal, Supplier<T> answer) {
        requireAllowed(access, place, refusal);
        T found = answer.get();
        requireAllowed(access, place, refusal);
        return found;
    }

    private static void requireAllowed(
            ServerAccess access, Supplier<Place> place, Function<Place, Refusal> refusal) {
        access.refresh();
        Place now = place.get();
        if (!now.allowed()) {
            throw refusal.apply(now);
        }
    }

    @Override
    public GameState state() {
        return state;
    }

    @Override
    public CompletableFuture<InputOutcome> input(InputScript script) {
        CompletableFuture<Integer> run = input.submit(script);
        CompletableFuture<InputOutcome> outcome = run.thenApply(ticks -> {
            Minecraft minecraft = Minecraft.getInstance();
            return new InputOutcome(
                    ticks, GameWindow.describe(minecraft.screen), minecraft.mouseHandler.isMouseGrabbed());
        });
        outcome.whenComplete((ignored, failure) -> {
            if (outcome.isCancelled()) {
                run.cancel(false);
            }
        });
        return outcome;
    }

    @Override
    public String inOneLine(String text) {
        return diagnosis.inOneLine(text);
    }

    @Override
    public void quit() {
        Minecraft minecraft = Minecraft.getInstance();
        minecraft.execute(minecraft::stop);
    }

    @Override
    public void ping(long id) {
        link.playing().send(new ServerboundPingRequestPacket(id));
    }

    @Override
    public void grab(Capture capture, CompletableFuture<Screenshot> result) {
        FrameGrabber.grab(image -> writer.execute(() -> encode(image, capture, result)));
    }

    @Override
    public List<SlotArea> slots() {
        return drawnSlots.get();
    }

    @Override
    public Refusal refusal(Place refused) {
        return new Refusal(ClientError.SERVER_NOT_ALLOWED, refused.visit() != null ? reason(refused.visit())
                : refused.phase() == ClientPhase.DISCONNECTED
                        ? "The game could not connect to the server. Check that the server is running, then join it."
                        : "The game is not showing a server. Join one that allowed-servers in " + configFile
                                + " lists.");
    }

    private String reason(Visit visit) {
        return switch (visit.access()) {
            case NOT_LISTED -> {
                LOGGER.warn("Refused a request. To let VitaminMCP see this server, add {} to allowed-servers in {}.",
                        visit.address(), configFile);
                yield "This server is not in allowed-servers. Add it in " + configFile
                        + "; the game log names the address.";
            }
            case RELAYED -> {
                LOGGER.warn("Refused a request because the game dialed {} but is connected to {}.",
                        visit.dialed(), visit.remote());
                yield "The game is not connected straight to the server it dialed. Something such as a proxy mod "
                        + "relays the connection, so it cannot be told which server this is. Join without the relay "
                        + "and try again.";
            }
            case NAME_UNKNOWN -> {
                LOGGER.warn("Refused a request about {} because a name in allowed-servers in {} has no known address.",
                        visit.address(), configFile);
                yield "A host name in allowed-servers could not be looked up, so it cannot be told whether it is this "
                        + "server. Check that name in " + configFile + " and the network, then try again; the game log "
                        + "has the name.";
            }
            case LIST_UNREADABLE -> {
                LOGGER.warn("Refused a request because {} could not be read.", configFile);
                yield "The list of allowed servers in " + configFile + " could not be read. Check that the file "
                        + "exists, close any program that has it open, then try again; the game log has the reason.";
            }
            case LOOKING_UP, ALLOWED -> "The host names in allowed-servers are still being looked up, so it is not "
                    + "known yet whether one of them is this server. Try again in a few seconds.";
        };
    }

    private static void encode(NativeImage image, Capture capture, CompletableFuture<Screenshot> result) {
        try (image) {
            Screenshot screenshot = capture.screenshot(Png.encode(image), image.getWidth(), image.getHeight());
            if (result.complete(screenshot)) {
                LOGGER.info("VitaminMCP took a screenshot: {}x{}, frame {}, {}", screenshot.width(),
                        screenshot.height(), screenshot.frame(), screenshot.settled() ? "settled" : "not settled");
            }
        } catch (IOException | RuntimeException failure) {
            result.completeExceptionally(failure);
        }
    }

    private static void remove(HandshakeKeeper handshake) {
        try {
            handshake.remove();
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }

    private static String version(String mod) {
        return FabricLoader.getInstance().getModContainer(mod).orElseThrow()
                .getMetadata().getVersion().getFriendlyString();
    }
}
