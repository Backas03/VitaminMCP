package moe.vitamin.minecraft.mcp.client.diagnostics;

import static org.junit.jupiter.api.Assertions.assertEquals;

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
    void cleansALineWithAnAddressThatHasSpaces() {
        String address = "http://127.0.0.1/my pack.zip?token=secret and more";
        packs.pushed(connection, SHOP, address, true);
        assertEquals("Failed to download http://127.0.0.1/my pack.zip now",
                packs.clean("Failed to download " + address + " now"));
    }
}
