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
        String key = "vitaminmcp.a";
        String template = "%s".repeat(4);
        assertTrue(UnfoldedText.fits(Component.translatableWithFallback(key, template, emptyPieces(2_499))));
        assertFalse(UnfoldedText.fits(Component.translatableWithFallback(key, template, emptyPieces(2_500))));
        assertFalse(UnfoldedText.fits(Component.translatable(template, emptyPieces(2_500))));
        assertTrue(UnfoldedText.fits(Component.translatableWithFallback("vitaminmcp.a", "none", emptyPieces(10_000))));
        assertFalse(UnfoldedText.fits(Component.translatableWithFallback(
                "vitaminmcp.a", "%1$s".repeat(UnfoldedText.MOST_PIECES), 1)));
    }

    @Test
    void countsTheLettersOfATranslation() {
        String longest = "a".repeat((UnfoldedText.MOST_PIECES - 1) * UnfoldedText.LETTERS_PER_PIECE);
        String tooLong = longest + "a".repeat(UnfoldedText.LETTERS_PER_PIECE);
        assertTrue(UnfoldedText.fits(Component.translatableWithFallback("vitaminmcp.a", longest)));
        assertFalse(UnfoldedText.fits(Component.translatableWithFallback("vitaminmcp.a", tooLong)));
        assertTrue(UnfoldedText.fits(Component.keybind("vitaminmcp.key")));
        assertFalse(UnfoldedText.fits(Component.keybind(tooLong)));
    }

    @Test
    void doesNotGoThroughALongTranslationAgainAndAgain() {
        Component translated = Component.translatableWithFallback("vitaminmcp.a", "a".repeat(10_000_000));
        MutableComponent text = Component.empty();
        for (int i = 2; i < UnfoldedText.MOST_PIECES; i++) {
            text.append(translated);
        }
        assertFalse(assertTimeoutPreemptively(Duration.ofSeconds(20), () -> UnfoldedText.fits(text)));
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
