package moe.vitamin.minecraft.mcp.client.capture;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.List;
import moe.vitamin.minecraft.mcp.client.control.GameState;
import moe.vitamin.minecraft.mcp.contract.client.ClientPhase;
import org.junit.jupiter.api.Test;

class CaptureTest {

    private static final String CHEST = Character.toString(0x1F4E6);

    @Test
    void keepsAnOrdinaryTitle() {
        assertNull(screen(null));
        assertEquals("Large Chest", screen("Large Chest"));
        assertEquals("a".repeat(200), screen("a".repeat(200)));
    }

    @Test
    void dropsWhatAReaderCannotSee() {
        StringBuilder title = new StringBuilder("Shop");
        for (int hidden : new int[] {0, '\n', '\r', '\t', 0x1b, 0x7f, 0x85, 0x2028, 0x2029, 0x200b, 0x202e, 0xE0041}) {
            title.appendCodePoint(hidden);
        }
        assertEquals("Shop open", screen(title.append(" open").toString()));
    }

    @Test
    void cutsALongTitleWithoutBreakingACharacter() {
        assertEquals("a".repeat(200), screen("a".repeat(5000)));
        assertEquals("a".repeat(199) + CHEST, screen("a".repeat(199) + CHEST + "b"));
        assertEquals("a".repeat(200), screen("\n".repeat(300) + "a".repeat(201)));
    }

    @Test
    void dropsTheOldColourCodesTheGameHides() {
        assertEquals("Shop open", screen("\u00a7aShop \u00a7lopen\u00a7"));
        assertEquals("\ue001 Coins", screen("\ue001 Coins"));
    }

    private static String screen(String title) {
        GameState state = new GameState(true, title, true, false, false, true, null, null, 7, "gpu");
        return new Capture(state, ClientPhase.PLAY, 3, true, null, true, List.of(), 3, 60, null)
                .screenshot(new byte[] {1}, 1, 1, 3).screen();
    }
}
