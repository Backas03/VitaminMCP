package moe.vitamin.minecraft.mcp.client.launch;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.common.net.InetAddresses;
import java.io.EOFException;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.SocketException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import moe.vitamin.minecraft.mcp.client.access.ModConfig;
import moe.vitamin.minecraft.mcp.contract.client.LaunchTicket;
import moe.vitamin.minecraft.mcp.contract.client.LifelineLine;
import moe.vitamin.minecraft.mcp.contract.client.PersonStop;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.LoggerFactory;

class LaunchedGameTest {

    private static final InetSocketAddress HERE = server("127.0.0.1", FakeTool.SERVER_PORT);

    @TempDir
    Path folder;

    private FakeTool tool;

    @BeforeEach
    void askForAGame() throws IOException {
        tool = new FakeTool(folder);
    }

    @AfterEach
    void putBack() throws Exception {
        tool.close();
    }

    private static InetSocketAddress server(String address, int port) {
        return new InetSocketAddress(InetAddresses.forString(address), port);
    }

    @Test
    void leavesAGameThatThePersonStartedAlone() throws Exception {
        for (String[] server : new String[][] {{}, {"--quickPlayMultiplayer", "play.example.com"},
                {"--server", "127.0.0.1", "--port", "25565"}, {"--quickPlayMultiplayer"},
                {"--server", "notvitaminmcp.invalid"}}) {
            LaunchedGame.begin(tool.arguments(server), tool.config, tool.end());
            assertNull(LaunchedGame.current());
        }
        tool.assertNobodyCalled();
        assertTrue(tool.ticketIsThere());
        assertEquals(List.of(), tool.logged);
        assertDoesNotThrow(() -> LaunchedGame.dialing(server("192.0.2.7", 25565)));
        assertFalse(LaunchedGame.acceptsPacksOf(HERE));
    }

    @Test
    void takesTheTicketOfBothFormsOfOurAddress() throws Exception {
        String host = tool.address().split(":")[0];
        for (String[] server : new String[][] {
                {"--quickPlayMultiplayer", tool.address()}, {"--server", host, "--port", "1"}}) {
            tool.ticket.write();
            CompletableFuture<LifelineLine.Game> meeting = tool.meeting();
            LaunchedGame.begin(tool.arguments(server), tool.config, tool.end());
            LifelineLine.Game game = meeting.get(20, TimeUnit.SECONDS);
            ProcessHandle self = ProcessHandle.current();
            assertEquals(new LifelineLine.Game(self.pid(), self.info().startInstant().orElseThrow().toEpochMilli(),
                    FakeTool.PLAYER, "Some_Player"), game);
            assertFalse(tool.ticketIsThere());
            assertNotNull(LaunchedGame.current());
            tool.hangUp();
            assertEquals("stop", tool.nextEnd());
            assertEquals("kill", tool.nextEnd());
        }
    }

    @Test
    void endsWhenOurAddressComesWithoutAValidTicket() throws Exception {
        Path file = LaunchTicket.fileFor(tool.ticket.launchId());
        String written = Files.readString(file);
        Files.delete(file);
        assertEnds("NoSuchFile", tool.arguments("--quickPlayMultiplayer", tool.address()));
        for (String nameless : new String[] {"vitaminmcp.invalid:1", "x.vitaminmcp.invalid:1", "a.b.VitaminMCP.invalid"}) {
            assertEnds("names no start", tool.arguments("--server", nameless));
        }
        Files.writeString(file, written.replace("control=true", "control=perhaps"));
        assertEnds("cannot be used", tool.arguments("--quickPlayMultiplayer", tool.address()));
        assertFalse(Files.exists(file));
        tool.assertNobodyCalled();
    }

    @Test
    void endsWhenTheLauncherNamesNoPlayer() throws Exception {
        for (String[] player : new String[][] {{"Some_Player", FakeTool.TOKEN}, {"Some_Player", ""}, {"", "0"},
                {" " + FakeTool.TOKEN, FakeTool.PLAYER.toString()}}) {
            tool.ticket.write();
            assertEnds("no usable name and UUID",
                    FakeTool.argumentsOf(player[0], player[1], "--quickPlayMultiplayer", tool.address()));
        }
        tool.ticket.write();
        assertEnds("no usable name and UUID", "--accessToken", FakeTool.TOKEN, "--server", tool.address());
        tool.assertNobodyCalled();
    }

    private void assertEnds(String why, String... arguments) throws InterruptedException {
        tool.logged.clear();
        LaunchedGame.begin(arguments, tool.config, tool.end());
        assertNull(LaunchedGame.current());
        assertEquals("stop", tool.nextEnd());
        assertEquals("kill", tool.nextEnd());
        assertTrue(tool.logged.toString().contains(why), tool.logged.toString());
    }

    @Test
    void endsWhenNobodyIsAtTheOtherEnd() throws Exception {
        tool.door.close();
        assertEnds("ConnectException", tool.arguments("--quickPlayMultiplayer", tool.address()));
    }

