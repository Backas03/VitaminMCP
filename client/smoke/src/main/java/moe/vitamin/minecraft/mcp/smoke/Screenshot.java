package moe.vitamin.minecraft.mcp.smoke;

import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;

record Screenshot(
        byte[] png,
        boolean synced,
        String syncSkipped,
        boolean settled,
        List<Object> waitingFor,
        String phase,
        Long visit,
        String screen,
        boolean focused,
        Integer guiScale,
        long framesDrawn,
        long waitedMillis) {

    private static final long SLOW_FRAME_MILLIS = 800;

    static Screenshot of(Map<String, Object> reply) {
        if (!(reply.get("png") instanceof String png)) {
            throw new SmokeException("the screenshot reply holds no png");
        }
        Object waiting = reply.get("waitingFor");
        return new Screenshot(
                Base64.getDecoder().decode(png),
                Boolean.TRUE.equals(reply.get("synced")),
                (String) reply.get("syncSkipped"),
                Boolean.TRUE.equals(reply.get("settled")),
                waiting == null ? List.of() : new ArrayList<>(Json.array(waiting)),
                (String) reply.get("phase"),
                reply.get("visit") instanceof Number visit ? visit.longValue() : null,
                (String) reply.get("screen"),
                Boolean.TRUE.equals(reply.get("focused")),
                reply.get("guiScale") instanceof Number scale ? scale.intValue() : null,
                reply.get("framesDrawn") instanceof Number frames ? frames.longValue() : 0,
                reply.get("waitedMillis") instanceof Number waited ? waited.longValue() : 0);
    }

    boolean drawnTooSlowlyToSettle() {
        return synced && !settled && waitingFor.equals(List.of("frames"))
                && framesDrawn > 0 && waitedMillis / framesDrawn >= SLOW_FRAME_MILLIS;
    }

    List<String> unready() {
        List<String> problems = new ArrayList<>();
        if (!synced) {
            problems.add("synced is false (" + syncSkipped + ")");
        }
        if (!settled) {
            problems.add("settled is false, waiting for " + waitingFor + " after " + framesDrawn + " frames in "
                    + waitedMillis + " millis");
        }
        return problems;
    }
}
