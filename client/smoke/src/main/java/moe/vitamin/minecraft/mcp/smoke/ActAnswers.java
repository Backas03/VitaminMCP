package moe.vitamin.minecraft.mcp.smoke;

import static moe.vitamin.minecraft.mcp.smoke.Checks.require;

import java.util.List;
import java.util.Locale;

final class ActAnswers {

    static final String TARGET_MISMATCH = "target_mismatch";
    static final String INPUT_IGNORED = "input_ignored";
    static final String BUSY = "busy";
    static final String CANCELLED = "cancelled";
    static final String CONTROL_DISABLED = "control_disabled";
    static final String CONTROL_REASON = ModConfigFile.NAME;
    static final String READ_ONLY_REASON = "read-only";

    static final List<String> OFF_SCREEN = List.of("outside", "off the screen", "off screen", "off-screen",
            "not on the screen");
    static final List<String> UNDER_THE_BOOK = List.of("recipe");
    static final List<String> OUT_OF_REACH = List.of("reach");
    static final List<String> BEHIND_A_WALL = List.of("stone", "block");
    static final List<String> NOWHERE_TO_TYPE = List.of("text", "type", "character");
    static final List<String> ATTACK_LOCKED = List.of("attack");
    static final List<String> SERVER_REFUSED = List.of("server", "refus", "came back", "put back");

    private ActAnswers() {
    }

    static void refused(Mcp.Reply reply, String code, List<String> reasons) {
        require(reply.error(), "the action was meant to fail with " + code + " but succeeded: " + reply.text());
        String said = reply.text().toLowerCase(Locale.ROOT);
        require(said.contains(code), "expected " + code + ": " + reply.text());
        require(reasons.stream().anyMatch(said::contains),
                "the refusal does not say why, expected one of " + reasons + ": " + reply.text());
    }
}
