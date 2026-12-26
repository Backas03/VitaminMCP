package moe.vitamin.minecraft.mcp.client.diagnostics;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class WebAddresses {

    private static final Pattern ADDRESS = Pattern.compile(
            "(https?://)(?:[^\\s/?#]*@)?((?:(?!https?://)[^\\s?#])*+)(?:[?#]\\S*)?", Pattern.CASE_INSENSITIVE);
    private static final Pattern USER = Pattern.compile("^([^/?#]*//)[^/?#]*@");
    private static final Pattern QUERY = Pattern.compile("[?#].*", Pattern.DOTALL);

    private static final int LONGEST_TAIL = 300;
    private static final Pattern SEPARATOR = Pattern.compile("(?:https?:|[a-z]:)?[\\\\/]", Pattern.CASE_INSENSITIVE);
    private static final Pattern UNFINISHED_LOGIN =
            Pattern.compile("https?://[^\\s/?#]*+\\z", Pattern.CASE_INSENSITIVE);

    private WebAddresses() {
    }

    static String bare(String address) {
        return QUERY.matcher(USER.matcher(address).replaceFirst("$1")).replaceFirst("");
    }

    static String withoutTheCutEnd(String text) {
        Matcher inTheTail = SEPARATOR.matcher(text).region(Math.max(0, text.length() - LONGEST_TAIL), text.length());
        String whole = inTheTail.find() ? text.substring(0, inTheTail.start()) : text;
        Matcher login = UNFINISHED_LOGIN.matcher(whole);
        return login.find() ? whole.substring(0, login.start()) : whole;
    }

    static String clean(String text) {
        return ADDRESS.matcher(text).replaceAll("$1$2");
    }
}
