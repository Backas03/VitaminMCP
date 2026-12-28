package moe.vitamin.minecraft.mcp.smoke;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class PackBetweenStepsTest {

    private static final String PLAYER = "Packed";
    private static final String OLDER = "/pack.zip";

    private enum Wrong {
        WAITS_FOR_THE_OLDER_PACK("ended while the new pack was still downloading"),
        RUNS_THE_REST_BEFORE_THE_WAIT("ran while the new pack was still downloading"),
        REFUSES_THE_WAIT("ended before the game asked for the new pack"),
        FAILS_ONCE_THE_PACK_ARRIVED("failed once the new pack had arrived"),
        DROPS_THE_REST_AFTER_THE_WAIT("never reached the server"),
        KEEPS_THE_OLDER_PACK("after the call expected only"),
        HAD_NO_OLDER_PACK("before the call expected only");

        private final String because;

        Wrong(String because) {
            this.because = because;
        }
    }

    private Wrong wrong;
    private volatile String loaded;
    private volatile boolean marked;
    private PackHost host;
    private final FakeTransport server = new FakeTransport();

    private boolean is(Wrong other) {
        return wrong == other;
    }

    private static Mcp.Reply refusal(String text) {
        return new Mcp.Reply(true, text, List.of());
    }

    private Mcp.Reply work(List<Map<String, Object>> steps) {
        String placed = (String) steps.getFirst().get("command");
        String url = placed.substring(placed.indexOf("http://"), placed.lastIndexOf('"'));
        if (is(Wrong.REFUSES_THE_WAIT)) {
            return refusal("bad_request: unknown action client_pack_loaded");
        }
        CompletableFuture<Void> download = CompletableFuture.runAsync(() -> {
            try (HttpClient http = HttpClient.newHttpClient()) {
                http.send(HttpRequest.newBuilder(URI.create(url)).build(), HttpResponse.BodyHandlers.discarding());
                loaded = is(Wrong.KEEPS_THE_OLDER_PACK) ? loaded : url;
            } catch (IOException | InterruptedException e) {
                throw new AssertionError(e);
            }
        });
        marked = is(Wrong.RUNS_THE_REST_BEFORE_THE_WAIT);
        if (is(Wrong.WAITS_FOR_THE_OLDER_PACK)) {
            Await.until("the download to start", Duration.ofSeconds(5), () -> host.requests().isEmpty() ? null : true);
            pause();
            return FakeMcp.text(Map.of());
        }
        download.join();
        if (is(Wrong.FAILS_ONCE_THE_PACK_ARRIVED)) {
            return refusal("input_ignored: the game is loading resources");
        }
        marked = !is(Wrong.DROPS_THE_REST_AFTER_THE_WAIT);
        return FakeMcp.text(Map.of());
    }

    private Mcp mcp() {
        return new Mcp() {
            @Override
            public List<String> tools() {
                return List.of();
            }

            @Override
            public Reply call(String tool, Map<String, Object> arguments) {
                assertEquals("diagnostics", arguments.get("what"));
                return FakeMcp.text(Map.of("packs", loaded == null ? List.of()
                        : List.of(Map.of("url", loaded, "status", "successfully_loaded"))));
            }

            @Override
            public Pending begin(String tool, Map<String, Object> arguments) {
                List<Map<String, Object>> steps =
                        Json.array(arguments.get("steps")).stream().map(Json::object).toList();
                assertEquals(List.of("command", "wait_ticks", "client_pack_loaded", "command"),
                        steps.stream().map(step -> step.get("action")).toList());
                CompletableFuture<Reply> answer = CompletableFuture.supplyAsync(() -> work(steps));
                return new Pending() {
                    @Override
                    public boolean done() {
                        return answer.isDone();
                    }

                    @Override
                    public Reply await() {
                        return answer.join();
                    }

                    @Override
                    public void cancel() {
                    }
                };
            }

            @Override
            public void close() {
            }
        };
    }

    private void check() throws IOException {
        server.reaches = condition -> marked;
        try (PackHost packs = new PackHost(Map.of(OLDER, new byte[] {1}, PackBetweenSteps.NEWER, new byte[] {2}))) {
            host = packs;
            loaded = is(Wrong.HAD_NO_OLDER_PACK) ? null : packs.url();
            new PackBetweenSteps(mcp(), "pack", PLAYER, new FakeTransport() {
                @Override
                public void run(List<String> commands) {
                    server.run(commands);
                }

                @Override
                public void awaitTicks(int ticks) {
                    pause();
                    pause();
                }

                @Override
                public boolean reaches(String condition, Duration within) {
                    return server.reaches(condition, within);
                }
            }, packs, new Scene.Patience(Duration.ofSeconds(2), Duration.ofSeconds(2), Duration.ofSeconds(1))).run();
        }
    }

    private static void pause() {
        try {
            Thread.sleep(200);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Test
    void passesWhenTheCommandRunsOnlyWithTheNewPack() {
        assertDoesNotThrow(this::check);
        assertEquals(List.of(PackBetweenSteps.NEWER), host.requests());
        assertEquals("op " + PLAYER, server.log.getFirst());
        assertTrue(server.log.contains("deop " + PLAYER), server.log.toString());
    }

    @ParameterizedTest
    @EnumSource(Wrong.class)
    void failsWhen(Wrong happens) {
        wrong = happens;
        SmokeException failure = assertThrows(SmokeException.class, this::check);
        assertTrue(failure.getMessage().contains(happens.because), failure.getMessage());
        assertEquals(!is(Wrong.HAD_NO_OLDER_PACK), server.log.contains("deop " + PLAYER));
    }
}
