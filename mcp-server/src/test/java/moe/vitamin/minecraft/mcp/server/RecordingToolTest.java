package moe.vitamin.minecraft.mcp.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.awt.Color;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import javax.imageio.ImageIO;
import moe.vitamin.minecraft.mcp.contract.client.ClientHandshake;
import moe.vitamin.minecraft.mcp.contract.client.ClientWire;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class RecordingToolTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String START = "{'what':'record_start'}";
    private static final String STOP = "{'what':'record_stop'}";
    private static final String FIRST_STOP =
            "{'what':'record_stop','client':'" + StandInMod.FIRST + "'}";
    private static final String ITS_ID = "?recording=5b0a4c7e-93d1-4f5e-8a53-0c6a2f7d1e44";
    private static final String FRAMES = "GET /v1/record/frames" + ITS_ID;
    private static final String ENDS = "DELETE /v1/record" + ITS_ID;
    private static final String NO_FFMPEG = "No ffmpeg with libx264 was found, so the video is a "
            + "GIF with fewer pixels and only 10 pictures a second. With ffmpeg installed and this MCP server restarted it is an MP4.";

    private static final String LEFT = "The recording ended when the game left the server, or when "
            + "the person took the server off allowed-servers.";

    @TempDir
    Path home;

    private StandIns standIns;
    private StandInMod mod;

    @BeforeEach
    void start() throws IOException {
        standIns = new StandIns(home);
        mod = standIns.mod(StandInMod.FIRST).filming(1280, 720, 1_500,
                Film.of(1280, 720, 200, Color.RED, Color.GREEN, Color.BLUE));
        standIns.session("lobby");
    }

    @AfterEach
    void stop() throws Exception {
        if (standIns != null) {
            standIns.close();
        }
    }

    @Test
    void startsARecordingAndMakesAnMp4OfIt() throws IOException {
        ffmpeg(StandInFfmpeg.WORKS);

        JsonNode started = inspect("{'what':'record_start','maxSeconds':12}");
        JsonNode stopped = inspect(STOP);

        assertEquals(StandIns.json("{'client':'" + StandInMod.FIRST + "','session':'lobby',"
                + "'pairedBy':'uuid','minecraftVersion':'1.21.8','recording':true,'width':1280,"
                + "'height':720,'maxSeconds':12,'format':'mp4'}").toString(), started.toString());
        Path file = Path.of(stopped.path("file").asText());
        assertEquals("000001.mp4", file.getFileName().toString());
        assertEquals(home.resolve(".vitaminmcp").resolve("shots"), file.getParent().getParent());
        assertEquals("45 pictures", Files.readString(file));
        ObjectNode rest = stopped.deepCopy();
        rest.remove("file");
        assertEquals("[\"client\",\"session\",\"pairedBy\",\"minecraftVersion\",\"file\","
                + "\"format\",\"seconds\",\"width\",\"height\",\"framesRecorded\","
                + "\"framesSkipped\",\"ended\",\"kept\"]", fields(stopped));
        assertEquals(StandIns.json("{'client':'" + StandInMod.FIRST + "','session':'lobby',"
                + "'pairedBy':'uuid','minecraftVersion':'1.21.8','format':'mp4','seconds':1.5,"
                + "'width':1280,'height':720,'framesRecorded':3,'framesSkipped':4,"
                + "'ended':'stopped','kept':'for 7 days, or until newer videos fill the folder: the "
                + "person has to copy it to keep it'}").toString(), rest.toString());
        assertEquals(rest.toString(), MAPPER.readTree(
                file.resolveSibling("000001.json").toFile()).toString());
        assertEquals(List.of("POST /v1/record {\"maxMillis\":12000}", ENDS, FRAMES),
                mod.asked(ClientWire.RECORD));
        assertEquals(List.of("000001.json", "000001.mp4"), saved());
    }

    @Test
    void aRecordingMayTakeAMinuteUnlessTheCallerSaysLess() {
        assertEquals(60, inspect(START).path("maxSeconds").asInt());
        assertEquals(List.of("POST /v1/record {\"maxMillis\":60000}"),
                mod.asked(ClientWire.RECORD));
    }

    @Test
    void withoutFfmpegItIsAGifAndBothAnswersSaySo() throws IOException {
        JsonNode started = inspect(START);
        JsonNode stopped = inspect(STOP);

        for (JsonNode answer : List.of(started, stopped)) {
            assertEquals("gif", answer.path("format").asText());
            assertEquals(NO_FFMPEG, answer.path("note").asText());
        }
        assertEquals(1280, started.path("width").asInt());
        assertEquals(853, stopped.path("width").asInt());
        assertEquals(480, stopped.path("height").asInt());
        Path file = Path.of(stopped.path("file").asText());
        assertEquals("000001.gif", file.getFileName().toString());
        assertEquals(853, ImageIO.read(file.toFile()).getWidth());
    }

    @Test
    void whenFfmpegFailsTheFramesAreReadAgainForAGif() throws IOException {
        ffmpeg(StandInFfmpeg.FAILS);
        mod.recordingEnded.put("ended", "time_limit");

        assertEquals("mp4", inspect(START).path("format").asText());
        JsonNode stopped = inspect(STOP);

        assertEquals("gif", stopped.path("format").asText());
        assertEquals("The recording ended by itself after maxSeconds, so what came later is not in "
                + "the video. ffmpeg could not make an MP4 (" + StandInFfmpeg.SAID
                + "), so the video is a GIF with fewer pixels and only 10 pictures a second.", stopped.path("note").asText());
        assertEquals(853, ImageIO.read(Path.of(stopped.path("file").asText()).toFile()).getWidth());
        assertEquals(List.of(FRAMES, FRAMES), mod.asked(ClientWire.RECORD_FRAMES));
        assertEquals(List.of("000001.gif", "000001.json"), saved());
    }

    @Test
    void neverTakesTheRecordingThatSomeoneElseStartedMeanwhileForItsOwn() throws IOException {
        inspect(START);
        mod.recordingEnded.put("id", "started-by-another");

        assertTrue(assertThrows(IllegalStateException.class, () -> inspect(STOP)).getMessage()
                .startsWith("not_recording: "));

        assertEquals(List.of("POST /v1/record {\"maxMillis\":60000}", ENDS),
                mod.asked(ClientWire.RECORD));
        assertTrue(mod.recordingRuns);
    }

    @Test
    void theRecordingIsStillThereAfterTheGameLeftTheServer() throws IOException {
        ffmpeg(StandInFfmpeg.WORKS);
        inspect(START);
        mod.leavesTheServer();
        mod.recordingEnded.put("ended", "left_server");

        JsonNode stopped = inspect(STOP);

        assertEquals("lobby", stopped.path("session").asText());
        assertEquals("left_server", stopped.path("ended").asText());
        assertEquals(LEFT,
                stopped.path("note").asText());

        assertRefused(STOP, "no_client:", "No client is on any open session's server");
        JsonNode again = inspect(FIRST_STOP);
        assertTrue(again.path("session").isNull());
        assertEquals("explicit", again.path("pairedBy").asText());
        assertEquals("000002.mp4",
                Path.of(again.path("file").asText()).getFileName().toString());
    }

    @Test
    void stoppingTwiceMakesTheSameVideoAgain() throws IOException {
        ffmpeg(StandInFfmpeg.WORKS);
        inspect(START);

        inspect(STOP);
        inspect(STOP);

        assertEquals(List.of("000001.json", "000001.mp4", "000002.json", "000002.mp4"), saved());
        assertEquals(1, StandIns.posted(mod, ClientWire.RECORD).size());
    }

    @Test
    void whatWasRecordedLastIsStoppedEvenWhenAnotherGameIsOnTheServer() throws IOException {
        inspect(START);
        mod.leavesTheServer();
        StandInMod other = standIns.mod(StandInMod.SECOND).filming(64, 64, 100,
                Film.of(64, 64, 100, Color.RED));

        assertEquals(StandInMod.FIRST, inspect(STOP).path("client").asText());

        assertEquals(List.of(), other.asked(ClientWire.RECORD));
        assertRefused(STOP, "not_recording:", "This game has no recording.");
        assertEquals(1, other.asked(ClientWire.RECORD).size());
    }

    @Test
    void aSecondStartIsRefusedAndSaysHowTheFirstEnds() {
        inspect(START);

        assertEquals("busy: This game is being recorded already. A recording ends with "
                + "what='record_stop'.", refusal(START));
        assertEquals(2, StandIns.posted(mod, ClientWire.RECORD).size());
    }

    @Test
    void aModThatCannotRecordIsNotAsked() {
        mod.hello.putArray("features").add("screenshot").add("state");

        for (String arguments : List.of(START, STOP, FIRST_STOP)) {
            assertRefused(arguments, "wire_mismatch:", "does not support 'record'");
        }
        assertEquals(List.of(), mod.asked(ClientWire.RECORD));
    }

    @Test
    void aClientIsChosenAsForAScreenshot() {
        mod.recordFailure = StandInMod.fixture("error-server-not-allowed");
        mod.hello.putNull("player").putObject("server").putNull("typed").putNull("connected")
                .put("allowed", false);

        assertRefused(START, "server_not_allowed:", "allowed-servers");
        assertEquals(List.of(), mod.asked(ClientWire.RECORD));

        assertRefused("{'what':'record_start','client':'" + StandInMod.FIRST + "'}",
                "server_not_allowed:", mod.recordFailure.path("message").asText());
        assertEquals(1, mod.asked(ClientWire.RECORD).size());
        assertRefused("{'what':'record_start','session':'b'}", "No session named 'b'", "lobby");
    }

    @Test
    void framesThatBreakOffMakeNoVideoAndItCanBeTriedAgain() throws IOException {
        ffmpeg(StandInFfmpeg.WORKS);
        inspect(START);
        mod.framesSent = mod.frames.length - 10;

        assertRefused(STOP, "no_client:", "The recording broke off after 2 of 3 frames");
        assertEquals(List.of(), saved());

        standIns.environment.remove("PATH");
        Files.delete(home.resolve("bin").resolve("ffmpeg"));
        assertRefused(STOP, "no_client:", "so it can be read again");
        assertEquals(List.of(), saved());

        mod.framesSent = mod.frames.length;
        mod.leavesTheServer();
        assertEquals("gif", inspect(STOP).path("format").asText());
    }

    @Test
    void aCancelledStopKillsFfmpegAndLeavesTheRecordingToBeStoppedAgain() throws Exception {
        Path program = ffmpeg(StandInFfmpeg.HANGS);
        inspect(START);
        Call call = new Call();
        CompletableFuture<JsonNode> stopping =
                CompletableFuture.supplyAsync(() -> standIns.inspect(STOP, call));
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(60);
        while (StandInFfmpeg.hanging(program).size() < 2) {
            assertFalse(stopping.isDone() || System.nanoTime() > end);
            Thread.sleep(20);
        }

        call.cancel();

        ExecutionException ended = assertThrows(ExecutionException.class,
                () -> stopping.get(20, TimeUnit.SECONDS));
        assertTrue(ended.getCause().getMessage().startsWith("cancelled:"),
                ended.getCause().getMessage());
        FfmpegTest.assertNoneLeft(program);
        assertEquals(List.of(), saved());

        Files.writeString(program, StandInFfmpeg.WORKS);
        mod.leavesTheServer();
        assertEquals("mp4", inspect(STOP).path("format").asText());
    }

    @Test
    void aStopThatIsCancelledWhileTheGameSendsNothingEnds() throws Exception {
        inspect(START);
        mod.silent = Set.of(ClientWire.RECORD_FRAMES);
        mod.framesSent = 100;
        Call call = new Call();
        mod.during = path -> {
            if (path.equals(ClientWire.RECORD_FRAMES)) {
                CompletableFuture.delayedExecutor(300, TimeUnit.MILLISECONDS)
                        .execute(call::cancel);
            }
        };

        assertTrue(assertThrows(IllegalStateException.class, () -> standIns.inspect(STOP, call))
                .getMessage().startsWith("cancelled:"));
        assertEquals(List.of(), saved());
    }

    @Test
    void aStartThatIsCancelledDoesNotLeaveTheGameRecording() {
        Call call = new Call();
        mod.during = path -> {
            if (path.equals(ClientWire.RECORD)) {
                call.cancel();
            }
        };

        assertTrue(assertThrows(IllegalStateException.class, () -> standIns.inspect(START, call))
                .getMessage().startsWith("cancelled:"));

        assertEquals(List.of("POST /v1/record {\"maxMillis\":60000}", ENDS),
                mod.asked(ClientWire.RECORD));
    }

    @Test
    void aRecordingIsLostWithItsGameAndThenForgotten() throws IOException {
        inspect(START);
        mod.close();

        assertRefused(STOP, "no_client: client '" + StandInMod.FIRST + "'", "is lost");
        assertRefused(STOP, "no_client:", "Ask the user to start the game");
        assertEquals(List.of(), ClientHandshake.readAll());
    }

    @Test
    void everyEndOfItsOwnIsExplained() {
        for (String[] end : new String[][] {
                {"time_limit", "The recording ended by itself after maxSeconds,"},
                {"size_limit", "The recording ended by itself because it had become too large,"},
                {"left_server", LEFT},
                {"failed", "The recording broke off in the game, so the end is missing."}}) {
            mod.recordingEnded.put("ended", end[0]);
            inspect(START);
            JsonNode stopped = inspect(STOP);
            assertEquals(end[0], stopped.path("ended").asText());
            assertTrue(stopped.path("note").asText().startsWith(end[1]), stopped.toString());
        }
    }

    @Test
    void aRecordingWithoutAPictureIsNoVideo() {
        inspect(START);
        mod.recordingEnded.put("frames", 0).put("ended", "failed");

        assertRefused(STOP, "internal:", "no picture in it (failed)");
        assertEquals(List.of(), mod.asked(ClientWire.RECORD_FRAMES));
    }

    private Path ffmpeg(String behaviour) throws IOException {
        Path program = StandInFfmpeg.in(home.resolve("bin"), behaviour);
        standIns.environment.put("PATH", program.getParent().toString());
        return program;
    }

    private JsonNode inspect(String arguments) {
        return standIns.inspect(arguments, new Call());
    }

    private String refusal(String arguments) {
        return assertThrows(RuntimeException.class, () -> inspect(arguments)).getMessage();
    }

    private void assertRefused(String arguments, String starts, String mentions) {
        String said = refusal(arguments);
        assertTrue(said.startsWith(starts), said);
        assertTrue(said.contains(mentions), said);
    }

    private static String fields(JsonNode answer) {
        List<String> fields = new ArrayList<>();
        answer.fieldNames().forEachRemaining(fields::add);
        return MAPPER.valueToTree(fields).toString();
    }

    private List<String> saved() throws IOException {
        Path shots = home.resolve(".vitaminmcp").resolve("shots");
        if (!Files.exists(shots)) {
            return List.of();
        }
        try (Stream<Path> files = Files.walk(shots)) {
            return files.filter(Files::isRegularFile)
                    .map(file -> file.getFileName().toString()).sorted().toList();
        }
    }
}
