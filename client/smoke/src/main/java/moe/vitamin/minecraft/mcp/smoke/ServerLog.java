package moe.vitamin.minecraft.mcp.smoke;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

record ServerLog(Path file) {

    static final String PREFIX = "vmcp-act ";

    int mark() {
        return text().length();
    }

    String since(int mark) {
        String text = text();
        return text.substring(Math.min(mark, text.length()));
    }

    String await(int mark, String said, Duration within) {
        try {
            return Await.until("the server to log '" + said + "'", within,
                    () -> lines(mark).stream().filter(line -> line.contains(said)).findFirst().orElse(null));
        } catch (Await.TimedOut e) {
            throw new SmokeException(e.getMessage() + "; the test plugin logged: "
                    + lines(mark).stream().filter(line -> line.contains(PREFIX)).toList());
        }
    }

    List<String> lines(int mark) {
        return since(mark).lines().toList();
    }

    private String text() {
        try {
            return new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new SmokeException("cannot read " + file + ": " + e);
        }
    }
}
