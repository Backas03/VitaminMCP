package moe.vitamin.minecraft.mcp.client.diagnostics;

import java.util.regex.Pattern;

final class WebAddresses {

    private static final Pattern ADDRESS = Pattern.compile(
            "(https?://)(?:[^\\s/?#]*@)?((?:(?!https?://)[^\\s?#])*+)(?:[?#]\\S*)?", Pattern.CASE_INSENSITIVE);
    private static final Pattern USER = Pattern.compile("^([^/?#]*//)[^/?#]*@");
    private static final Pattern QUERY = Pattern.compile("[?#].*", Pattern.DOTALL);

    private WebAddresses() {
    }

    static String bare(String address) {
        return QUERY.matcher(USER.matcher(address).replaceFirst("$1")).replaceFirst("");
    }

    static String clean(String text) {
        return ADDRESS.matcher(text).replaceAll("$1$2");
    }
}
