package moe.vitamin.minecraft.mcp.client.capture;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import moe.vitamin.minecraft.mcp.contract.client.ClientPhase;
import moe.vitamin.minecraft.mcp.contract.client.PackStatus;
import org.junit.jupiter.api.Test;

class ConditionsTest {

    @Test
    void packsAreLoadedOnlyWhenEveryOneIsAndNothingReloads() {
        assertWaits(List.of("pack"), false);
        assertEquals(List.of("resource_reload"), check(true, PackStatus.SUCCESSFULLY_LOADED).waitingFor());
        assertEquals(new Check(List.of(), false),
                check(false, PackStatus.SUCCESSFULLY_LOADED, PackStatus.SUCCESSFULLY_LOADED));
    }

    @Test
    void saysHowFarThePacksAre() {
        assertWaits(List.of("pack_prompt"), false, PackStatus.WAITING);
        assertWaits(List.of("pack_download"), false, PackStatus.ACCEPTED, PackStatus.SUCCESSFULLY_LOADED);
        assertWaits(List.of("resource_reload"), false, PackStatus.DOWNLOADED);
        assertWaits(List.of("pack_prompt", "pack_download", "resource_reload"), true,
                PackStatus.WAITING, PackStatus.ACCEPTED);
        assertEquals(List.of("pack", "resource_reload"), check(true).waitingFor());
    }

    @Test
    void aFailedPackEndsTheWaitOnceNothingElseIsRunning() {
        for (PackStatus failed : List.of(PackStatus.DECLINED, PackStatus.FAILED_DOWNLOAD, PackStatus.INVALID_URL,
                PackStatus.FAILED_RELOAD, PackStatus.DISCARDED)) {
            String reason = "pack_" + failed.wire();
            assertEquals(new Check(List.of(reason), true), check(false, failed));
            assertEquals(new Check(List.of(reason), true), check(false, PackStatus.SUCCESSFULLY_LOADED, failed));
            assertFalse(check(true, failed).hopeless());
            assertFalse(check(false, failed, PackStatus.WAITING).hopeless());
            assertFalse(check(false, failed, PackStatus.DOWNLOADED).hopeless());
        }
    }

    @Test
    void anyScreenCountsOnlyInPlayAndNotWhileTheTerrainLoads() {
        assertTrue(open("Shop", false, ClientPhase.PLAY, null));
        assertTrue(open("", false, ClientPhase.PLAY, null));
        assertFalse(open(null, false, ClientPhase.PLAY, null));
        assertFalse(open("Loading terrain...", true, ClientPhase.PLAY, null));
        assertFalse(open("Connection Lost", false, ClientPhase.DISCONNECTED, null));
        assertFalse(open("Resource Pack", false, ClientPhase.CONFIGURATION, null));
    }

    @Test
    void aTitleFindsItsScreenInEveryPhase() {
        assertTrue(open("Item Shop (1/3)", false, ClientPhase.PLAY, "Shop"));
        assertFalse(open("Item Shop (1/3)", false, ClientPhase.PLAY, "shop"));
        assertFalse(open(null, false, ClientPhase.PLAY, "Shop"));
        assertTrue(open("Connection Lost", false, ClientPhase.DISCONNECTED, "Connection"));
        assertTrue(open("Resource Pack", false, ClientPhase.CONFIGURATION, "Resource Pack"));
        assertTrue(open("\u00a7aItem \u00a7lShop", false, ClientPhase.PLAY, "Item Shop"));
        assertTrue(open("\u00a7aItem \u00a7lShop", false, ClientPhase.PLAY, "\u00a7lShop"));
    }

    private static Check check(boolean reloading, PackStatus... packs) {
        return Conditions.packsLoaded(List.of(packs), reloading);
    }

    private static void assertWaits(List<String> expected, boolean reloading, PackStatus... packs) {
        assertEquals(new Check(expected, false), check(reloading, packs));
    }

    private static boolean open(String title, boolean loadingTerrain, ClientPhase phase, String wanted) {
        Check check = Conditions.screenOpen(title, loadingTerrain, phase, wanted);
        assertFalse(check.hopeless());
        assertEquals(check.waitingFor().isEmpty() ? List.of() : List.of("screen"), check.waitingFor());
        return check.waitingFor().isEmpty();
    }
}
