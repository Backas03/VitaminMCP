package moe.vitamin.minecraft.mcp.server;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.DirectoryIteratorException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.UnaryOperator;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import moe.vitamin.minecraft.mcp.contract.LocalHandshake;

final class ModJars {

    static final String FOLDER = "VITAMINMCP_CLIENT_MOD_JARS";
    static final String CHECKSUMS = "VITAMINMCP_CHECKSUMS";
    private static final int MOST_BYTES = 16 * 1024 * 1024;

    private static final URI RELEASES =
            URI.create("https://github.com/Backas03/VitaminMCP/releases/download/");
    private static final Duration DOWNLOAD_LIMIT = Duration.ofSeconds(15);
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String PREFIX = "vitaminmcp-client-mod-";
    private static final String SUFFIX = ".jar";
    private static final int MOST_DESCRIPTION_BYTES = 64 * 1024;
    private static final String DEVELOPMENT = "dev";
    private static final List<List<String>> SAME_PROTOCOL = List.of(
            List.of("1.21", "1.21.1"), List.of("1.21.2", "1.21.3"), List.of("1.21.7", "1.21.8"),
            List.of("26.1", "26.1.1", "26.1.2"));

    record ModJar(String minecraftVersion, Path file, boolean verified) {
    }

    private final String release;
    private final String folder;
    private final String checksums;
    private final URI releases;
    private final Duration downloadLimit;

    ModJars(String release, String folder, String checksums, URI releases,
            Duration downloadLimit) {
        this.release = release;
        this.folder = folder == null || folder.isBlank() ? null : folder.strip();
        this.checksums = checksums == null || checksums.isBlank() ? null : checksums;
        this.releases = releases;
        this.downloadLimit = downloadLimit;
    }

    static ModJars of(UnaryOperator<String> environment) {
        return new ModJars(SessionTools.SERVER_VERSION, environment.apply(FOLDER),
                environment.apply(CHECKSUMS), RELEASES, DOWNLOAD_LIMIT);
    }

    ModJar forServer(String serverVersion) {
        return folder == null ? released(serverVersion) : given(serverVersion);
    }

    private ModJar given(String serverVersion) {
        Map<String, Path> jars = new TreeMap<>();
        try {
            Path given = Path.of(folder);
            if (!given.isAbsolute()) {
                throw unusable(FOLDER + " has to be a full path, but it is '" + folder + "'.");
            }
            try (DirectoryStream<Path> files =
                    Files.newDirectoryStream(given, PREFIX + "*" + SUFFIX)) {
                files.forEach(file -> jars.put(versionIn(file.getFileName().toString()), file));
            }
        } catch (InvalidPathException | IOException | DirectoryIteratorException e) {
            throw unusable(FOLDER + " names '" + folder + "', and that folder cannot be read.");
        }
        String minecraft = choose(serverVersion, jars.keySet().stream().toList(), folder,
                "If release " + release + " has a client mod for that version, ask the person who "
                        + "runs this MCP server to put it into that folder, or to remove "
                        + FOLDER + " so that it is downloaded, and do not do it for them. "
                        + "Otherwise use bot_spawn on this server.");
        Path jar = jars.get(minecraft);
        String found = releaseOf(jar);
        if (found == null) {
            throw unusable(jar + " is not a VitaminMCP client mod.");
        }
        if (!DEVELOPMENT.equals(release) && !release.equals(found)) {
            throw unusable(jar + " is of release " + ClientReport.printable(found, 64)
                    + ", but this MCP server is " + release
                    + ". Only a game with the mod of the same release is started.");
        }
        return new ModJar(minecraft, jar, false);
    }

    private static IllegalStateException unusable(String why) {
        return LaunchTools.refused("mod_jar_mismatch", why + " Ask the person who runs this MCP "
                + "server to correct that, and do not change it for them.");
    }

    private static String releaseOf(Path jar) {
        try (ZipFile archive = new ZipFile(jar.toFile())) {
            ZipEntry description = archive.getEntry("fabric.mod.json");
            if (description == null) {
                return null;
            }
            try (InputStream in = archive.getInputStream(description)) {
                JsonNode version = MAPPER.readTree(in.readNBytes(MOST_DESCRIPTION_BYTES))
                        .path("version");
                return version.isTextual() ? version.asText() : null;
            }
        } catch (IOException notAJar) {
            return null;
        }
    }

    private ModJar released(String serverVersion) {
        if (checksums == null) {
            throw LaunchTools.refused("download_failed", "This MCP server was not started with "
                    + "npx, so it has no checksum to check a client mod with, and it downloads "
                    + "none. Ask the person who runs it to start it with npx, or to put the client "
                    + "mods of release " + release + " into a folder and name that folder in "
                    + FOLDER + ". Do not do it for them.");
        }
        JsonNode stamped = stamped();
        String of = stamped.path("version").asText();
        if (!DEVELOPMENT.equals(release) && !release.equals(of)) {
            throw LaunchTools.refused("mod_jar_mismatch", "The launcher that started this MCP "
                    + "server knows the client mods of release " + of + ", but the server is "
                    + release + ". Ask the person to run both from the same release, usually by "
                    + "removing VITAMINMCP_SERVER_JAR, and do not change it for them.");
        }
        Map<String, String> hashes = new TreeMap<>();
        stamped.path("assets").properties().forEach(asset -> {
            if (asset.getKey().startsWith(PREFIX) && asset.getKey().endsWith(SUFFIX)) {
                hashes.put(versionIn(asset.getKey()), asset.getValue().asText());
            }
        });
        String minecraft = choose(serverVersion, hashes.keySet().stream().toList(), "release " + of,
                "Use bot_spawn on this server, or ask the person for a test server of a version "
                        + "that has a client mod.");
        String name = PREFIX + minecraft + SUFFIX;
        Path file = LocalHandshake.directory().resolveSibling("jars").resolve(of).resolve(name);
        if (!isSaved(file, hashes.get(minecraft))) {
            save(download(of + "/" + name, hashes.get(minecraft)), file);
        }
        return new ModJar(minecraft, file, true);
    }

