package moe.vitamin.minecraft.mcp.client.game;

import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;

final class UnfoldedText {

    static final int MOST_PIECES = 10_000;

    private UnfoldedText() {
    }

    static String read(Component text, int longest) {
        return fits(text) ? text.getString(longest) : "";
    }

    static boolean fits(Component text) {
        return pieces(text) <= MOST_PIECES;
    }

    private static long pieces(Component text) {
        long pieces = 1;
        for (Component sibling : text.getSiblings()) {
            if (pieces > MOST_PIECES) {
                return pieces;
            }
            pieces += pieces(sibling);
        }
        if (pieces <= MOST_PIECES) {
            pieces += text.getContents() instanceof TranslatableContents translated
                    ? inserted(translated)
                    : ObjectFallback.of(text.getContents()).map(UnfoldedText::pieces).orElse(0L);
        }
        return Math.min(pieces, MOST_PIECES + 1);
    }

    private static long inserted(TranslatableContents translated) {
        String key = translated.getKey();
        String fallback = translated.getFallback();
        long places = Language.getInstance().getOrDefault(key, fallback == null ? key : fallback)
                .chars().filter(letter -> letter == '%').count();
        long inserted = 0;
        for (Object argument : translated.getArgs()) {
            if (places * inserted > MOST_PIECES || places == 0) {
                break;
            }
            inserted += argument instanceof Component part ? pieces(part) : 1;
        }
        return places * inserted;
    }
}
