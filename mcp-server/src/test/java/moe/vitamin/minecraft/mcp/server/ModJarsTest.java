package moe.vitamin.minecraft.mcp.server;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

@Timeout(60)
class ModJarsTest {

    private static final byte[] MOD = "the released mod".getBytes(StandardCharsets.UTF_8);
    private static final Duration SOON = Duration.ofSeconds(10);

    private interface Answer {
        void to(HttpExchange exchange) throws IOException;
    }

    @TempDir
    Path temporary;

    private final List<String> asked = Collections.synchronizedList(new ArrayList<>());
    private final CountDownLatch closed = new CountDownLatch(1);
    private final ExecutorService threads = Executors.newCachedThreadPool();
    private volatile Answer answer = exchange -> send(exchange, MOD);
    private HttpServer releases;
    private String realHome;
    private Path folder;

    @BeforeEach
    void open() throws IOException {
        assumeTrue(System.getenv("VITAMINMCP_HOME") == null);
        realHome = System.getProperty("user.home");
        System.setProperty("user.home", temporary.toString());
        folder = Files.createDirectory(temporary.resolve("given"));
        releases = HttpServer.create(
                new InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 0);
        releases.setExecutor(threads);
        releases.createContext("/", exchange -> {
            asked.add(exchange.getRequestURI().getPath());
            try (exchange) {
                answer.to(exchange);
            }
        });
        releases.start();
    }

    @AfterEach
    void close() {
        closed.countDown();
        if (releases != null) {
            releases.stop(0);
        }
        threads.shutdownNow();
        if (realHome != null) {
            System.setProperty("user.home", realHome);
        }
    }

    @Test
    void theReleasedJarIsDownloadedOnceAndCheckedAtEveryStart() throws Exception {
        ModJars jars = released("4.1.0", checksums("4.1.0", "1.21.8", "1.21.11"));

        ModJars.ModJar jar = jars.forServer("1.21.8");

        assertEquals("1.21.8", jar.minecraftVersion());
        assertTrue(jar.verified());
        assertEquals(temporary.resolve(
                ".vitaminmcp/jars/4.1.0/vitaminmcp-client-mod-1.21.8.jar"), jar.file());
        assertArrayEquals(MOD, Files.readAllBytes(jar.file()));
        assertEquals(List.of("/4.1.0/vitaminmcp-client-mod-1.21.8.jar"), asked);

        assertEquals(jar, jars.forServer("1.21.8"));
        assertEquals(1, asked.size());

        Files.writeString(jar.file(), "someone else's");
        assertEquals(jar, jars.forServer("1.21.8"));
        assertArrayEquals(MOD, Files.readAllBytes(jar.file()));
        assertEquals(2, asked.size());
    }

    @Test
    void aFileThatIsNotTheReleasedOneIsThrownAway() throws Exception {
        answer = exchange -> send(exchange, "changed on the way".getBytes(StandardCharsets.UTF_8));

        assertRefused("checksum_mismatch", released("4.1.0", checksums("4.1.0", "1.21.8")));
        assertNothingIsSaved();
    }

    @Test
    void theAddressTheReleaseNamesIsFollowed() throws Exception {
        answer = exchange -> {
            if (exchange.getRequestURI().getPath().startsWith("/4.1.0/")) {
                exchange.getResponseHeaders().add("Location", "/elsewhere");
                exchange.sendResponseHeaders(302, -1);
            } else {
                send(exchange, MOD);
            }
        };

        assertTrue(released("4.1.0", checksums("4.1.0", "1.21.8")).forServer("1.21.8").verified());
        assertEquals("/elsewhere", asked.getLast());
    }

    @Test
    void whatCannotBeDownloadedIsSaid() throws Exception {
        String checksums = checksums("4.1.0", "1.21.8");
        for (Map.Entry<String, Answer> each : Map.<String, Answer>of(
                "HTTP 404", exchange -> exchange.sendResponseHeaders(404, -1),
                "over 16 MB", exchange -> exchange.sendResponseHeaders(200, 16 * 1024 * 1024 + 1),
                "does not say its size", exchange -> {
                    exchange.sendResponseHeaders(200, 0);
                    exchange.getResponseBody().write(MOD);
                }).entrySet()) {
            answer = each.getValue();
            String why = assertRefused("download_failed", released("4.1.0", checksums));
            assertTrue(why.contains(each.getKey()), why);
        }
        assertNothingIsSaved();
    }

