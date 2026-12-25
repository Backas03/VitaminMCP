package moe.vitamin.minecraft.mcp.smoke;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import javax.imageio.ImageIO;

record Inspection(Map<String, Object> facts, Mcp.Reply reply) {

    static final int LONGEST_SIDE = 1280;

    static Inspection take(Mcp mcp, String session) {
        Mcp.Reply reply = mcp.call("client_inspect", Map.of("session", session, "what", "screenshot",
                "timeoutMillis", ClientControl.SCREENSHOT_TIMEOUT_MILLIS));
        if (reply.error()) {
            throw new SmokeException("client_inspect " + session + " failed: " + reply.text());
        }
        return new Inspection(Json.object(Json.parse(reply.text())), reply);
    }

    static String refusal(Mcp mcp, String session) {
        Mcp.Reply reply = mcp.call("client_inspect", Map.of("session", session, "what", "screenshot"));
        if (!reply.error()) {
            throw new SmokeException("client_inspect " + session + " was expected to refuse but answered "
                    + reply.text());
        }
        return reply.text();
    }

    List<String> problems(RunningClient client, String pairedBy, String phase, Path shots) {
        List<String> problems = new ArrayList<>();
        expect(problems, "client", client.instanceId());
        expect(problems, "pairedBy", pairedBy);
        expect(problems, "phase", phase);
        if (phase.equals("play")) {
            expect(problems, "synced", true);
        }
        expect(problems, "settled", true);
        if (facts.get("shown") == null) {
            problems.add("no 'shown' in the result");
        }
        if (!(facts.get("file") instanceof String file) || !Files.isRegularFile(Path.of(file))) {
            problems.add("'file' names no file: " + facts.get("file"));
        } else if (!Path.of(file).toAbsolutePath().normalize().startsWith(shots.toAbsolutePath().normalize())) {
            problems.add("'file' is outside " + shots + ": " + file);
        }
        image(problems);
        return problems;
    }

    void copyTo(Path target) {
        if (!(facts.get("file") instanceof String file)) {
            throw new SmokeException("client_inspect returned no file: " + reply.text());
        }
        try {
            Files.createDirectories(target.getParent());
            Files.copy(Path.of(file), target, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            throw new SmokeException("cannot copy " + file + ": " + e);
        }
    }

    private void expect(List<String> problems, String name, Object expected) {
        if (!expected.equals(facts.get(name))) {
            problems.add(name + " is " + facts.get(name) + ", expected " + expected);
        }
    }

    private void image(List<String> problems) {
        if (reply.images().size() != 1) {
            problems.add("expected one image block, got " + reply.images().size());
            return;
        }
        Mcp.Image block = reply.images().getFirst();
        if (!"image/png".equals(block.mimeType())) {
            problems.add("the image block is " + block.mimeType());
        }
        try {
            BufferedImage image = ImageIO.read(new ByteArrayInputStream(block.data()));
            if (image == null) {
                problems.add("the image block is not an image");
            } else if (Math.max(image.getWidth(), image.getHeight()) > LONGEST_SIDE) {
                problems.add("the image block is " + image.getWidth() + "x" + image.getHeight());
            }
        } catch (IOException e) {
            problems.add("the image block cannot be read: " + e);
        }
    }
}
