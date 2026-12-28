package moe.vitamin.minecraft.mcp.smoke;

import static moe.vitamin.minecraft.mcp.smoke.Checks.require;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class ActAnswers {

    static final String TARGET_MISMATCH = "target_mismatch";
    static final String INPUT_IGNORED = "input_ignored";
    static final String BUSY = "busy";
    static final String CANCELLED = "cancelled";
    static final String CONTROL_DISABLED = "control_disabled";
    static final String CONTROL_REASON = ModConfigFile.NAME;
    static final String NOT_PAIRED = "not_paired";
    static final String NOT_RESTARTED = "not_restarted";
    static final String STILL_CONNECTED = "still connected";
    static final String WAS_SENT = "was sent";
    static final String STILL_JOINING = "still joining";
    static final String BAD_REQUEST = "bad_request";
    static final String NO_WORLD_YET = "no world for [jump]";
    static final String READ_ONLY_REASON = "read_only:";

    static final String OFF_SCREEN = "is not shown on the screen";
    static final String UNDER_THE_BOOK = "covered by the recipe book";
    static final String OUT_OF_REACH = "blocks away and the reach is";
    static final String BEHIND_A_WALL = "but the crosshair is on block";
    static final String NOWHERE_TO_TYPE = "nothing on screen takes text";
    static final String ATTACK_LOCKED = "ignores attacks right now";
    static final String SERVER_REFUSED = "the server put block";
    static final String CURSOR_FULL = "cursor holds an item";
    static final String LINK = "tried to open a link outside the game";
    static final String PERSON = "person at the game";
    static final int SHORTEST_LOCKOUT_SECONDS = 50;
    static final int LONGEST_LOCKOUT_SECONDS = 60;
    private static final Pattern SECONDS = Pattern.compile("(\\d+) (?:more )?seconds?");

    private ActAnswers() {
    }

    static void refused(Mcp.Reply reply, String code, String reason) {
        require(reply.error(), "the action was meant to fail with " + code + " but succeeded: " + reply.text());
        String said = reply.text().toLowerCase(Locale.ROOT);
        require(said.contains(code), "expected " + code + ": " + reply.text());
        require(said.contains(reason),
                "the refusal does not say why, expected '" + reason + "': " + reply.text());
    }

    static int secondsLeft(String said) {
        require(said.contains(PERSON), "the refusal does not say to ask the person at the game: " + said);
        Matcher matcher = SECONDS.matcher(said);
        require(matcher.find(), "the refusal does not name the seconds left: " + said);
        int seconds = Integer.parseInt(matcher.group(1));
        require(seconds >= 1 && seconds <= LONGEST_LOCKOUT_SECONDS,
                "the refusal names " + seconds + " seconds, expected 1 to " + LONGEST_LOCKOUT_SECONDS);
        return seconds;
    }
}
