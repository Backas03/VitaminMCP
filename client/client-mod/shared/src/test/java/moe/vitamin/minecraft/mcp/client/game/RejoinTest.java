package moe.vitamin.minecraft.mcp.client.game;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.common.net.InetAddresses;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;
import moe.vitamin.minecraft.mcp.client.access.Place;
import moe.vitamin.minecraft.mcp.client.access.Place.ScreenKind;
import moe.vitamin.minecraft.mcp.client.access.ServerAccess;
import moe.vitamin.minecraft.mcp.client.access.Visit;
import moe.vitamin.minecraft.mcp.client.control.Refusal;
import moe.vitamin.minecraft.mcp.client.game.Rejoin.Cause;
import moe.vitamin.minecraft.mcp.client.input.InputRunner;
import moe.vitamin.minecraft.mcp.contract.client.ClientError;
import moe.vitamin.minecraft.mcp.contract.client.ClientPhase;
import moe.vitamin.minecraft.mcp.contract.client.RejoinRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class RejoinTest {

    private static final String HOLDER = "f3c1c7de-2d0f-4c0e-8f3a-1b1f7d0f9a20";
    private static final String OTHER = "aaaaaaaa-2d0f-4c0e-8f3a-1b1f7d0f9a20";
    private static final InetSocketAddress SERVER = server("127.0.0.1", 25577);
    private static final String ADDRESS = "127.0.0.1:25577";
    private static final int WAIT = 20_000;

    @TempDir
    Path folder;

    private final AtomicLong nanos = new AtomicLong(Long.MAX_VALUE - TimeUnit.SECONDS.toNanos(3));
    private final Queue<Runnable> lookups = new ArrayDeque<>();
    private final List<String> did = new ArrayList<>();
    private final Around game = new Around();
    private final InputRunner input = new InputRunner(null, nanos::get);
    private final Rejoin rejoin = new Rejoin(game, nanos::get, lookups::add);
    private final Road way = new Road("");
    private Visit visit;
    private Place now;
    private long visits = 3;

    @BeforeEach
    void playOnTheServer() throws IOException {
        Path list = Files.writeString(folder.resolve("list"), "allowed-servers=127.0.0.1\n");
        visit = new ServerAccess(list, name -> List.of(), Runnable::run).enter(SERVER, SERVER);
        play();
    }

    @Test
    void joinsTheServerThatTheConnectionWasLostTo() {
        lose(false);
        CompletableFuture<Rejoin.End> end = begin(3, 900_000);
        assertTrue(input.held());
        assertTrue(input.running());
        rejoin.tick(now);
        assertEquals(List.of(), did);
        lookUp();
        assertEquals(List.of("look up"), did);
        rejoin.tick(now);
        assertEquals(List.of("look up", "connect " + SERVER), did);
        configure();
        rejoin.tick(now);
        assertFalse(end.isDone());
        play();
        assertEquals(new Rejoin.End(true, now, "Shop", null), ended(end));
        assertEquals(5, now.visitNumber());
        assertFalse(input.held());
        assertFalse(input.running());
        rejoin.tick(now);
        assertEquals(2, did.size());
    }

    @Test
    void refusesWhileTheGameIsOnAServer() {
        assertEquals("bad_request", refused(3, ADDRESS, 0).code());
        assertFalse(input.running());
    }

    @Test
    void refusesAnotherVisitAndAnotherAddress() {
        show(ClientPhase.DISCONNECTED, ScreenKind.DISCONNECTED, new Rejoin.Trip(null, false, Cause.UNREACHED));
        assertEquals("not_paired", refused(3, ADDRESS, 0).code());
        lose(false);
        assertEquals("not_paired", refused(2, ADDRESS, 0).code());
        assertEquals("not_paired", refused(4, ADDRESS, 0).code());
        for (String other : List.of("127.0.0.1:25565", "localhost:25577", "192.0.2.7:25577")) {
            assertEquals("not_paired", refused(3, other, 0).code(), other);
        }
        assertEquals(0, lookups.size());
        begin(3, 0);
    }

    @Test
    void doesNotBringBackAPlayerWhoWentOnToAnotherServer() {
        lose(false);
        rejoin.connecting(new Road("other "));
        visits += 2;
        play();
        lose(false);
        assertEquals("not_paired", refused(3, ADDRESS, 0).code());
        assertEquals(0, lookups.size());
    }

    @Test
    void doesNotJoinAfterADisconnectBeforeTheWorld() {
        visits++;
        show(ClientPhase.CONFIGURATION, ScreenKind.CONNECTING, new Rejoin.Trip(way, false, Cause.LEFT));
        show(ClientPhase.DISCONNECTED, ScreenKind.DISCONNECTED, new Rejoin.Trip(way, false, Cause.KICKED));
        assertEquals("not_paired", refused(4, ADDRESS, 0).code());
        assertEquals("not_paired", refused(3, ADDRESS, 0).code());
    }

    @Test
    void joinsAfterAMessageOnlyWhenTheServerStartedSince() {
        lose(true);
        pass(10_000);
        for (long uptime : new long[] {10_000, 10_001, Long.MAX_VALUE}) {
            assertEquals("not_restarted", refused(3, ADDRESS, uptime).code());
        }
        assertEquals(0, lookups.size());
        assertFalse(input.held());
        begin(3, 9_999);
    }

    @Test
    void measuresTheRestartWhenTheRequestArrives() {
        lose(true);
        pass(10_000);
        CompletableFuture<Rejoin.End> end = begin(3, 9_999);
        pass(4_000);
        lookUp();
        rejoin.tick(now);
        assertFalse(end.isDone());
        assertEquals(2, did.size());
    }

    @Test
    void aDisconnectThatTheGameMadeItselfCountsAsLeftByThePerson() {
        end(true, Cause.LEFT);
        assertEquals("cancelled", refused(3, ADDRESS, 0).code());
        end(true, Cause.LEFT);
        pass(600_000);
        assertEquals("cancelled", refused(3, ADDRESS, 0).code());
        assertEquals(0, lookups.size());

        visits += 2;
        play();
        lose(false);
        begin(visits, 0);
    }

    @Test
    void aDisconnectThatTheGameMadeItselfEndsTheAttemptAndTheRightToAnother() {
        lose(false);
        CompletableFuture<Rejoin.End> end = begin(3, 0);
        connect();
        configure();
        end(false, Cause.LEFT);
        assertEquals("cancelled", refusal(end).code());
        assertFalse(input.held());
        pass(5_000);
        assertEquals("cancelled", refused(3, ADDRESS, 0).code());
        assertEquals("not_paired", refused(visits, ADDRESS, 0).code());
        assertEquals(2, did.size());
    }

    @Test
    void anAttemptThatLosesItsConnectionMayBeRepeated() {
        lose(false);
        CompletableFuture<Rejoin.End> end = begin(3, 0);
        connect();
        configure();
        end(false, Cause.LOST);
        assertFalse(ended(end).joined());
        pass(5_000);
        begin(3, 0);
    }

    @Test
    void waitsUntilItIsKnownWhyTheConnectionEnded() {
        end(true, Cause.UNKNOWN);
        assertEquals("not_paired", refused(3, ADDRESS, 0).code());
        lose(false);
        CompletableFuture<Rejoin.End> end = begin(3, 0);
        connect();
        end(false, Cause.UNKNOWN);
        assertFalse(end.isDone());
        end(false, Cause.LEFT);
        assertEquals("cancelled", refusal(end).code());
    }

    @Test
    void nothingIsRepeatedWhileItIsUnknownWhyAnAttemptEnded() {
        lose(false);
        CompletableFuture<Rejoin.End> end = begin(3, 0);
        connect();
        end(false, Cause.UNKNOWN);
        pass(600_000);
        rejoin.tick(now);
        assertFalse(ended(end).joined());
        end(false, Cause.UNKNOWN);
        pass(5_000);
        assertEquals("busy", refused(3, ADDRESS, 0).code());
    }

    @Test
    void escOnTheDisconnectScreenCountsAsLeavingIt() {
        lose(false);
        assertFalse(escape());
        lose(false);
        assertEquals("cancelled", refused(3, ADDRESS, 0).code());
        pass(600_000);
        assertEquals("cancelled", refused(3, ADDRESS, 0).code());
        assertEquals(0, lookups.size());

        visits += 2;
        play();
        lose(false);
        begin(visits, 0);
    }

    @Test
    void anAttemptThatIsRefusedDoesNotCountAsANewDisconnect() {
        lose(true);
        pass(10_000);
        CompletableFuture<Rejoin.End> first = begin(3, 5_000);
        connect();
        game.reason = "The server is still starting";
        show(ClientPhase.DISCONNECTED, ScreenKind.DISCONNECTED, new Rejoin.Trip(way, false, Cause.KICKED));
        assertEquals(new Rejoin.End(false, now, "Shop", "The server is still starting"), ended(first));
        assertFalse(input.held());
        assertEquals(4, now.visitNumber());

        assertEquals("not_paired", refused(4, ADDRESS, 0).code());
        pass(5_000);
        assertEquals("not_restarted", refused(3, ADDRESS, 15_000).code());
        CompletableFuture<Rejoin.End> second = begin(3, 10_000);
        connect();
        play();
        assertTrue(ended(second).joined());
    }

    @Test
    void aServerThatIsDownCanBeTriedAgain() {
        lose(false);
        CompletableFuture<Rejoin.End> first = begin(3, 0);
        connect();
        game.reason = "Connection refused: getsockopt";
        now = new Place(ClientPhase.DISCONNECTED, visits, null, null, null);
        rejoin.seen(now, ScreenKind.DISCONNECTED, false, new Rejoin.Trip(null, false, Cause.UNREACHED));
        assertEquals(new Rejoin.End(false, now, "Shop", game.reason), ended(first));
        pass(5_000);
        begin(3, 0);
    }

    @Test
    void waitsFiveSecondsBetweenAttempts() {
        lose(false);
        begin(3, 0);
        connect();
        pass(2_000);
        fail();
        pass(1_500);
        Refusal soon = refused(3, ADDRESS, 0);
        assertEquals("busy", soon.code());
        assertTrue(soon.getMessage().contains("Try again in 4 seconds."), soon.getMessage());
        pass(3_499);
        assertEquals("busy", refused(3, ADDRESS, 0).code());
        pass(1);
        begin(3, 0);
    }

    @Test
    void waitsFiveSecondsAlsoWhenTheWorldWasReachedInBetween() {
        lose(false);
        begin(3, 0);
        connect();
        visits++;
        play();
        lose(false);
        assertEquals("busy", refused(visits, ADDRESS, 0).code());
        pass(5_000);
        begin(visits, 0);
    }

    @Test
    void givesUpAfterFiveAttemptsWithoutAWorld() {
        lose(false);
        for (int attempt = 0; attempt < Rejoin.MOST_ATTEMPTS; attempt++) {
            begin(3, 0);
            connect();
            fail();
            pass(5_000);
        }
        assertEquals("cancelled", refused(3, ADDRESS, 0).code());
        pass(600_000);
        assertEquals("cancelled", refused(3, ADDRESS, 0).code());
        assertEquals(0, lookups.size());

        visits++;
        play();
        lose(false);
        begin(visits, 0);
    }

    @Test
    void thePersonWinsWhoLeftTheDisconnectScreen() {
        lose(false);
        show(ClientPhase.TITLE, ScreenKind.MENU, new Rejoin.Trip(null, false, Cause.UNREACHED));
        assertEquals("cancelled", refused(3, ADDRESS, 0).code());
        now = new Place(ClientPhase.DISCONNECTED, visits, null, visit, null);
        rejoin.seen(now, ScreenKind.DISCONNECTED, false, new Rejoin.Trip(way, true, Cause.LOST));
        assertEquals("cancelled", refused(3, ADDRESS, 0).code());
        assertEquals(0, lookups.size());
    }

    @Test
    void thePersonWinsWhoLeavesWhileTheAddressIsLookedUp() {
        lose(false);
        CompletableFuture<Rejoin.End> end = begin(3, 0);
        show(ClientPhase.TITLE, ScreenKind.MENU, new Rejoin.Trip(null, false, Cause.UNREACHED));
        assertEquals("cancelled", refusal(end).code());
        nothingConnectsLater();
    }

    @Test
    void thePersonWinsWhoOpensAnotherScreenWhileTheAddressIsLookedUp() {
        lose(false);
        CompletableFuture<Rejoin.End> end = begin(3, 0);
        lookUp();
        show(ClientPhase.TITLE, ScreenKind.OTHER, new Rejoin.Trip(way, true, Cause.LOST));
        rejoin.tick(now);
        assertEquals("cancelled", refusal(end).code());
        nothingConnectsLater();
    }

    @Test
    void thePersonWinsWhoJoinsAServerWhileTheAddressIsLookedUp() {
        lose(false);
        CompletableFuture<Rejoin.End> end = begin(3, 0);
        visits++;
        rejoin.connecting(new Road("other "));
        show(ClientPhase.CONNECTING, ScreenKind.CONNECTING, new Rejoin.Trip(null, false, Cause.UNREACHED));
        assertEquals("cancelled", refusal(end).code());
        nothingConnectsLater();
        show(ClientPhase.DISCONNECTED, ScreenKind.DISCONNECTED, new Rejoin.Trip(null, false, Cause.UNREACHED));
        assertEquals("cancelled", refused(3, ADDRESS, 0).code());
    }

    @Test
    void thePersonWinsWhoCancelsTheConnection() {
        lose(false);
        CompletableFuture<Rejoin.End> end = begin(3, 0);
        connect();
        show(ClientPhase.TITLE, ScreenKind.MENU, new Rejoin.Trip(null, false, Cause.UNREACHED));
        assertEquals("cancelled", refusal(end).code());
        pass(5_000);
        assertEquals("cancelled", refused(3, ADDRESS, 0).code());
        assertEquals(2, did.size());
    }

    @Test
    void escStopsTheSearchForTheAddress() {
        lose(false);
        CompletableFuture<Rejoin.End> end = begin(3, 0);
        assertTrue(escape());
        lookUp();
        rejoin.tick(now);
        assertEquals("cancelled", refusal(end).code());
        nothingConnectsLater();
        pass(60_000);
        assertEquals("cancelled", refused(3, ADDRESS, 0).code());
        assertEquals("cancelled", assertThrows(Refusal.class,
                () -> rejoin.begin(request(OTHER, 3, ADDRESS, 0), nanos.get(), now, input)).code());

        visits += 2;
        play();
        lose(false);
        rejoin.begin(request(OTHER, visits, ADDRESS, 0), nanos.get(), now, input);
    }

    @Test
    void escStopsTheConnection() {
        lose(false);
        CompletableFuture<Rejoin.End> end = begin(3, 0);
        connect();
        assertTrue(escape());
        assertFalse(end.isDone());
        assertEquals(2, did.size());
        rejoin.tick(now);
        assertEquals("cancelled", refusal(end).code());
        assertEquals("new abort", did.getLast());
        assertFalse(input.held());
    }

    @Test
    void escStopsAConnectionThatOutlivedItsAnswer() {
        lose(false);
        CompletableFuture<Rejoin.End> end = begin(3, 0);
        connect();
        pass(WAIT);
        rejoin.tick(now);
        assertFalse(ended(end).joined());
        assertFalse(input.held());
        pass(4_000);
        assertFalse(escape());
        assertEquals("new abort", did.getLast());
        rejoin.tick(now);
        assertEquals(3, did.size());
    }

    @Test
    void escStopsSuchAConnectionAtAnyTime() {
        lose(false);
        CompletableFuture<Rejoin.End> end = begin(3, 0);
        connect();
        pass(WAIT);
        rejoin.tick(now);
        assertFalse(ended(end).joined());
        pass(600_000);
        assertEquals(2, did.size());
        assertFalse(escape());
        assertEquals("new abort", did.getLast());
        assertFalse(escape());
        assertEquals(3, did.size());
        assertEquals("cancelled", refused(3, ADDRESS, 0).code());
    }

    @Test
    void aReleaseStopsTheSearchAndTheConnection() {
        lose(false);
        CompletableFuture<Rejoin.End> end = begin(3, 0);
        CompletableFuture<?> released = input.release(HOLDER);
        assertFalse(released.isDone());
        lookUp();
        rejoin.tick(now);
        assertTrue(released.isDone());
        assertEquals("cancelled", refusal(end).code());
        nothingConnectsLater();
        assertEquals("cancelled", refused(3, ADDRESS, 0).code());

        CompletableFuture<Rejoin.End> next =
                rejoin.begin(request(OTHER, 3, ADDRESS, 0), nanos.get(), now, input);
        connect();
        input.release(OTHER);
        rejoin.tick(now);
        assertEquals("cancelled", refusal(next).code());
        assertEquals("new abort", did.getLast());
    }

    @Test
    void controlThatIsSwitchedOffStopsIt() {
        lose(false);
        CompletableFuture<Rejoin.End> end = begin(3, 0);
        lookUp();
        game.controlOff = new Refusal(ClientError.CONTROL_DISABLED, "off");
        rejoin.tick(now);
        assertEquals("control_disabled", refusal(end).code());
        nothingConnectsLater();

        game.controlOff = null;
        CompletableFuture<Rejoin.End> next = begin(3, 0);
        connect();
        game.controlOff = new Refusal(ClientError.CONTROL_DISABLED, "off");
        rejoin.tick(now);
        assertEquals("control_disabled", refusal(next).code());
        assertEquals("new abort", did.getLast());
    }

    @Test
    void joinsOnlyWhatTheListAllowsOnTheTickItConnects() {
        lose(false);
        CompletableFuture<Rejoin.End> end = begin(3, 0);
        lookUp();
        assertEquals(List.of(SERVER), game.judged);
        game.notAllowed = new Refusal(ClientError.SERVER_NOT_ALLOWED, "not listed");
        rejoin.tick(now);
        assertEquals("server_not_allowed", refusal(end).code());
        nothingConnectsLater();
    }

    @Test
    void refusesAServerWhoseNameLeadsElsewhereNow() {
        lose(false);
        for (InetSocketAddress other : List.of(server("192.0.2.7", 25577), server("127.0.0.1", 25565))) {
            way.found = other;
            CompletableFuture<Rejoin.End> end = begin(3, 0);
            lookUp();
            rejoin.tick(now);
            assertEquals("not_paired", refusal(end).code());
            nothingConnectsLater();
        }
    }

    @Test
    void aNameWithoutAnAddressIsAnAttemptThatFailed() {
        lose(false);
        way.found = null;
        CompletableFuture<Rejoin.End> end = begin(3, 0);
        lookUp();
        rejoin.tick(now);
        assertFalse(ended(end).joined());
        assertEquals("The game found no address for the name of the server.", ended(end).reason());
        assertEquals(List.of(), game.judged);
        assertEquals("busy", refused(3, ADDRESS, 0).code());
        nothingConnectsLater();
    }

    @Test
    void startsNothingWhenTheTimeIsOverBeforeTheAddressIsKnown() {
        lose(false);
        CompletableFuture<Rejoin.End> end = begin(3, 0);
        pass(WAIT - 1);
        rejoin.tick(now);
        assertFalse(end.isDone());
        pass(1);
        lookUp();
        rejoin.tick(now);
        assertEquals(new Rejoin.End(false, now, "Shop", null), ended(end));
        assertFalse(input.held());
        nothingConnectsLater();
        assertEquals("busy", refused(3, ADDRESS, 0).code());
    }

    @Test
    void answersWhenTheTimeIsOverAndLetsTheConnectionGoOn() {
        lose(false);
        CompletableFuture<Rejoin.End> end = begin(3, 0);
        connect();
        configure();
        pass(WAIT);
        rejoin.tick(now);
        assertEquals(new Rejoin.End(false, now, "Shop", null), ended(end));
        assertEquals(ClientPhase.CONFIGURATION, ended(end).place().phase());
        assertFalse(input.running());
        Refusal still = refused(3, ADDRESS, 0);
        assertEquals("busy", still.code());
        assertTrue(still.getMessage().contains("still joining"), still.getMessage());
        assertEquals(2, did.size());
        play();
        assertEquals("bad_request", refused(3, ADDRESS, 0).code());
    }

    @Test
    void takesTheControlsLikeEveryOtherInput() {
        lose(false);
        InputRunner.Hold other = input.hold(OTHER, 0, nanos.get() + TimeUnit.SECONDS.toNanos(30));
        assertEquals("busy", refused(3, ADDRESS, 0).code());
        other.end();
        begin(3, 0);
        Refusal second = refused(3, ADDRESS, 0);
        assertEquals("busy", second.code());
        assertTrue(second.getMessage().contains("20 seconds"), second.getMessage());
        assertThrows(Refusal.class, () -> input.hold(OTHER, 0, nanos.get()));
        assertEquals(1, lookups.size());
    }

    @Test
    void aWorldThatIsLostAtOnceIsANewDisconnect() {
        lose(false);
        CompletableFuture<Rejoin.End> end = begin(3, 0);
        connect();
        visits++;
        game.reason = "You are banned";
        show(ClientPhase.DISCONNECTED, ScreenKind.DISCONNECTED, new Rejoin.Trip(way, true, Cause.KICKED));
        assertEquals(new Rejoin.End(false, now, "Shop", "You are banned"), ended(end));
        pass(6_000);
        assertEquals("not_paired", refused(3, ADDRESS, 0).code());
        assertEquals("not_restarted", refused(5, ADDRESS, 6_000).code());
        assertEquals("not_restarted", refused(5, ADDRESS, 600_000).code());
    }

    @Test
    void aServerThatSendsTheGameElsewhereEndsIt() {
        lose(false);
        CompletableFuture<Rejoin.End> end = begin(3, 0);
        connect();
        rejoin.connecting(new Road("transfer "));
        assertEquals("cancelled", refusal(end).code());
        assertFalse(input.held());
    }

    @Test
    void aFailureGivesTheControlsBack() {
        lose(false);
        way.failure = new IllegalStateException("no resolver");
        CompletableFuture<Rejoin.End> end = begin(3, 0);
        lookUp();
        rejoin.tick(now);
        assertEquals("internal", refusal(end).code());
        assertFalse(input.held());

        way.failure = null;
        way.starts = false;
        CompletableFuture<Rejoin.End> next = begin(3, 0);
        lookUp();
        rejoin.tick(now);
        assertEquals("internal", refusal(next).code());
        assertFalse(input.held());
    }

    @Test
    void ticksOfTheGameWhileItStartsToConnectChangeNothing() {
        lose(false);
        way.meanwhile = () -> {
            escape();
            rejoin.seen(now, ScreenKind.CONNECTING, false, new Rejoin.Trip(way, true, Cause.LOST));
            rejoin.tick(now);
        };
        CompletableFuture<Rejoin.End> end = begin(3, 0);
        lookUp();
        rejoin.tick(now);
        assertFalse(end.isDone());
        rejoin.tick(now);
        assertEquals("cancelled", refusal(end).code());
        assertEquals(List.of("look up", "connect " + SERVER, "new abort"), did);
    }

    private void nothingConnectsLater() {
        lookUp();
        pass(1_000);
        rejoin.tick(now);
        assertTrue(did.stream().noneMatch(done -> done.startsWith("connect")), did.toString());
        assertFalse(input.held());
    }

    private void play() {
        rejoin.seen(now = new Place(ClientPhase.PLAY, visits, "localhost:25577", visit, null),
                ScreenKind.OTHER, true, new Rejoin.Trip(way, true, Cause.LOST));
    }

    private void lose(boolean kicked) {
        end(true, kicked ? Cause.KICKED : Cause.LOST);
    }

    private void end(boolean played, Cause cause) {
        show(ClientPhase.DISCONNECTED, ScreenKind.DISCONNECTED, new Rejoin.Trip(way, played, cause));
    }

    private void configure() {
        show(ClientPhase.CONFIGURATION, ScreenKind.CONNECTING, new Rejoin.Trip(way, false, Cause.LEFT));
        visits++;
    }

    private void fail() {
        show(ClientPhase.DISCONNECTED, ScreenKind.DISCONNECTED, new Rejoin.Trip(null, false, Cause.UNREACHED));
    }

    private void show(ClientPhase phase, ScreenKind screen, Rejoin.Trip trip) {
        now = new Place(phase, visits, "localhost:25577", visit, null);
        rejoin.seen(now, screen, false, trip);
    }

    private void connect() {
        lookUp();
        rejoin.tick(now);
        assertEquals("connect " + SERVER, did.getLast());
        show(ClientPhase.CONNECTING, ScreenKind.CONNECTING, new Rejoin.Trip(null, false, Cause.UNREACHED));
    }

    private void lookUp() {
        for (Runnable lookup = lookups.poll(); lookup != null; lookup = lookups.poll()) {
            lookup.run();
        }
    }

    private void pass(long millis) {
        nanos.addAndGet(TimeUnit.MILLISECONDS.toNanos(millis));
    }

    private boolean escape() {
        rejoin.escaped();
        return input.escape(() -> {
        });
    }

    private CompletableFuture<Rejoin.End> begin(long asked, long uptimeMillis) {
        return rejoin.begin(request(HOLDER, asked, ADDRESS, uptimeMillis), nanos.get(), now, input);
    }

    private Refusal refused(long asked, String address, long uptimeMillis) {
        return assertThrows(Refusal.class,
                () -> rejoin.begin(request(HOLDER, asked, address, uptimeMillis), nanos.get(), now, input));
    }

    private static RejoinRequest request(String holder, long visit, String address, long uptimeMillis) {
        return new RejoinRequest(holder, 0, visit, address, uptimeMillis, WAIT);
    }

    private static Rejoin.End ended(CompletableFuture<Rejoin.End> end) {
        assertTrue(end.isDone());
        return end.join();
    }

    private static Refusal refusal(CompletableFuture<Rejoin.End> end) {
        assertTrue(end.isDone());
        return assertInstanceOf(Refusal.class, assertThrows(CompletionException.class, end::join).getCause());
    }

    private static InetSocketAddress server(String address, int port) {
        return new InetSocketAddress(InetAddresses.forString(address), port);
    }

    private final class Road implements Rejoin.Way {
        private final String name;
        private InetSocketAddress found = SERVER;
        private RuntimeException failure;
        private boolean starts = true;
        private Runnable meanwhile = () -> { };

        private Road(String name) {
            this.name = name;
        }

        @Override
        public InetSocketAddress lookUp() {
            did.add(name + "look up");
            if (failure != null) {
                throw failure;
            }
            return found;
        }

        @Override
        public void connect(InetSocketAddress server) {
            did.add(name + "connect " + server);
            meanwhile.run();
            if (starts) {
                visits++;
                rejoin.connecting(new Road("new "));
            }
        }

        @Override
        public void abort() {
            did.add(name + "abort");
            show(ClientPhase.TITLE, ScreenKind.MENU, new Rejoin.Trip(null, false, Cause.UNREACHED));
        }
    }

    private static final class Around implements Rejoin.Game {
        private final List<InetSocketAddress> judged = new ArrayList<>();
        private Refusal notAllowed;
        private Refusal controlOff;
        private String reason;

        @Override
        public Supplier<Refusal> permission(InetSocketAddress server) {
            judged.add(server);
            return () -> notAllowed;
        }

        @Override
        public Refusal controlOff() {
            return controlOff;
        }

        @Override
        public String screen() {
            return "Shop";
        }

        @Override
        public String reason() {
            return reason;
        }
    }
}
