package moe.vitamin.minecraft.mcp.smoke;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

final class Checks {

    interface Body {
        void run() throws IOException;
    }

    private final Map<String, Object> results = new LinkedHashMap<>();
    private final List<String> failed = new ArrayList<>();
    private final Map<String, Object> notes = new LinkedHashMap<>();
    private final Map<String, Object> skipped = new LinkedHashMap<>();

    private String running;

    String running() {
        return running;
    }

    boolean run(String name, Body body) {
        String outer = running;
        running = name;
        try {
            body.run();
            results.put(name, "passed");
            System.out.println("smoke: " + name + ": passed");
            return true;
        } catch (SmokeException | IOException | IllegalArgumentException | ClassCastException e) {
            results.put(name, String.valueOf(e.getMessage()));
            failed.add(name);
            System.out.println("smoke: " + name + ": " + e.getMessage());
            return false;
        } finally {
            running = outer;
        }
    }

    void skip(String name, String why) {
        skipped.put(name, why);
        System.out.println("smoke: " + name + ": not run: " + why);
    }

    Map<String, Object> skipped() {
        return skipped;
    }

    void note(String name, Object value) {
        notes.put(name, value);
    }

    Map<String, Object> notes() {
        return notes;
    }

    Map<String, Object> results() {
        return results;
    }

    List<String> failed() {
        return failed;
    }

    int exitCode() {
        return failed.isEmpty() && !results.isEmpty() ? Judge.MATCHED : Judge.MISMATCHED;
    }

    static void require(boolean condition, String otherwise) {
        if (!condition) {
            throw new SmokeException(otherwise);
        }
    }
}
