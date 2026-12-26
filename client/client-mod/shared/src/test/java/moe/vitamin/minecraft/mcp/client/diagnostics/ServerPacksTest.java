package moe.vitamin.minecraft.mcp.client.diagnostics;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.util.List;
import java.util.UUID;
import moe.vitamin.minecraft.mcp.contract.client.ClientDiagnostics;
import moe.vitamin.minecraft.mcp.contract.client.PackStatus;
import org.junit.jupiter.api.Test;

class ServerPacksTest {

    private static final UUID SHOP = new UUID(1, 1);
    private static final UUID MENU = new UUID(2, 2);

    private final Object connection = new Object();
    private final ServerPacks packs = new ServerPacks();

    @Test
    void followsAPackFromTheOfferToTheAnswer() {
        packs.pushed(connection, SHOP, "http://user:s@127.0.0.1/shop.zip?token=s", true);
        packs.pushed(connection, MENU, "http://127.0.0.1/menu.zip", false);
        assertEquals(List.of(
                new ClientDiagnostics.Pack(SHOP.toString(), "http://127.0.0.1/shop.zip", true, "waiting"),
                new ClientDiagnostics.Pack(MENU.toString(), "http://127.0.0.1/menu.zip", false, "waiting")),
                packs.on(connection));

        packs.reported(connection, SHOP, PackStatus.ACCEPTED);
        packs.reported(connection, MENU, PackStatus.FAILED_DOWNLOAD);
        packs.reported(connection, new UUID(3, 3), PackStatus.ACCEPTED);
        assertEquals(List.of(PackStatus.ACCEPTED, PackStatus.FAILED_DOWNLOAD), packs.statuses(connection));
        packs.pushed(connection, SHOP, "http://127.0.0.1/shop2.zip", true);
        assertEquals(List.of(PackStatus.FAILED_DOWNLOAD, PackStatus.WAITING), packs.statuses(connection));
    }

    @Test
    void forgetsAPackTheServerTookBack() {
        packs.pushed(connection, SHOP, "http://127.0.0.1/shop.zip", true);
        packs.pushed(connection, MENU, "http://127.0.0.1/menu.zip", true);
        packs.popped(connection, SHOP);
        packs.reported(connection, SHOP, PackStatus.DISCARDED);
        assertEquals(List.of(MENU.toString()), packs.on(connection).stream().map(ClientDiagnostics.Pack::id).toList());
        packs.poppedAll(connection);
        assertEquals(List.of(), packs.on(connection));
    }

    @Test
    void belongsToOneConnection() {
        packs.pushed(connection, SHOP, "http://127.0.0.1/shop.zip", true);
        Object other = new Object();
        packs.reported(other, SHOP, PackStatus.ACCEPTED);
        packs.popped(other, SHOP);
        packs.poppedAll(other);
        assertEquals(List.of(), packs.on(other));
        assertEquals(List.of(), packs.statuses(other));
        assertEquals(List.of(), packs.on(null));
        assertEquals(List.of(PackStatus.WAITING), packs.statuses(connection));

        packs.pushed(other, MENU, "http://127.0.0.1/menu.zip", true);
        assertEquals(List.of(), packs.on(connection));
        assertEquals(1, packs.on(other).size());
    }

    @Test
    void keepsOnlyTheNewestPacks() {
        for (int i = 0; i < ServerPacks.MOST_PACKS + 10; i++) {
            packs.pushed(connection, new UUID(9, i), "http://127.0.0.1/" + i, true);
        }
        packs.reported(connection, new UUID(9, 0), PackStatus.FAILED_DOWNLOAD);
        List<ClientDiagnostics.Pack> kept = packs.on(connection);
        assertEquals(64, kept.size());
        assertEquals("http://127.0.0.1/10", kept.getFirst().url());
        assertEquals("http://127.0.0.1/73", kept.getLast().url());
        assertFalse(packs.statuses(connection).contains(PackStatus.FAILED_DOWNLOAD));
    }

