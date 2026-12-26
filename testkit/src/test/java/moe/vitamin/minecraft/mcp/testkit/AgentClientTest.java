package moe.vitamin.minecraft.mcp.testkit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class AgentClientTest {

    private final AtomicInteger asked = new AtomicInteger();
    private final CountDownLatch finished = new CountDownLatch(1);
    private final ExecutorService threads = Executors.newCachedThreadPool();
    private volatile boolean silent;
    private HttpServer server;
    private AgentClient agent;

    @BeforeEach
    void startAgent() throws IOException {
        server = HttpServer.create(
                new InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 0);
        server.setExecutor(threads);
        server.createContext("/mcp", exchange -> {
            asked.incrementAndGet();
            try (exchange) {
                if (silent) {
                    finished.await();
                    return;
                }
                byte[] page = "<html>".getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(200, page.length);
                exchange.getResponseBody().write(page);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        server.start();
        agent = new AgentClient("127.0.0.1", server.getAddress().getPort(), "test");
    }

    @AfterEach
    void stopAgent() {
        finished.countDown();
        server.stop(0);
        threads.shutdownNow();
    }

    @Test
    void anAgentThatDoesNotAnswerInTimeIsNotAskedAgain() {
        silent = true;

        AgentClient.AgentException late = assertThrows(AgentClient.AgentException.class,
                () -> agent.serverInfo(Duration.ofMillis(300)));

        assertInstanceOf(HttpTimeoutException.class, late.getCause());
        assertEquals(1, asked.get());
    }

    @Test
    void anAnswerThatIsNotJsonIsNotAskedForAgain() {
        assertThrows(AgentClient.AgentException.class, agent::serverInfo);

        assertEquals(1, asked.get());
    }
}
