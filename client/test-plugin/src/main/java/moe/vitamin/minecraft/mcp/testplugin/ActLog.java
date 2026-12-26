package moe.vitamin.minecraft.mcp.testplugin;

import java.util.function.Consumer;

record ActLog(Consumer<String> out) {

    static final String PREFIX = "vmcp-act";

    void say(String what, String player, String details) {
        out.accept(PREFIX + " " + what + " " + player + (details.isEmpty() ? "" : " " + details));
    }
}
