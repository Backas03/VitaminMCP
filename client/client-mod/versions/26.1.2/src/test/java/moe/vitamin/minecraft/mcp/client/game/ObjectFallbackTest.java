package moe.vitamin.minecraft.mcp.client.game;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.objects.AtlasSprite;
import net.minecraft.resources.Identifier;
import org.junit.jupiter.api.Test;

class ObjectFallbackTest {

    private static final AtlasSprite COIN = new AtlasSprite(
            AtlasSprite.DEFAULT_ATLAS, Identifier.fromNamespaceAndPath("marker", "item/coin"));

    @Test
    void readsTheFallbackOfAnObject() {
        assertEquals("a coin", UnfoldedText.read(Component.object(COIN, Component.literal("a coin")), 200));
        assertTrue(UnfoldedText.fits(Component.object(COIN)));
    }

    @Test
    void countsTheFallbackOfAnObject() {
        assertTrue(UnfoldedText.fits(nested(10)));
        assertFalse(UnfoldedText.fits(nested(60)));
        assertEquals("", assertTimeoutPreemptively(
                Duration.ofSeconds(20), () -> UnfoldedText.read(nested(60), 200)));
    }

    private static Component nested(int levels) {
        Component text = Component.empty();
        for (int i = 0; i < levels; i++) {
            text = Component.object(COIN, Component.translatableWithFallback("vitaminmcp.twice", "%1$s%1$s", text));
        }
        return text;
    }
}
