package moe.vitamin.minecraft.mcp.client.access;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.common.net.InetAddresses;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class AllowedServersTest {

    private static final Map<String, List<InetAddress>> NAMES =
            Map.of("dev.example.com", List.of(InetAddresses.forString("192.0.2.7")));

    @Test
    void treatsTheThreeNamesOfThisMachineAsOne() {
        for (String entry : List.of("localhost", "LocalHost", "127.0.0.1", "[::1]", "::1", "[0:0:0:0:0:0:0:1]")) {
            assertTrue(allows(entry, "127.0.0.1", 25565), entry);
            assertTrue(allows(entry, "::1", 40000), entry);
            assertFalse(allows(entry, "192.0.2.7", 25565), entry);
            assertFalse(allows(entry, "127.0.0.2", 25565), entry);
        }
    }

    @Test
    void comparesThePortOnlyWhenOneIsGiven() {
        assertTrue(allows("localhost:25565", "::1", 25565));
        assertFalse(allows("localhost:25565", "127.0.0.1", 25566));
        assertTrue(allows("[2001:db8::1]:25565", "2001:db8::1", 25565));
        assertFalse(allows("[2001:db8::1]:25565", "2001:db8::1", 25566));
        assertTrue(allows("192.0.2.7", "192.0.2.7", 1));
    }

    @Test
    void comparesANameByTheAddressesItStandsFor() {
        assertTrue(allows("dev.example.com", "192.0.2.7", 25565));
        assertFalse(allows("dev.example.com:25566", "192.0.2.7", 25565));
        assertFalse(allows("dev.example.com", "192.0.2.8", 25565));
        assertFalse(allows("gone.example.com", "192.0.2.7", 25565));
        assertTrue(AllowedServers.parse("localhost,dev.example.com").namesHosts());
        assertFalse(AllowedServers.parse(AllowedServers.DEFAULT).namesHosts());
    }

    @Test
    void readsEveryEntryAndAllowsNothingWhenThereIsNone() {
        assertTrue(allows(" 192.0.2.1 , 192.0.2.7:25565 ", "192.0.2.7", 25565));
        assertFalse(allows("", "127.0.0.1", 25565));
        assertFalse(allows("  ", "127.0.0.1", 25565));
    }

    @Test
    void refusesAListItCannotRead() {
        for (String list : List.of("localhost,", ",", "http://localhost", "*", "*.example.com", "192.0.2.0/24",
                "localhost:port", "localhost:70000", "localhost;127.0.0.1", "two words", "[::1")) {
            assertThrows(IllegalArgumentException.class, () -> AllowedServers.parse(list), list);
        }
    }

    @Test
    void writesAnAddressAsAnEntryThatAllowsIt() {
        InetSocketAddress four = server("127.0.0.1", 25565);
        InetSocketAddress six = server("2001:db8::1", 25566);
        assertEquals("127.0.0.1:25565", AllowedServers.entryFor(four));
        assertEquals("[2001:db8::1]:25566", AllowedServers.entryFor(six));
        assertTrue(allows(AllowedServers.entryFor(six), "2001:db8::1", 25566));
    }

    private static boolean allows(String list, String address, int port) {
        return AllowedServers.parse(list)
                .allows(server(address, port), name -> NAMES.getOrDefault(name, List.of()));
    }

    private static InetSocketAddress server(String address, int port) {
        return new InetSocketAddress(InetAddresses.forString(address), port);
    }
}