    @Test
    void tellsAnImpostorNothing() throws Exception {
        for (LifelineLine answer : List.of(new LifelineLine.ServerSecret("a".repeat(43)),
                new LifelineLine.ServerSecret(tool.ticket.gameSecret()), new LifelineLine.Start())) {
            tool.ticket.write();
            CompletableFuture<Boolean> heardMore = CompletableFuture.supplyAsync(() -> {
                try {
                    tool.accept();
                    tool.write(answer);
                    tool.read();
                    tool.hangUp();
                    return true;
                } catch (EOFException | SocketException closed) {
                    return false;
                } catch (IOException broken) {
                    throw new IllegalStateException(broken);
                }
            });
            assertEnds("not the VitaminMCP that asked", tool.arguments("--quickPlayMultiplayer", tool.address()));
            assertFalse(heardMore.get(20, TimeUnit.SECONDS));
        }
    }

    @Test
    void waitsForTheOtherEndOnlyOnceAndNotForEveryLetter() throws Exception {
        CompletableFuture<Void> dripping = CompletableFuture.runAsync(() -> {
            try {
                tool.accept();
                while (true) {
                    tool.write("s".getBytes(StandardCharsets.UTF_8));
                    TimeUnit.MILLISECONDS.sleep(50);
                }
            } catch (IOException | InterruptedException hungUp) {
                Thread.currentThread().interrupt();
            }
        });
        assertTimeoutPreemptively(Duration.ofSeconds(10), () -> LaunchedGame.begin(
                tool.arguments("--quickPlayMultiplayer", tool.address()), tool.config, tool.end(),
                Duration.ofMillis(500)));
        assertEquals("stop", tool.nextEnd());
        dripping.cancel(true);
        assertTrue(tool.logged.toString().contains("took too long"), tool.logged.toString());
    }

    @Test
    void endsWhenTheToolRefusesIt() throws Exception {
        CompletableFuture<Void> refusing = CompletableFuture.runAsync(() -> {
            try {
                tool.accept();
                tool.write(new LifelineLine.ServerSecret(tool.ticket.serverSecret()));
                tool.read();
                tool.write(new LifelineLine.Refused("player_online"));
            } catch (IOException broken) {
                throw new IllegalStateException(broken);
            }
        });
        assertEnds("player_online", tool.arguments("--quickPlayMultiplayer", tool.address()));
        refusing.get(20, TimeUnit.SECONDS);
    }

    @Test
    void endsWhenTheLineBreaksEvenIfTheGameNoLongerListens() throws Exception {
        LaunchedGame game = tool.launch();
        game.stopWith(() -> {
            tool.ended.add("asked");
            throw new IllegalStateException("the game is stuck");
        });
        tool.hangUp();
        assertEquals("asked", tool.nextEnd());
        assertEquals("kill", tool.nextEnd());
        game.giveUp("it was over before", new IOException("too late"));
        assertTrue(tool.ended.isEmpty());
    }

    @Test
    void endsWhenTheLineBreaksEvenIfNobodyReadsItsLog() throws Exception {
        tool.launch();
        tool.stopReadingItsErrors();
        tool.hangUp();
        assertEquals("kill", tool.nextEnd());
        tool.readItsErrors();
        assertEquals("stop", tool.nextEnd());
    }

    @Test
    void letsNothingOutWhenItCannotEndTheGame() throws Exception {
        GameEnd stuck = new GameEnd(() -> {
            throw new IllegalStateException("the game is stuck");
        }, () -> tool.ended.add("kill"), Duration.ofMillis(50));
        assertDoesNotThrow(() -> LaunchedGame.begin(
                tool.arguments("--server", "vitaminmcp.invalid"), tool.config, stuck));
        assertEquals("kill", tool.nextEnd());
    }

    @Test
    void endsWhenTheToolChangesItsMind() throws Exception {
        tool.launch();
        tool.write(new LifelineLine.Refused("player_online"));
        assertEquals("stop", tool.nextEnd());
        assertTrue(tool.logged.toString().contains("player_online"));
    }

    @Test
    void tellsTheToolWhenTheModCannotGoOn() throws Exception {
        tool.launch().giveUp("no server", new IOException("no port is free"));
        assertEquals(new LifelineLine.Refused("mod_failed"), tool.read());
        assertEquals("stop", tool.nextEnd());
        assertTrue(tool.logged.toString().contains("no port is free"));
    }

    @Test
    void joinsOnceAndOnlyWhenTheToolAllowsIt() throws Exception {
        LaunchedGame game = tool.launch();
        BlockingQueue<InetSocketAddress> joined = new LinkedBlockingQueue<>();
        game.join(joined::add);
        assertEquals(new LifelineLine.Joining(), tool.read());
        game.join(joined::add);
        game.ready(FakeTool.PLAYER);
        assertEquals(new LifelineLine.Instance(FakeTool.PLAYER), tool.read());
        assertTrue(joined.isEmpty());

        tool.write(new LifelineLine.Join());
        assertEquals(HERE, joined.poll(20, TimeUnit.SECONDS));
        assertTrue(tool.ended.isEmpty());
        tool.write(new LifelineLine.Join());
        assertEquals("stop", tool.nextEnd());
        assertTrue(joined.isEmpty());
    }

