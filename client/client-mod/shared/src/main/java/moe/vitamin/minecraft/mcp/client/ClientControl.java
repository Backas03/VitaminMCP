package moe.vitamin.minecraft.mcp.client;

import com.mojang.blaze3d.platform.NativeImage;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.Queue;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.BooleanSupplier;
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
import moe.vitamin.minecraft.mcp.client.capture.Sighting;
import moe.vitamin.minecraft.mcp.client.capture.View;
import moe.vitamin.minecraft.mcp.client.control.ControlServer;
import moe.vitamin.minecraft.mcp.client.control.GameControl;
import moe.vitamin.minecraft.mcp.client.control.GameState;
import moe.vitamin.minecraft.mcp.client.control.HandshakeKeeper;
import moe.vitamin.minecraft.mcp.client.control.InUse;
import moe.vitamin.minecraft.mcp.client.control.RecentUse;
import moe.vitamin.minecraft.mcp.client.control.Refusal;
import moe.vitamin.minecraft.mcp.client.control.WindowPicture;
import moe.vitamin.minecraft.mcp.client.diagnostics.Diagnosis;
import moe.vitamin.minecraft.mcp.client.diagnostics.LogTap;
import moe.vitamin.minecraft.mcp.client.diagnostics.PrivateFolders;
import moe.vitamin.minecraft.mcp.client.game.Attention;
import moe.vitamin.minecraft.mcp.client.game.Border;
import moe.vitamin.minecraft.mcp.client.game.Crosshair;
import moe.vitamin.minecraft.mcp.client.game.CursorGrab;
import moe.vitamin.minecraft.mcp.client.game.DrawnView;
import moe.vitamin.minecraft.mcp.client.game.FrameGrabber;
import moe.vitamin.minecraft.mcp.client.game.FrameTap;
import moe.vitamin.minecraft.mcp.client.game.GameHands;
import moe.vitamin.minecraft.mcp.client.game.GameWindow;
import moe.vitamin.minecraft.mcp.client.game.GraphicsCard;
import moe.vitamin.minecraft.mcp.client.game.KeptPicture;
import moe.vitamin.minecraft.mcp.client.game.Png;
import moe.vitamin.minecraft.mcp.client.game.Rejoin;
import moe.vitamin.minecraft.mcp.client.game.ScreenReader;
import moe.vitamin.minecraft.mcp.client.game.ServerJoin;
import moe.vitamin.minecraft.mcp.client.game.ServerLink;
import moe.vitamin.minecraft.mcp.client.game.ServerWay;
import moe.vitamin.minecraft.mcp.client.game.StateReader;
import moe.vitamin.minecraft.mcp.client.game.Terrain;
import moe.vitamin.minecraft.mcp.client.input.HumanInput;
import moe.vitamin.minecraft.mcp.client.input.InputOrder;
import moe.vitamin.minecraft.mcp.client.input.InputOutcome;
import moe.vitamin.minecraft.mcp.client.input.InputRunner;
import moe.vitamin.minecraft.mcp.client.input.InputScript;
import moe.vitamin.minecraft.mcp.client.input.RunReport;
import moe.vitamin.minecraft.mcp.client.launch.LaunchedGame;
import moe.vitamin.minecraft.mcp.client.record.Recorder;
import moe.vitamin.minecraft.mcp.contract.client.ActRelease;
import moe.vitamin.minecraft.mcp.contract.client.ActRequest;
import moe.vitamin.minecraft.mcp.contract.client.ActResult;
import moe.vitamin.minecraft.mcp.contract.client.ActStep;
import moe.vitamin.minecraft.mcp.contract.client.ClientDiagnostics;
import moe.vitamin.minecraft.mcp.contract.client.ClientError;
import moe.vitamin.minecraft.mcp.contract.client.ClientHandshake;
import moe.vitamin.minecraft.mcp.contract.client.ClientHello;
import moe.vitamin.minecraft.mcp.contract.client.ClientPhase;
import moe.vitamin.minecraft.mcp.contract.client.ClientState;
import moe.vitamin.minecraft.mcp.contract.client.ClientWire;
import moe.vitamin.minecraft.mcp.contract.client.DiagnosticsQuery;
import moe.vitamin.minecraft.mcp.contract.client.RecordRequest;
import moe.vitamin.minecraft.mcp.contract.client.Recording;
import moe.vitamin.minecraft.mcp.contract.client.RejoinReply;
import moe.vitamin.minecraft.mcp.contract.client.RejoinRequest;
import moe.vitamin.minecraft.mcp.contract.client.Screenshot;
import moe.vitamin.minecraft.mcp.contract.client.ScreenshotRequest;
import moe.vitamin.minecraft.mcp.contract.client.SlotArea;
import moe.vitamin.minecraft.mcp.contract.client.WaitReply;
import moe.vitamin.minecraft.mcp.contract.client.WaitRequest;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.core.BlockPos;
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
            ClientHello.FEATURE_WAIT,
            ClientHello.FEATURE_ACT,
            ClientHello.FEATURE_ACT_JOINING,
            ClientHello.FEATURE_RESIZE,
            ClientHello.FEATURE_PROXY_COMMAND,
            ClientHello.FEATURE_REJOIN,
            ClientHello.FEATURE_RECORD);
    private static final String RECENTLY_USED = " [VitaminMCP]";
    private static final String RECORDED = " [VitaminMCP is recording]";
    private static final String IN_CONTROL = " [VitaminMCP in control, Esc to stop]";
    private static final String RECORDED_IN_CONTROL = " [VitaminMCP in control and recording, Esc to stop both]";
    private static final int RELEASE_SECONDS = 5;
    private static final int GRACE_MILLIS = 5_000;
    private static final int LIST_MILLIS = 1_000;

    private static volatile ClientControl active;

    private final String instanceId = UUID.randomUUID().toString();
    private final String modVersion = version("vitaminmcp-client");
    private final String minecraftVersion = version("minecraft");
    private final Path configFile = FabricLoader.getInstance().getConfigDir()
            .resolve(ModConfig.FILE_NAME).toAbsolutePath().normalize();
    private final LaunchedGame launched = LaunchedGame.current();
    private final ServerLink link = new ServerLink(configFile, launched == null ? ModConfig::load : launched::config);
    private final GameHands hands = new GameHands(
            GameHands::heldInWindow, button -> this.human.holding(button), System::nanoTime,
            command -> link.playing().sendCommand(command));
    private final InputRunner input = new InputRunner(hands, System::nanoTime);
    private final Rejoin rejoin = new Rejoin(new LeftServer(), System::nanoTime,
            task -> Thread.ofPlatform().daemon().name("VitaminMCP-client-rejoin").start(task));
    private final HumanInput human = new HumanInput(hands::taken,
            () -> this.view.changed() && Minecraft.getInstance().screen != null,
            () -> this.view.changed() && Minecraft.getInstance().screen instanceof AbstractContainerScreen<?> menu
                    && !(menu.getFocused() instanceof EditBox text && text.canConsumeInput()),
            this::escaped);
    private final CursorGrab cursor = new CursorGrab();
    private final CaptureQueue captures = new CaptureQueue(this, System::nanoTime);
    private final RecentUse use = new RecentUse(System::nanoTime);
    private final InUse inUse = new InUse(System::nanoTime);
    private final Border border = new Border();
    private final DrawnView view = new DrawnView();
    private final KeptPicture kept = new KeptPicture();
    private final Recorder recorder = new Recorder(new FrameTap(), () -> link.look().allowed(), System::nanoTime);
    private final Queue<CompletableFuture<WindowPicture>> windowPictures = new ConcurrentLinkedQueue<>();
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
    private String titleMark;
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
        LaunchedGame launched = control.launched;
        byte[] secret = new byte[TOKEN_BYTES];
        new SecureRandom().nextBytes(secret);
        String token = HexFormat.of().formatHex(secret);
        ControlServer server = new ControlServer(token, harness, control, INPUT_LIMIT);
        server.start();
        try {
            HandshakeKeeper handshake = control.keeper(new ClientHandshake(control.instanceId, server.port(),
                    token, ClientWire.VERSION, control.modVersion, control.minecraftVersion));
            Runtime.getRuntime().addShutdownHook(new Thread(() -> remove(handshake), "VitaminMCP-client-exit"));
            handshake.write();
            if (launched != null) {
                launched.ready(UUID.fromString(control.instanceId));
            }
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

    private HandshakeKeeper keeper(ClientHandshake handshake) {
        return launched == null ? new HandshakeKeeper(handshake) : new HandshakeKeeper(handshake, launched.home());
    }

    private boolean escaped() {
        rejoin.escaped();
        return input.escape(this::personStopped);
    }

    private void personStopped() {
        inUse.stopped();
        recorder.personStopped();
        if (launched != null) {
            launched.personStopped();
        }
    }

    public static ClientControl active() {
        return active;
    }

    public void connecting(ConnectScreen screen, ServerAddress address, ServerData server) {
        ServerWay way = new ServerWay(screen, address, server);
        link.connecting(way);
        rejoin.connecting(way);
    }

    public void opened(Connection connection) {
        link.opened(connection);
    }

    public void configurationStarted() {
        link.configurationStarted();
    }

    public boolean onAllowedServer() {
        return link.onAllowedServer();
    }

    public Diagnosis diagnosis() {
        return diagnosis;
    }

    public String titleMark() {
        return titleMark;
    }

    public boolean ownsPing(long id) {
        return captures.ownsPing(id);
    }

    public void answered(long ping) {
        captures.answered(ping);
    }

    public void frameStarted() {
        view.frameStarted();
        if (inputGoesOn()) {
            input.frame();
        }
        cursor.catchUp();
        Place now = seen();
        frame = captures.frameStarted(now.allowed() && now.phase() == ClientPhase.PLAY ? link.playing() : null);
        drawnSlots = List::of;
        diagnosis.frameStarted();
    }

    public void frameDrawn() {
        hands.frameDrawn();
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
        Place now = seen();
        if (harness || captures.waiting()) {
            state = observe(terrainReady);
            captures.frameFinished(state, now);
        }
        String mark = input.held() ? recorder.running() ? RECORDED_IN_CONTROL : IN_CONTROL
                : recorder.running() ? RECORDED : use.recent() ? RECENTLY_USED : null;
        if (!Objects.equals(mark, titleMark)) {
            titleMark = mark;
            Minecraft.getInstance().updateTitle();
        }
    }

    public int guiScale(int chosen) {
        return view.guiScale(chosen);
    }

    public void beforeFlip() {
        if (view.changed()) {
            kept.show();
        } else if (captures.wantsView()) {
            kept.keep();
        } else {
            kept.forget();
        }
        recorder.beforeFlip();
        boolean recorded = recorder.running();
        if (recorded) {
            Attention.keep();
        }
        border.draw(inUse.glow(input.held(), recorded, place.allowed()), recorded);
        for (CompletableFuture<WindowPicture> asked = windowPictures.poll(); asked != null;
                asked = windowPictures.poll()) {
            asked.complete(Border.picture(view.width(), view.height(), DrawnView.guiScale()));
        }
    }

    private GameState observe(boolean terrainReady) {
        Minecraft minecraft = Minecraft.getInstance();
        if (renderer == null) {
            renderer = GraphicsCard.name();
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
        if (launched != null) {
            launched.stopWith(() -> Minecraft.getInstance().stop());
            if (Minecraft.getInstance().screen instanceof TitleScreen) {
                launched.join(ServerJoin::to);
            }
        }
        if (inputGoesOn()) {
            input.tick();
            rejoin.tick(seen());
        }
    }

    private Place seen() {
        Minecraft minecraft = Minecraft.getInstance();
        Place now = link.look();
        place = now;
        rejoin.seen(now, ServerLink.kind(minecraft.screen), minecraft.level != null && minecraft.player != null,
                link.trip());
        return now;
    }

    private boolean inputGoesOn() {
        return !view.changed() || GameWindow.minimized();
    }

    public boolean layingOut() {
        return view.layingOut();
    }

    public void blockBroken(BlockPos position) {
        hands.blockBroken(position);
    }

    public boolean answersKeys() {
        return hands.taken();
    }

    public boolean holdsKey(int keyCode) {
        return hands.holds(keyCode);
    }

    public boolean dropsHumanInput() {
        return !hands.dispatching() && human.dropped();
    }

    public boolean dropsScroll() {
        return !hands.dispatching() && human.dropsScroll();
    }

    public boolean dropsKey(int key, int action) {
        return !hands.dispatching() && human.dropsKey(key, action);
    }

    public boolean dropsButton(int button, int action) {
        return !hands.dispatching() && human.dropsButton(button, action);
    }

    public boolean dropsMouseMove() {
        return !hands.dispatching() && (hands.taken() || link.onAllowedServer() && !GameWindow.focused());
    }

    public boolean postponesCursor(int mode, double x, double y) {
        return cursor.postpone(
                (hands.taken() || link.onAllowedServer()) && !GameWindow.focused(), mode, x, y);
    }

    public boolean refusesToOpen(URI address) {
        return hands.refusesToOpen(address);
    }

    public boolean ownsClipboard() {
        return hands.taken();
    }

    public String clipboard() {
        return hands.clipboard();
    }

    public void copy(String text) {
        hands.copy(text);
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
        View other = request.resized() ? new View(request.width(), request.height(), request.guiScale()) : null;
        return whileAllowed(() -> captures.take(request.timeoutMillis(), slots, other));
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
                ScreenReader.title(screen),
                GameWindow.loadingTerrain(screen), now.place().phase(), wanted);
    }

    private <T> T whileAllowed(Supplier<T> answer) {
        return whileAllowed(link.access(), () -> place, this::refusal, () -> inUse.during(answer));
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
    public ActResult act(ActRequest request) {
        long arrivedAt = System.nanoTime();
        link.access().refresh();
        Refusal barred = barred(place, request);
        if (barred != null) {
            throw barred;
        }
        CompletableFuture<RunReport> run = input.submit(new InputOrder(request.holder(), request.holdMillis(),
                arrivedAt, request.steps(), request.width(), request.height(), () -> interruption(request),
                () -> timeIsOver(link.look(), request), request.joining() ? null : captures::synced));
        LOGGER.info("VitaminMCP takes the keyboard and mouse for {} steps. Press Esc to stop it.",
                request.steps().size());
        run.thenAccept(ClientControl::logEnd);
        return result(request, finished(run, arrivedAt, ActRequest.MAX_MILLIS, "The game stopped responding, so it is "
                + "not known what the steps did. Every key is released as soon as it responds again."));
    }

    @Override
    public RejoinReply rejoin(RejoinRequest request) {
        long arrivedAt = System.nanoTime();
        link.access().refresh();
        if (!link.access().control()) {
            throw controlOff();
        }
        CompletableFuture<Rejoin.End> run = rejoin.begin(request, arrivedAt, place, input);
        LOGGER.info("VitaminMCP is joining the server again. Press Esc to stop it.");
        run.whenComplete((end, failure) -> LOGGER.info("VitaminMCP gave the controls back after joining: {}",
                failure instanceof Refusal refusal ? refusal.code() : end.joined() ? "in the world" : "no world yet"));
        Rejoin.End end = finished(run, arrivedAt, request.timeoutMillis(), "The game stopped responding, so it is not "
                + "known whether it joined the server. Look at it again when it responds.");
        link.access().refresh();
        if (end.place().visit() != null && !end.place().allowed()) {
            throw refusal(end.place());
        }
        return new RejoinReply(end.joined(), TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - arrivedAt),
                end.place().phase().wire(), end.place().visitNumber(), end.place().server(), end.screen(),
                end.reason());
    }

    @Override
    public Recording record(RecordRequest request) {
        Recording started = whileAllowed(() -> {
            Refusal stopped = input.stopped();
            if (stopped != null) {
                throw stopped;
            }
            return recorder.start(request.maxMillis());
        });
        Thread.ofPlatform().daemon().name("VitaminMCP-client-recording").start(this::watchTheList);
        return started;
    }

    private void watchTheList() {
        try {
            while (recorder.running()) {
                Thread.sleep(LIST_MILLIS);
                link.access().refresh();
            }
        } catch (InterruptedException shuttingDown) {
            Thread.currentThread().interrupt();
        }
    }

    @Override
    public Recording stopRecording(String id) {
        return recorder.stop(id);
    }

    @Override
    public Recorder.Reel recorded(String id) {
        return recorder.reel(id);
    }

    private ActResult result(ActRequest request, RunReport report) {
        Throwable failure = report.failure();
        if (failure instanceof Refusal refusal) {
            throw refusal.after(report.ticks(), report.results());
        }
        if (failure != null) {
            LOGGER.error("The input failed {}", report.position(), failure);
            throw new Refusal(ClientError.INTERNAL, "The mod failed " + report.position() + ": "
                    + inOneLine(failure.toString()) + ". The game log has the details.")
                    .after(report.ticks(), report.results());
        }
        boolean looked = request.steps().stream().anyMatch(step -> step instanceof ActStep.Look
                || step instanceof ActStep.LookBlock || step instanceof ActStep.LookEntity);
        return new ActResult(report.ticks(), place.phase().wire(), request.visit(), report.synced(),
                report.synced() ? null
                        : request.joining() ? Screenshot.SKIPPED_NOT_IN_PLAY : Screenshot.SKIPPED_NO_REPLY,
                report.screen(), report.results(),
                looked ? List.of(ActResult.SHORTCUT_LOOK) : List.of());
    }

    private <T> T finished(CompletableFuture<T> run, long arrivedAt, int limitMillis, String late) {
        long latest = arrivedAt + TimeUnit.MILLISECONDS.toNanos(limitMillis + GRACE_MILLIS);
        while (true) {
            link.access().refresh();
            try {
                return run.get(1, TimeUnit.SECONDS);
            } catch (TimeoutException running) {
                if (System.nanoTime() - latest >= 0) {
                    throw new Refusal(ClientError.TIMEOUT, late);
                }
            } catch (ExecutionException failure) {
                throw failure.getCause() instanceof Refusal refusal
                        ? refusal : new IllegalStateException(failure.getCause());
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new Refusal(ClientError.TIMEOUT, "The game is shutting down.");
            }
        }
    }

    private static void logEnd(RunReport report) {
        LOGGER.info("VitaminMCP gave the keyboard and mouse back after {} ticks and {} steps: {}", report.ticks(),
                report.results().size(), report.failure() == null ? "done"
                        : report.failure() instanceof Refusal refusal ? refusal.code() : ClientError.INTERNAL.wire());
    }

    private Refusal interruption(ActRequest request) {
        Refusal barred = interruption(link.look(), request);
        return barred != null || !GameWindow.minimized() ? barred : new Refusal(ClientError.NOT_RENDERING,
                "The game window is minimized. Restore the window and try again.");
    }

    Refusal interruption(Place now, ActRequest request) {
        return barred(now, hasJoined(now, request) ? null : elsewhere(now, request), request);
    }

    static Refusal timeIsOver(Place now, ActRequest request) {
        return hasJoined(now, request) ? elsewhere(now, request) : null;
    }

    Refusal barred(Place now, ActRequest request) {
        return barred(now, elsewhere(now, request), request);
    }

    private Refusal barred(Place now, Refusal elsewhere, ActRequest request) {
        if (!now.allowed()) {
            return refusal(now);
        }
        if (!link.access().control()) {
            return controlOff();
        }
        return elsewhere == null ? unlisted(request) : elsewhere;
    }

    private Refusal unlisted(ActRequest request) {
        List<String> listed = link.access().proxyCommands();
        if (request.steps().stream().noneMatch(step ->
                step instanceof ActStep.ProxyCommand command && !listed.contains(command.command()))) {
            return null;
        }
        return new Refusal(ClientError.COMMAND_NOT_LISTED, launched == null
                ? "This command is not in proxy-commands. Only the person at the game may add it, in " + configFile
                        + ". Listed: " + (listed.isEmpty() ? "none" : String.join(", ", listed)) + "."
                : "This command is not in proxy-commands, and a game that VitaminMCP started has none. Listed: none.");
    }

    private Refusal controlOff() {
        return new Refusal(ClientError.CONTROL_DISABLED,
                launched == null
                        ? "Control is off in this game. Only the person at the game may turn it on, with control=true in "
                                + configFile + ". Ask them, and do not change it yourself."
                        : "Control is off in this game, which VitaminMCP started. VitaminMCP decides this when it starts "
                                + "a game: the person must have started VitaminMCP with VITAMINMCP_CLIENT_CONTROL=true, "
                                + "and no VitaminMCP instance may have control=false in its " + ModConfig.FILE_NAME
                                + ". A change counts from the next game that it starts; only the file of this game, "
                                + configFile + ", is also looked at while the game runs. Ask the person, and do not "
                                + "change it yourself.");
    }

    static Refusal elsewhere(Place now, ActRequest request) {
        ClientPhase wanted = request.joining() ? ClientPhase.CONFIGURATION : ClientPhase.PLAY;
        if (now.phase() == wanted && now.visitNumber() == request.visit()) {
            return null;
        }
        if (hasJoined(now, request)) {
            return new Refusal(ClientError.CANCELLED, "The player is in the world of the server now, and these steps "
                    + "were for the time before that. Look at the game again before going on.");
        }
        return new Refusal(ClientError.CANCELLED, now.visitNumber() == request.visit()
                ? "The player is not in the world of the server now; the phase is " + now.phase().wire() + "."
                : "The game has joined a server again since the visit this request names. Check which server and "
                        + "player it is before going on.");
    }

    static boolean hasJoined(Place now, ActRequest request) {
        return request.joining() && now.phase() == ClientPhase.PLAY && now.visitNumber() == request.visit() + 1;
    }

    @Override
    public void release(ActRelease request) {
        try {
            input.release(request.holder()).get(RELEASE_SECONDS, TimeUnit.SECONDS);
        } catch (TimeoutException late) {
            throw new Refusal(ClientError.TIMEOUT, "The game did not respond for " + RELEASE_SECONDS
                    + " seconds, so its keys may still be held. It releases them as soon as it responds, and this "
                    + "holder presses nothing more.");
        } catch (ExecutionException failure) {
            throw new IllegalStateException(failure.getCause());
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new Refusal(ClientError.TIMEOUT, "The game is shutting down.");
        }
    }

    @Override
    public GameState state() {
        return state;
    }

    @Override
    public CompletableFuture<InputOutcome> input(InputScript script) {
        CompletableFuture<RunReport> run = input.submit(new InputOrder(UUID.randomUUID().toString(), 0,
                System.nanoTime(), script.steps(), null, null, () -> null, () -> null, null));
        CompletableFuture<InputOutcome> outcome = run.thenApply(report -> {
            if (report.failure() != null) {
                throw report.failure() instanceof Refusal refusal
                        ? refusal
                        : Refusal.conflict("input_failed", report.position() + ": " + report.failure());
            }
            Minecraft minecraft = Minecraft.getInstance();
            return new InputOutcome(
                    report.ticks(), GameWindow.describe(minecraft.screen), minecraft.mouseHandler.isMouseGrabbed());
        });
        outcome.whenComplete((ignored, failure) -> {
            if (outcome.isCancelled()) {
                run.cancel(false);
            }
        });
        return outcome;
    }

    @Override
    public CompletableFuture<WindowPicture> window() {
        CompletableFuture<WindowPicture> picture = new CompletableFuture<>();
        windowPictures.add(picture);
        return picture;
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
        int guiScale = DrawnView.guiScale();
        FrameGrabber.grab(image -> writer.execute(() -> encode(image, guiScale, capture, result)));
    }

    @Override
    public boolean free() {
        return !input.running() && (Minecraft.getInstance().screen == null || !GameHands.anyHeldInWindow());
    }

    @Override
    public void show(View other) {
        view.change(other);
    }

    @Override
    public boolean shown() {
        return view.shown();
    }

    @Override
    public List<SlotArea> slots() {
        return drawnSlots.get();
    }

    @Override
    public Refusal refusal(Place refused) {
        return new Refusal(ClientError.SERVER_NOT_ALLOWED, refused.visit() != null ? reason(refused.visit())
                : refused.phase() == ClientPhase.DISCONNECTED
                        ? "The game could not connect to the server. Check that the server is running, then "
                                + "ask the person at the game to join it."
                        : "The game is not showing a server. Ask the person at the game to join one that "
                                + "allowed-servers in " + configFile + " lists.");
    }

    private String reason(Visit visit) {
        return switch (visit.access()) {
            case NOT_LISTED -> {
                LOGGER.warn("Refused a request. To let VitaminMCP see this server, add {} to allowed-servers in {}.",
                        visit.address(), configFile);
                yield "This server is not in allowed-servers. Only the person at the game may add it, in " + configFile
                        + "; the game log names the address. Ask them, and do not change it yourself.";
            }
            case RELAYED -> {
                LOGGER.warn("Refused a request because the game dialed {} but is connected to {}.",
                        visit.dialed(), visit.remote());
                yield "The game is not connected straight to the server it dialed. Something such as a proxy mod "
                        + "relays the connection, so it cannot be told which server this is. Ask the person at "
                        + "the game to join without the relay.";
            }
            case NAME_UNKNOWN -> {
                LOGGER.warn("Refused a request about {} because a name in allowed-servers in {} has no known address.",
                        visit.address(), configFile);
                yield "A host name in allowed-servers could not be looked up, so it cannot be told whether it is this "
                        + "server. Ask the person at the game to check that name in " + configFile + " and the "
                        + "network, and do not change it yourself; the game log has the name.";
            }
            case LIST_UNREADABLE -> {
                LOGGER.warn("Refused a request because {} could not be read.", configFile);
                yield "The list of allowed servers in " + configFile + " could not be read. Ask the person at "
                        + "the game to check that the file exists and that no program has it open, and do not change "
                        + "it yourself; the game log has the reason.";
            }
            case LOOKING_UP, ALLOWED -> "The host names in allowed-servers are still being looked up, so it is not "
                    + "known yet whether one of them is this server. Try again in a few seconds.";
        };
    }

    private static void encode(
            NativeImage image, int guiScale, Capture capture, CompletableFuture<Screenshot> result) {
        try (image) {
            Screenshot screenshot = capture.screenshot(
                    Png.encode(image), image.getWidth(), image.getHeight(), guiScale);
            if (result.complete(screenshot)) {
                LOGGER.info("VitaminMCP took a screenshot: {}x{}, frame {}, {}", screenshot.width(),
                        screenshot.height(), screenshot.frame(), screenshot.settled() ? "settled" : "not settled");
            }
        } catch (IOException | RuntimeException | Error failure) {
            result.completeExceptionally(failure);
        }
    }

    private final class LeftServer implements Rejoin.Game {

        @Override
        public Supplier<Refusal> permission(InetSocketAddress server) {
            link.access().reread();
            BooleanSupplier allowed = link.access().permission(server);
            return () -> allowed.getAsBoolean() ? null : new Refusal(ClientError.SERVER_NOT_ALLOWED,
                    "That server is not in allowed-servers. Only the person at the game may add it, in " + configFile
                            + ". Ask them, and do not change it yourself.");
        }

        @Override
        public Refusal controlOff() {
            return link.access().control() ? null : ClientControl.this.controlOff();
        }

        @Override
        public String screen() {
            return shown(hands::screenTitle);
        }

        @Override
        public String reason() {
            return shown(() -> {
                String reason = ScreenReader.disconnect(Minecraft.getInstance().screen);
                return reason == null ? null : diagnosis.inOneLine(reason);
            });
        }

        private static String shown(Supplier<String> text) {
            try {
                return text.get();
            } catch (RuntimeException | LinkageError brokenScreen) {
                return null;
            }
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
