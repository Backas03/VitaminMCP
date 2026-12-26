package moe.vitamin.minecraft.mcp.client.diagnostics;

import java.util.Arrays;
import java.util.Iterator;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.function.UnaryOperator;
import moe.vitamin.minecraft.mcp.contract.client.ClientDiagnostics.Problem;

final class LoggedProblems {

    interface Sink {
        void found(String kind, String subject, String detail);
    }

    static final int MOST_LINES = 2_000;
    static final int MOST_LETTERS = 4_000_000;

    static final String MISSING_TEXTURES = "Missing textures in model {}:\n{}";
    static final String MISSING_REFERENCES = "Missing texture references in model {}:\n{}";
    static final String MODEL_NOT_LOADED = "Unable to load model: '{}' referenced from: {}: {}";
    static final String MODEL_NOT_FOUND = "Missing block model: {}";
    static final String QUOTED_MODEL_NOT_FOUND = "Missing block model: '{}'";
    static final String MODEL_FILE = "Failed to load model {}";
    static final String BLOCK_STATE_FILE = "Failed to load blockstate {} from pack {}";
    static final String BLOCK_STATE_VARIANT =
            "Exception loading blockstate definition: '{}' in resourcepack: '{}' for variant: '{}': {}";
    static final String BLOCK_STATE_FAILED = "Exception loading blockstate definition: '{}'";
    static final String BLOCK_STATE_IN_PACK = "Failed to load blockstate definition {} from pack {}";
    static final String BLOCK_STATE = "Failed to load blockstate definition {}";
    static final String ITEM_NOT_PARSED = "Couldn't parse item model '{}' from pack '{}': {}";
    static final String ITEM_FILE = "Failed to open item model {} from pack '{}'";
    static final String FONT_FILE = "Unable to load font '{}' in {} in resourcepack: '{}'";
    static final String ATLAS_FILE = "Failed to parse atlas definition {} in pack {}";

    private final UnaryOperator<String> clean;
    private final AtomicLong letters = new AtomicLong();

    LoggedProblems(UnaryOperator<String> clean) {
        this.clean = clean;
    }

    void reloadStarted() {
        letters.set(0);
    }

    long find(String format, Object[] arguments, Throwable thrown, Sink sink) {
        if (format == null || arguments == null || arguments.length == 0) {
            return 0;
        }
        return switch (format) {
            case MISSING_TEXTURES -> {
                String model = full() ? "" : read(first(arguments));
                yield eachLine(last(arguments), model, line ->
                        sink.found(Problem.MISSING_TEXTURE, textureId(line), "used by " + model));
            }
            case MISSING_REFERENCES -> {
                String model = full() ? "" : read(first(arguments));
                yield eachLine(last(arguments), model, line -> sink.found(Problem.MISSING_TEXTURE,
                        model + "#" + line, model + " names no texture for #" + line));
            }
            case MODEL_NOT_LOADED -> one(sink, Problem.MISSING_MODEL, first(arguments),
                    "used by " + arguments[Math.min(1, arguments.length - 1)] + ": " + last(arguments));
            case MODEL_NOT_FOUND, QUOTED_MODEL_NOT_FOUND -> one(sink, Problem.MISSING_MODEL, first(arguments), null);
            case MODEL_FILE, BLOCK_STATE_FILE, BLOCK_STATE_FAILED, ITEM_FILE, ATLAS_FILE ->
                    one(sink, Problem.INVALID_JSON, first(arguments), reason(arguments, thrown));
            case BLOCK_STATE_VARIANT -> one(sink, Problem.INVALID_JSON, first(arguments), last(arguments));
            case BLOCK_STATE_IN_PACK, BLOCK_STATE ->
                    one(sink, Problem.INVALID_JSON, file("blockstates", arguments), reason(arguments, thrown));
            case ITEM_NOT_PARSED -> one(sink, Problem.INVALID_JSON, file("items", arguments), last(arguments));
            case FONT_FILE ->
                    one(sink, Problem.INVALID_JSON, file("font", arguments), reason(arguments, thrown));
            default -> 0;
        };
    }

    private long one(Sink sink, String kind, String subject, String detail) {
        if (full()) {
            return 1;
        }
        sink.found(kind, read(subject), read(detail));
        return 0;
    }

    private long eachLine(String list, String model, Consumer<String> found) {
        Iterator<String> lines = list.lines().limit(MOST_LINES).iterator();
        long done = 0;
        while (!full() && lines.hasNext()) {
            found.accept(read(lines.next().strip()));
            letters.addAndGet(model.length());
            done++;
        }
        return list.lines().count() - done;
    }

    private boolean full() {
        return letters.get() >= MOST_LETTERS;
    }

    private String read(String text) {
        if (text == null) {
            return null;
        }
        letters.addAndGet(Math.min(text.length(), Diagnosis.LONGEST_RAW));
        return clean.apply(text);
    }

    static String reason(Throwable failure) {
        return failure.getMessage() == null ? failure.getClass().getName() : failure.getMessage();
    }

    private static String reason(Object[] arguments, Throwable thrown) {
        Throwable failure = thrown != null ? thrown : Arrays.stream(arguments)
                .filter(Throwable.class::isInstance).map(Throwable.class::cast).findFirst().orElse(null);
        return failure == null ? null : reason(failure);
    }

    private static String first(Object[] arguments) {
        return String.valueOf(arguments[0]);
    }

    private static String last(Object[] arguments) {
        return String.valueOf(arguments[arguments.length - 1]);
    }

    private static String textureId(String line) {
        int path = line.lastIndexOf(':');
        return line.substring(line.lastIndexOf(':', path - 1) + 1);
    }

    private static String file(String folder, Object[] arguments) {
        String id = first(arguments);
        int path = id.indexOf(':') + 1;
        return id.substring(0, path) + folder + "/" + id.substring(path) + ".json";
    }
}