    @Test
    void doesNotJoinWithoutHavingAsked() throws Exception {
        tool.launch();
        tool.write(new LifelineLine.Join());
        assertEquals("stop", tool.nextEnd());
    }

    @Test
    void dialsTheServerOfTheTicketAndNoOther() throws Exception {
        tool.launch();
        assertDoesNotThrow(() -> LaunchedGame.dialing(HERE));
        assertTrue(LaunchedGame.acceptsPacksOf(HERE));
        for (InetSocketAddress other : List.of(server("127.0.0.1", 25565), server("::1", FakeTool.SERVER_PORT),
                server("192.0.2.7", FakeTool.SERVER_PORT))) {
            String said = assertThrows(IllegalStateException.class, () -> LaunchedGame.dialing(other)).getMessage();
            assertTrue(said.contains("this is another one"), said);
            assertFalse(LaunchedGame.acceptsPacksOf(other));
        }
        assertFalse(LaunchedGame.acceptsPacksOf(null));
    }

    @Test
    void dialsItOnlyWhileTheListOfThePersonAllowsIt() throws Exception {
        tool.launch();
        for (String list : new String[] {"allowed-servers=\n", "allowed-servers=127.0.0.1:25565\n", "",
                "allowed-servers=http://a\n"}) {
            Files.writeString(tool.config, list);
            String said = assertThrows(IllegalStateException.class, () -> LaunchedGame.dialing(HERE), list).getMessage();
            assertTrue(said.contains("does not allow the server"), said);
        }
        Files.delete(tool.config);
        assertThrows(IllegalStateException.class, () -> LaunchedGame.dialing(HERE));
        Files.writeString(tool.config, "allowed-servers=127.0.0.1:" + FakeTool.SERVER_PORT + "\n");
        assertDoesNotThrow(() -> LaunchedGame.dialing(HERE));
    }

    @Test
    void controlsOnlyWhatTheTicketAndThePersonBothAllow() throws Exception {
        LaunchedGame game = tool.launch();
        assertTrue(game.config(tool.config).control());
        for (String refusal : new String[] {"control=false", "control=no", "control="}) {
            Files.writeString(tool.config, "allowed-servers=localhost\n" + refusal + "\n");
            assertFalse(game.config(tool.config).control(), refusal);
        }
        Files.delete(tool.config);
        assertThrows(IOException.class, () -> game.config(tool.config));

        tool.close();
        tool = new FakeTool(Files.createDirectory(folder.resolve("without")), false);
        LaunchedGame seen = tool.launch();
        Files.writeString(tool.config, "allowed-servers=localhost\ncontrol=true\n");
        assertEquals(new ModConfig(ModConfig.load(tool.config).allowedServers(), false, List.of()),
                seen.config(tool.config));
    }

    @Test
    void takesNoCommandForAProxyFromTheFile() throws Exception {
        LaunchedGame game = tool.launch();
        Files.writeString(tool.config, "allowed-servers=localhost\ncontrol=true\nproxy-commands=server survival\n");
        assertEquals(List.of("server survival"), ModConfig.load(tool.config).proxyCommands());
        assertEquals(new ModConfig(ModConfig.load(tool.config).allowedServers(), true, List.of()),
                game.config(tool.config));
    }

    @Test
    void theSearchForSecretsReadsAWholeException() throws Exception {
        IOException logged = new IOException("no server");
        logged.addSuppressed(new IOException("no line", new IOException("read " + tool.ticket.gameSecret())));
        LoggerFactory.getLogger("vitaminmcp-client").error("It ends", logged);
        assertThrows(AssertionError.class, tool::close);
        tool.logged.clear();
    }

    @Test
    void remembersThatThePersonStoppedIt() throws Exception {
        LaunchedGame game = tool.launch();
        assertEquals(Duration.ZERO, PersonStop.left(Instant.now()));
        game.personStopped();
        assertTimeoutPreemptively(Duration.ofSeconds(20), () -> {
            while (PersonStop.last().isEmpty()) {
                Thread.onSpinWait();
            }
        });
        assertTrue(PersonStop.left(Instant.now()).isPositive());
    }

    @Test
    void goesOnWhenTheStopCannotBeWrittenDown() throws Exception {
        LaunchedGame game = tool.launch();
        System.setProperty("user.home", "not a full path");
        assertDoesNotThrow(game::personStopped);
        assertTimeoutPreemptively(Duration.ofSeconds(20), () -> {
            while (!tool.logged.toString().contains("could not be written down")) {
                Thread.onSpinWait();
            }
        });
        assertInstanceOf(LaunchedGame.class, LaunchedGame.current());
        assertTrue(tool.ended.isEmpty());
    }
}
