package moe.vitamin.minecraft.mcp.client.game;

import net.minecraft.client.KeyMapping;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentContents;
import net.minecraft.network.chat.contents.KeybindContents;
import net.minecraft.network.chat.contents.TranslatableContents;

final class UnfoldedText {

    static final int MOST_PIECES = 10_000;
    static final int LETTERS_PER_PIECE = 10;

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
            pieces += inside(text.getContents());
        }
        return Math.min(pieces, MOST_PIECES + 1);
    }

    private static long inside(ComponentContents contents) {
        return switch (contents) {
            case TranslatableContents translated -> translated(translated);
            case KeybindContents key -> pieces(KeyMapping.createNameSupplier(key.getName()).get());
            default -> ObjectFallback.of(contents).map(UnfoldedText::pieces).orElse(0L);
        };
    }

    private static long translated(TranslatableContents translated) {
        String key = translated.getKey();
        String fallback = translated.getFallback();
        String template = Language.getInstance().getOrDefault(key, fallback == null ? key : fallback);
        long letters = template.length() / LETTERS_PER_PIECE;
        return letters > MOST_PIECES ? letters : letters + inserted(template, translated.getArgs());
    }

    private static long inserted(String template, Object[] arguments) {
        long places = template.chars().filter(letter -> letter == '%').count();
        long inserted = 0;
        for (Object argument : arguments) {
            if (places * inserted > MOST_PIECES || places == 0) {
                break;
            }
            inserted += argument instanceof Component part ? pieces(part) : 1;
        }
        return places * inserted;
    }
}
