package moe.vitamin.minecraft.mcp.client.capture;

import java.util.regex.Pattern;
import java.util.stream.Collectors;

public final class PlainText {

    private static final int LONGEST_LINE = 200;
    private static final Pattern HIDDEN =
            Pattern.compile("\u00a7.?|[\\p{Cc}\\p{Cf}\\p{Zl}\\p{Zp}]", Pattern.DOTALL);

    private PlainText() {
    }

    public static String line(String text) {
        return text == null ? null : cut(visible(text), LONGEST_LINE);
    }

    public static String lines(String text) {
        return text.lines().map(PlainText::line).collect(Collectors.joining("\n"));
    }

    public static String cut(String text, int longest) {
        return text.codePointCount(0, text.length()) <= longest
                ? text
                : text.substring(0, text.offsetByCodePoints(0, longest));
    }

    static String visible(String text) {
        return HIDDEN.matcher(text).replaceAll("");
    }
}
