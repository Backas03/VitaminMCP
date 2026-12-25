package moe.vitamin.minecraft.mcp.smoke;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;

final class McpCamera implements Camera {

    private final Spec spec;
    private final Mcp mcp;
    private final String session;
    private final RunningClient client;
    private final Path shots;

    McpCamera(Spec spec, Mcp mcp, String session, RunningClient client, Path shots) {
        this.spec = spec;
        this.mcp = mcp;
        this.session = session;
        this.client = client;
        this.shots = shots;
    }

    @Override
    public void change(String set) {
        for (String command : spec.texts("server", "show", set)) {
            Mcp.Reply reply = mcp.call("command_exec", Map.of("session", session, "command", command));
            if (reply.error()) {
                throw new SmokeException("command_exec " + command + " failed: " + reply.text());
            }
            Map<String, Object> result = Json.object(Json.parse(reply.text()));
            if (!Boolean.TRUE.equals(result.get("dispatched"))) {
                throw new SmokeException("command refused: " + command + " -> " + reply.text());
            }
            Object output = result.get("output");
            Transport.rejectFailure(command, output == null
                    ? List.of()
                    : Json.array(output).stream().map(String::valueOf).toList());
        }
    }

    @Override
    public Taken take(Path file) {
        long asked = System.nanoTime();
        Inspection inspection = Inspection.take(mcp, session);
        Duration took = Duration.ofNanos(System.nanoTime() - asked);
        inspection.copyTo(file);
        return new Taken(took, inspection.problems(client, "uuid", "play", shots));
    }
}
