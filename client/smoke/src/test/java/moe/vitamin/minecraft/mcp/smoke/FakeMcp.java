package moe.vitamin.minecraft.mcp.smoke;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.Supplier;
import javax.imageio.ImageIO;

final class FakeMcp implements Mcp {

    record Seen(String instanceId, String pairedBy, String phase, BufferedImage picture) {
    }

    final List<String> calls = new ArrayList<>();
    final List<String> commands = new ArrayList<>();
    private final Path shots;
    private final Function<String, Seen> pairing;
    Function<String, Object> clients = session -> List.of();
    Function<String, Boolean> command = line -> true;
    Function<Map<String, Object>, Reply> act = arguments -> {
        throw new AssertionError(ActCalls.TOOL);
    };
    Function<String, String> clientsNote = session -> null;
    Function<Map<String, Object>, Reply> inspects;
    Function<Map<String, Object>, Map<String, Object>> starts = arguments -> Map.of();
    Function<Map<String, Object>, Reply> waits = arguments -> {
        throw new AssertionError("wait_for");
    };
    Function<Map<String, Object>, Reply> scenarios = arguments -> {
        throw new AssertionError("bot_run_scenario");
    };
    List<String> tools = List.of("session_start", "client_inspect", "command_exec");
    int longestSide = 1280;
    boolean synced = true;
    Supplier<String> unasked = () -> null;
    BooleanSupplier settled = () -> true;
    Runnable onClose = () -> {
    };
    String refusal;
    private int sequence;

    FakeMcp(Path shots, Function<String, Seen> pairing) {
        this.shots = shots;
        this.pairing = pairing;
    }

    @Override
    public List<String> tools() {
        return tools;
    }

    @Override
    public Reply call(String tool, Map<String, Object> arguments) {
        calls.add(tool);
        String session = (String) arguments.get("session");
        return switch (tool) {
            case "session_start" -> {
                Map<String, Object> started = new LinkedHashMap<>(Map.of("session", session,
                        "clients", clients.apply(session), "bots", Map.of("available", false)));
                String note = clientsNote.apply(session);
                if (note != null) {
                    started.put("clientsNote", note);
                }
                started.putAll(starts.apply(arguments));
                yield text(started);
            }
            case "command_exec" -> {
                commands.add((String) arguments.get("command"));
                yield text(Map.of("dispatched", command.apply((String) arguments.get("command")),
                        "output", List.of()));
            }
            case "client_inspect" -> inspects == null ? inspect(session) : inspects.apply(arguments);
            case ActCalls.TOOL -> act.apply(arguments);
            case "wait_for" -> waits.apply(arguments);
            case "bot_run_scenario" -> scenarios.apply(arguments);
            default -> throw new AssertionError(tool);
        };
    }

    static Reply text(Map<String, Object> payload) {
        return new Reply(false, Json.write(payload), List.of());
    }

    private Reply inspect(String session) {
        Seen seen = pairing.apply(session);
        if (seen == null) {
            return new Reply(true, refusal != null ? refusal : "no_client: nothing to pair with " + session,
                    List.of());
        }
        try {
            Path file = Files.createDirectories(shots.resolve("id")).resolve(++sequence + ".png");
            Screens.save(seen.picture(), file);
            Map<String, Object> facts = new LinkedHashMap<>();
            facts.put("client", seen.instanceId());
            facts.put("session", session != null ? session : unasked.get());
            if (seen.phase().equals("configuration")) {
                facts.put("screen", FakeClient.PACK_PROMPT);
            }
            facts.put("pairedBy", seen.pairedBy());
            facts.put("phase", seen.phase());
            facts.put("synced", seen.phase().equals("play") && synced);
            facts.put("settled", settled.getAsBoolean());
            facts.put("file", file.toString());
            facts.put("shown", Map.of());
            ByteArrayOutputStream png = new ByteArrayOutputStream();
            ImageIO.write(new BufferedImage(longestSide, 2, BufferedImage.TYPE_INT_RGB), "png", png);
            return new Reply(false, Json.write(facts), List.of(new Image("image/png", png.toByteArray())));
        } catch (IOException e) {
            throw new AssertionError(e);
        }
    }

    @Override
    public void close() {
        onClose.run();
    }
}