    private JsonNode stamped() {
        try {
            JsonNode stamped = MAPPER.readTree(Files.readAllBytes(Path.of(checksums)));
            if (!stamped.path("version").asText("").isBlank()) {
                return stamped;
            }
        } catch (IOException | InvalidPathException unreadable) {
            throw noChecksums();
        }
        throw noChecksums();
    }

    private IllegalStateException noChecksums() {
        return LaunchTools.refused("download_failed", "The checksums in " + checksums + " cannot "
                + "be read, so no client mod is downloaded. Ask the person to install VitaminMCP "
                + "again, or to put the client mods of release " + release + " into a folder and "
                + "name that folder in " + FOLDER + ". Do not do it for them.");
    }

    private static boolean isSaved(Path file, String expected) {
        try {
            return Files.isRegularFile(file) && Files.size(file) <= MOST_BYTES
                    && sha256(Files.readAllBytes(file)).equals(expected);
        } catch (IOException unreadable) {
            return false;
        }
    }

    private byte[] download(String asset, String expected) {
        URI from = releases.resolve(asset);
        HttpClient http = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .followRedirects(HttpClient.Redirect.NORMAL)
                .connectTimeout(downloadLimit)
                .build();
        try {
            HttpResponse<byte[]> answer = http.sendAsync(
                            HttpRequest.newBuilder(from).timeout(downloadLimit).build(),
                            info -> bounded(from, info))
                    .get(downloadLimit.toMillis(), TimeUnit.MILLISECONDS);
            if (!sha256(answer.body()).equals(expected)) {
                throw LaunchTools.refused("checksum_mismatch", "The client mod from " + from
                        + " is not the file this release was published with, so it was thrown "
                        + "away. Tell the person, and do not take the mod from anywhere else.");
            }
            return answer.body();
        } catch (TimeoutException e) {
            throw notDownloaded(from, "it took over " + downloadLimit.toSeconds() + " seconds");
        } catch (ExecutionException e) {
            throw e.getCause() instanceof IllegalStateException refused
                    ? refused : notDownloaded(from, String.valueOf(e.getCause()));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw notDownloaded(from, "it was interrupted");
        } finally {
            http.shutdownNow();
        }
    }

    private static HttpResponse.BodySubscriber<byte[]> bounded(
            URI from, HttpResponse.ResponseInfo info) {
        if (info.statusCode() != 200) {
            throw notDownloaded(from, "the answer was HTTP " + info.statusCode());
        }
        if (info.headers().firstValueAsLong("Content-Length").orElse(Long.MAX_VALUE)
                > MOST_BYTES) {
            throw notDownloaded(from, "it is over " + MOST_BYTES / 1024 / 1024
                    + " MB or does not say its size");
        }
        return HttpResponse.BodySubscribers.ofByteArray();
    }

    private static IllegalStateException notDownloaded(URI from, String why) {
        return LaunchTools.refused("download_failed", "The client mod could not be downloaded from "
                + from + ": " + why + ". Nothing was started. Check that this computer reaches "
                + "github.com, and call again.");
    }

    private static void save(byte[] jar, Path file) {
        try {
            Files.createDirectories(file.getParent());
            Path unfinished = Files.createTempFile(file.getParent(), PREFIX, ".part");
            try {
                Files.write(unfinished, jar);
                Files.move(unfinished, file, StandardCopyOption.ATOMIC_MOVE,
                        StandardCopyOption.REPLACE_EXISTING);
            } finally {
                Files.deleteIfExists(unfinished);
            }
        } catch (IOException e) {
            throw LaunchTools.refused("download_failed", "The client mod could not be saved as "
                    + file + ": " + e + ". Tell the person.");
        }
    }

    private static String versionIn(String name) {
        return name.substring(PREFIX.length(), name.length() - SUFFIX.length());
    }

    private static String choose(
            String serverVersion, List<String> available, String where, String next) {
        if (available.contains(serverVersion)) {
            return serverVersion;
        }
        return SAME_PROTOCOL.stream()
                .filter(versions -> versions.contains(serverVersion))
                .flatMap(List::stream)
                .filter(available::contains)
                .reduce((older, newer) -> newer)
                .orElseThrow(() -> LaunchTools.refused("version_not_supported", "The server runs "
                        + "Minecraft " + ClientReport.printable(serverVersion, 64)
                        + ", and no client mod here can join that. "
                        + (available.isEmpty()
                                ? "There is no client mod in " + where + ". "
                                : "In " + where + " there are only client mods for: "
                                        + String.join(", ", available) + ". ")
                        + next));
    }

    private static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}
