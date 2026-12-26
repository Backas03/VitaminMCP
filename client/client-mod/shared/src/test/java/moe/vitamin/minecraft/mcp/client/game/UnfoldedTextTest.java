package moe.vitamin.minecraft.mcp.client.game;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import org.junit.jupiter.api.Test;

class UnfoldedTextTest {

    @Test
    void readsATextOfAsManyPiecesAsItTakes() {
        MutableComponent text = emptyPieces(UnfoldedText.MOST_PIECES - 1).append("end");
        assertTrue(UnfoldedText.fits(text));
        assertEquals("en", UnfoldedText.read(text, 2));
        text.append("more");
        assertFalse(UnfoldedText.fits(text));
        assertEquals("", UnfoldedText.read(text, 2));
    }

    @Test
    void countsAnArgumentOnceForEveryPlaceItCanGoTo() {
        String template = "%s".repeat(99);
        assertTrue(UnfoldedText.fits(Component.translatableWithFallback("vitaminmcp.a", template, emptyPieces(101))));
        assertFalse(UnfoldedText.fits(Component.translatableWithFallback("vitaminmcp.a", template, emptyPieces(102))));
        assertFalse(UnfoldedText.fits(Component.translatable(template, emptyPieces(102))));
        assertTrue(UnfoldedText.fits(Component.translatableWithFallback("vitaminmcp.a", "none", emptyPieces(10_000))));
        assertFalse(UnfoldedText.fits(Component.translatableWithFallback(
                "vitaminmcp.a", "%1$s".repeat(UnfoldedText.MOST_PIECES), 1)));
    }

    @Test
    void countsATextThatGrowsWithoutEndInNoTime() {
        MutableComponent siblings = Component.empty();
        for (int i = 0; i < 60; i++) {
            siblings = Component.empty().append(siblings).append(siblings);
        }
        MutableComponent endless = siblings;
        assertFalse(assertTimeoutPreemptively(Duration.ofSeconds(20), () -> UnfoldedText.fits(endless)));
        assertFalse(assertTimeoutPreemptively(Duration.ofSeconds(20),
                () -> UnfoldedText.fits(GameObjects.endlessText())));
        assertFalse(assertTimeoutPreemptively(Duration.ofSeconds(20),
                () -> UnfoldedText.fits(Component.translatableWithFallback(
                        "vitaminmcp.a", "%s%s", endless, endless))));
    }

    private static MutableComponent emptyPieces(int count) {
        MutableComponent text = Component.empty();
        for (int i = 1; i < count; i++) {
            text.append(Component.empty());
        }
        return text;
    }
}