    @Test
    void cleansALineWithAnAddressThatHasSpaces() {
        String address = "HTTP://user:pass word@127.0.0.1/my pack.zip?token=secret and more";
        packs.pushed(connection, SHOP, " " + address, true);
        packs.pushed(connection, MENU, address + " than that", true);
        assertEquals("Failed to download HTTP://127.0.0.1/my pack.zip now",
                packs.clean("Failed to download " + address.replace("HTTP", "http") + " now"));
        assertEquals("HTTP://127.0.0.1/my pack.zip", packs.clean(address + " than that"));
    }

    @Test
    void remembersOnlyAddressesOnTheWeb() {
        for (String other : List.of(
                "aaa a?q", "ftp://127.0.0.1/a b?q", "level://a b?q", "see http://127.0.0.1/a?q b")) {
            packs.pushed(connection, SHOP, other, true);
            assertEquals("x " + other + " y", packs.clean("x " + other + " y"));
        }
        packs.pushed(connection, SHOP, "hTTps://127.0.0.1/a pack?b c", true);
        for (int i = 0; i < ServerPacks.MOST_PACKS; i++) {
            packs.pushed(connection, SHOP, "level://" + i + " a", true);
        }
        assertEquals("x hTTps://127.0.0.1/a pack y", packs.clean("x httpS://127.0.0.1/a pack?b c y"));
    }

    @Test
    void replacesTheLongestOfTheAddressesThatStartTheSame() {
        for (String end : List.of("?1 2", "", "?1", "?2 1", "?1 2 3 4", "?1 2 4")) {
            packs.pushed(connection, SHOP, "http://127.0.0.1/a b" + end, true);
        }
        String shown = "http://127.0.0.1/a b";
        for (String[] line : new String[][] {{"?1 2 3 4", ""}, {"?1 2 4", ""}, {"?1 2", " 3"}, {"?1", " 3"},
                {"?2 1", "?2"}, {"", "?3"}, {"", ""}}) {
            assertEquals("x " + shown + line[1], packs.clean("x " + shown + line[0] + line[1]));
        }
        assertEquals("http://" + shown + shown + " y",
                packs.clean("http://" + shown + "?1 2 3 4" + shown + "?1 y"));
    }

    @Test
    void cutsALongAddressWithoutLettingItsEndOut() {
        String address = "http://127.0.0.1/my pack" + "a".repeat(5_000) + "?token=secret";
        packs.pushed(connection, SHOP, address, true);
        String kept = packs.on(connection).getFirst().url();
        assertEquals(ServerPacks.LONGEST_ADDRESS, kept.length());
        assertEquals("Failed " + kept, packs.clean("Failed " + address + "\nmore"));
    }

    @Test
    void leavesTheTextAsItIsWhenNoAddressHadSpaces() {
        packs.pushed(connection, SHOP, "http://127.0.0.1/shop.zip?token=secret", true);
        String line = new String("Failed http://127.0.0.1/shop.zip?token=secret");
        assertSame(line, packs.clean(line));
    }

    @Test
    void cleansTheAddressOfAPackTheServerTookBack() {
        String address = "http://127.0.0.1/my pack.zip?token=secret and more";
        packs.pushed(connection, SHOP, address, true);
        packs.popped(connection, SHOP);
        assertEquals("http://127.0.0.1/my pack.zip", packs.clean(address));
        packs.poppedAll(connection);
        packs.pushed(new Object(), MENU, "http://127.0.0.1/menu.zip", true);
        assertEquals("http://127.0.0.1/my pack.zip", packs.clean(address));
    }

    @Test
    void remembersOnlyTheNewestAddressesWithSpaces() {
        for (int i = 0; i <= ServerPacks.MOST_PACKS; i++) {
            packs.pushed(connection, SHOP, "http://127.0.0.1/my pack?" + i + "=a b", true);
        }
        assertEquals("http://127.0.0.1/my pack?0=a b", packs.clean("http://127.0.0.1/my pack?0=a b"));
        assertEquals("http://127.0.0.1/my pack", packs.clean("http://127.0.0.1/my pack?1=a b"));
        assertEquals("http://127.0.0.1/my pack", packs.clean("http://127.0.0.1/my pack?64=a b"));
    }
}
