package moe.vitamin.minecraft.mcp.testkit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.net.httpserver.HttpServer;
import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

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

    @Test
    void aTlsConnectionThatBreaksOffIsALostConnectionAndIsTriedAgain() throws IOException {
        AtomicInteger connections = new AtomicInteger();
        try (ServerSocket hangsUp = new ServerSocket(
                0, 5, InetAddress.getByName("127.0.0.1"))) {
            threads.submit(() -> {
                while (true) {
                    try (Socket connection = hangsUp.accept()) {
                        connections.incrementAndGet();
                        connection.getInputStream().read(new byte[16 * 1024]);
                    }
                }
            });
            for (String fingerprint : new String[] {null, "ab".repeat(32)}) {
                connections.set(0);
                AgentClient secure = new AgentClient(
                        "127.0.0.1", hangsUp.getLocalPort(), "test", true, fingerprint);

                AgentClient.AgentException lost = assertThrows(
                        AgentClient.AgentException.class, secure::serverInfo);

                assertInstanceOf(SSLException.class, lost.getCause());
                assertTrue(lost.getMessage().contains("broke off"), lost.getMessage());
                assertFalse(lost.getMessage().contains("certificate"), lost.getMessage());
                assertFalse(lost.getMessage().contains("tlsFingerprint"), lost.getMessage());
                assertEquals(2, connections.get());
            }
        }
    }

    @Test
    void aCertificateNobodySignedIsStillReportedAsThat(@TempDir Path directory)
            throws Exception {
        HttpsServer secured = HttpsServer.create(
                new InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 0);
        secured.setHttpsConfigurator(new HttpsConfigurator(selfSigned(directory)));
        secured.setExecutor(threads);
        secured.start();
        try {
            int port = secured.getAddress().getPort();

            AgentClient.AgentException unknown = assertThrows(AgentClient.AgentException.class,
                    new AgentClient("127.0.0.1", port, "test", true)::serverInfo);
            AgentClient.AgentException another = assertThrows(AgentClient.AgentException.class,
                    new AgentClient("127.0.0.1", port, "test", true, "ab".repeat(32))::serverInfo);

            assertTrue(unknown.getMessage().contains("Pass 'tlsFingerprint'"),
                    unknown.getMessage());
            assertTrue(another.getMessage().contains("did not present the pinned certificate"),
                    another.getMessage());
            assertTrue(another.getMessage().contains("AB:AB"), another.getMessage());
        } finally {
            secured.stop(0);
        }
    }

    private static SSLContext selfSigned(Path directory) throws Exception {
        Path store = directory.resolve("agent.p12");
        char[] password = "changeit".toCharArray();
        Process keytool = new ProcessBuilder(
                Path.of(System.getProperty("java.home"), "bin", "keytool").toString(),
                "-genkeypair", "-alias", "agent", "-keyalg", "RSA", "-keysize", "2048",
                "-storetype", "PKCS12", "-keystore", store.toString(),
                "-storepass", new String(password), "-dname", "CN=localhost")
                .redirectErrorStream(true)
                .redirectOutput(directory.resolve("keytool.log").toFile())
                .start();
        assertTrue(keytool.waitFor(1, TimeUnit.MINUTES), "keytool did not finish");
        assertEquals(0, keytool.exitValue(),
                () -> "keytool failed, see " + directory.resolve("keytool.log"));

        KeyStore keys = KeyStore.getInstance("PKCS12");
        try (InputStream in = Files.newInputStream(store)) {
            keys.load(in, password);
        }
        KeyManagerFactory managers = KeyManagerFactory.getInstance(
                KeyManagerFactory.getDefaultAlgorithm());
        managers.init(keys, password);
        SSLContext context = SSLContext.getInstance("TLS");
        context.init(managers.getKeyManagers(), null, null);
        return context;
    }
}
