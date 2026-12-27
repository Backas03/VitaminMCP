package moe.vitamin.minecraft.mcp.contract.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ClientHandshakeTest {

    private static final String ID = "6f0f3f0e-6f7b-4a3e-9a53-0c1f6a2f9d11";
    private static final ClientHandshake HANDSHAKE =
            new ClientHandshake(ID, 50123, "sekrit", ClientWire.VERSION, "0.1.0", "1.21.8");

    @TempDir
    Path home;

    private String realHome;

    @BeforeEach
    void redirectHome() {
        assumeTrue(System.getenv("VITAMINMCP_HOME") == null);
        realHome = System.getProperty("user.home");
        System.setProperty("user.home", home.toString());
    }

    @AfterEach
    void restoreHome() {
        if (realHome != null) {
            System.setProperty("user.home", realHome);
        }
    }

    @Test
    void readsBackWhatItWroteAndLeavesNothingElseBehind() throws IOException {
        HANDSHAKE.write();
        HANDSHAKE.write();

        assertEquals(List.of(HANDSHAKE), ClientHandshake.readAll());
        try (Stream<Path> files = Files.list(ClientHandshake.directory())) {
            assertEquals(List.of(ClientHandshake.fileFor(ID)), files.toList());
        }
    }

    @Test
    void canBeLeftUnderAnotherHome() throws IOException {
        Path other = home.resolve("other");

        HANDSHAKE.writeUnder(other);

        assertEquals(List.of(), ClientHandshake.readAll());
        assertEquals(true, Files.isRegularFile(other.resolve("clients").resolve(ID + ".properties")));
        ClientHandshake.removeUnder(other, ID);
        assertFalse(Files.exists(other.resolve("clients").resolve(ID + ".properties")));
    }

    @Test
    void livesBesideTheAgentsAndGoesAwayWhenRemoved() throws IOException {
        HANDSHAKE.write();
        assertEquals(home.resolve(".vitaminmcp").resolve("clients"), ClientHandshake.directory());

        ClientHandshake.remove(ID);
        ClientHandshake.remove(ID);

        assertEquals(List.of(), ClientHandshake.readAll());
    }

    @Test
    void isReadableOnlyByItsOwner() throws IOException {
        assumeTrue(home.getFileSystem().supportedFileAttributeViews().contains("posix"));
        HANDSHAKE.write();
        assertEquals("rw-------",
                PosixFilePermissions.toString(Files.getPosixFilePermissions(ClientHandshake.fileFor(ID))));
    }

    @Test
    void ignoresFilesThatAreDamagedOrNamedAfterAnotherClient() throws IOException {
        HANDSHAKE.write();
        Path directory = ClientHandshake.directory();
        Files.copy(ClientHandshake.fileFor(ID), directory.resolve("c5ef3347-4593-3f39-8bb1-2eaa40dd986e.properties"));
        Files.writeString(directory.resolve("broken.properties"), "port=not-a-number\n");

        assertEquals(List.of(HANDSHAKE), ClientHandshake.readAll());
    }

    @Test
    void refusesAnIdThatCouldLeaveTheDirectory() {
        for (String id : List.of("", "../agents/25585", "6F0F3F0E-6F7B-4A3E-9A53-0C1F6A2F9D11", "1-1-1-1-1")) {
            assertThrows(IllegalArgumentException.class,
                    () -> new ClientHandshake(id, 50123, "sekrit", 1, "", ""), id);
        }
        assertThrows(IllegalArgumentException.class, () -> ClientHandshake.fileFor("../agents/25585"));
    }

    @Test
    void doesNotPrintTheToken() {
        assertFalse(HANDSHAKE.toString().contains("sekrit"));
    }
}