    @Test
    void aDownloadThatHangsIsGivenUp() throws Exception {
        answer = exchange -> {
            exchange.sendResponseHeaders(200, MOD.length);
            exchange.getResponseBody().write(MOD, 0, 3);
            exchange.getResponseBody().flush();
            try {
                closed.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        };
        long from = System.nanoTime();

        String why = assertRefused("download_failed", new ModJars("4.1.0", null,
                checksums("4.1.0", "1.21.8"), releases(), Duration.ofSeconds(1)));

        assertTrue(why.contains("took over 1 seconds"), why);
        assertTrue(System.nanoTime() - from < SOON.toNanos());
        assertNothingIsSaved();
    }

    @Test
    void aVersionWithoutAModTakesOneOfTheSameProtocolOrNone() throws Exception {
        ModJars jars = released("4.1.0", checksums(
                "4.1.0", "1.21.1", "1.21.3", "1.21.7", "1.21.8", "1.21.11", "26.1.2"));

        for (Map.Entry<String, String> each : Map.of("1.21", "1.21.1", "1.21.2", "1.21.3",
                "1.21.7", "1.21.7", "26.1", "26.1.2", "26.1.1", "26.1.2").entrySet()) {
            assertEquals(each.getValue(), jars.forServer(each.getKey()).minecraftVersion());
        }
        for (String without : List.of("1.21.9", "1.21.10", "1.20.6", "26.2")) {
            assertTrue(assertThrows(IllegalStateException.class, () -> jars.forServer(without))
                    .getMessage().startsWith("version_not_supported: "));
        }
    }

    @Test
    void whatToDoWithoutAModIsSaid() throws Exception {
        String inTheFolder = assertRefused("version_not_supported",
                given("4.1.0", folder.toString()));
        assertTrue(inTheFolder.contains("There is no client mod in " + folder), inTheFolder);
        assertTrue(inTheFolder.contains("If release 4.1.0 has"), inTheFolder);
        assertTrue(inTheFolder.contains("ask the person"), inTheFolder);

        jar("1.21.1", "{\"version\":\"4.1.0\"}");
        jar("1.21.11", "{\"version\":\"4.1.0\"}");
        String others = assertRefused("version_not_supported", given("4.1.0", folder.toString()));
        assertTrue(others.contains("only client mods for: 1.21.1, 1.21.11."), others);

        String released = assertRefused("version_not_supported",
                released("4.1.0", checksums("4.1.0", "1.21.1", "1.21.11")));
        assertTrue(released.contains("only client mods for: 1.21.1, 1.21.11."), released);

        String none = assertRefused("version_not_supported",
                released("4.1.0", checksums("4.1.0")));
        assertTrue(none.contains("There is no client mod in "), none);
        for (String why : List.of(inTheFolder, others, released, none)) {
            assertFalse(why.contains("["), why);
            assertTrue(why.contains("bot_spawn"), why);
        }
    }

    @Test
    void theChecksumsHaveToBeOfTheSameRelease() throws Exception {
        assertTrue(assertRefused("mod_jar_mismatch", released("4.1.0",
                checksums("4.0.0", "1.21.8"))).contains("VITAMINMCP_SERVER_JAR"));
        assertEquals("1.21.8", released("dev", checksums("4.0.0", "1.21.8"))
                .forServer("1.21.8").minecraftVersion());
    }

    @Test
    void withoutChecksumsNothingIsDownloaded() throws Exception {
        assertTrue(assertRefused("download_failed", released("4.1.0", null))
                .contains(ModJars.FOLDER));
        for (String unusable : List.of("not json", "{}", "[]", "")) {
            String why = assertRefused("download_failed", released("4.1.0", Files.writeString(
                    temporary.resolve("broken.json"), unusable).toString()));
            assertTrue(why.contains("Ask the person to install VitaminMCP again"), why);
        }
        assertRefused("download_failed",
                released("4.1.0", temporary.resolve("missing.json").toString()));
        assertEquals(List.of(), asked);
    }

    @Test
    void aFolderComesFirstAndItsJarsAreNotCalledVerified() throws Exception {
        Path given = jar("1.21.8", "{\"version\":\"4.1.0\"}");

        ModJars.ModJar jar = new ModJars("4.1.0", folder.toString(),
                checksums("4.1.0", "1.21.8"), releases(), SOON).forServer("1.21.7");

        assertEquals(new ModJars.ModJar("1.21.8", given, false), jar);
        assertEquals(List.of(), asked);
    }

    @Test
    void aJarOfAnotherReleaseOrOfSomethingElseIsRefused() throws Exception {
        jar("1.21.8", "{\"version\":\"4.0.0\"}");
        String why = assertRefused("mod_jar_mismatch", given("4.1.0", folder.toString()));
        assertTrue(why.contains("4.0.0") && why.contains("4.1.0"), why);
        assertEquals("1.21.8", given("dev", folder.toString()).forServer("1.21.8")
                .minecraftVersion());

        for (String description : new String[] {"{}", "not json", "{\"version\":4}", null}) {
            jar("1.21.8", description);
            assertRefused("mod_jar_mismatch", given("dev", folder.toString()));
        }
        Files.writeString(folder.resolve("vitaminmcp-client-mod-1.21.8.jar"), "not a jar");
        assertRefused("mod_jar_mismatch", given("dev", folder.toString()));
    }

    @Test
    void theFolderHasToBeAFullPathThatCanBeRead() {
        assertRefused("mod_jar_mismatch", given("dev", "jars"));
        assertRefused("mod_jar_mismatch", given("dev", folder.resolve("missing").toString()));
        assertRefused("version_not_supported", given("dev", folder.toString()));
    }

    private ModJars released(String release, String checksums) {
        return new ModJars(release, null, checksums, releases(), SOON);
    }

    private static ModJars given(String release, String folder) {
        return new ModJars(release, folder, null, null, SOON);
    }

    private URI releases() {
        return URI.create("http://127.0.0.1:" + releases.getAddress().getPort() + "/");
    }

    private String checksums(String release, String... versions) throws Exception {
        ObjectNode checksums = new ObjectMapper().createObjectNode().put("version", release);
        checksums.putObject("jars").put("mcp-server.jar", "0");
        ObjectNode assets = checksums.putObject("assets").put("bot-runner-win-x64.exe", "0");
        String hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(MOD));
        for (String version : versions) {
            assets.put("vitaminmcp-client-mod-" + version + ".jar", hash);
        }
        return Files.writeString(temporary.resolve("checksums.json"), checksums.toString())
                .toString();
    }

    private Path jar(String minecraft, String description) throws IOException {
        Path file = folder.resolve("vitaminmcp-client-mod-" + minecraft + ".jar");
        try (ZipOutputStream jar = new ZipOutputStream(Files.newOutputStream(file))) {
            jar.putNextEntry(new ZipEntry(description == null ? "other.json" : "fabric.mod.json"));
            jar.write(String.valueOf(description).getBytes(StandardCharsets.UTF_8));
        }
        return file;
    }

    private void assertNothingIsSaved() throws IOException {
        Path saved = temporary.resolve(".vitaminmcp");
        if (Files.exists(saved)) {
            try (Stream<Path> files = Files.walk(saved)) {
                assertFalse(files.anyMatch(Files::isRegularFile));
            }
        }
    }

    private static String assertRefused(String code, ModJars jars) {
        String why = assertThrows(IllegalStateException.class, () -> jars.forServer("1.21.8"))
                .getMessage();
        assertTrue(why.startsWith(code + ": "), why);
        return why;
    }

    private static void send(HttpExchange exchange, byte[] body) throws IOException {
        exchange.sendResponseHeaders(200, body.length);
        exchange.getResponseBody().write(body);
    }
}
