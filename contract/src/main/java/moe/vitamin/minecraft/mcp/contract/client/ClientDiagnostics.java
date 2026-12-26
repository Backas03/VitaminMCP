package moe.vitamin.minecraft.mcp.contract.client;

import java.util.List;
import java.util.Objects;

public record ClientDiagnostics(
        String phase,
        long visit,
        boolean synced,
        String syncSkipped,
        Reload reload,
        List<Pack> packs,
        List<Problem> problems,
        long problemsDropped,
        String disconnect,
        Log log) {

    public static final int MOST_PROBLEMS = 200;

    public ClientDiagnostics {
        Objects.requireNonNull(phase, "phase");
        Objects.requireNonNull(reload, "reload");
        Objects.requireNonNull(log, "log");
        packs = packs == null ? List.of() : List.copyOf(packs);
        problems = problems == null ? List.of() : List.copyOf(problems);
    }

    public record Reload(boolean running, String failure) {
    }

    public record Pack(String id, String url, boolean required, String status) {

        public Pack {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(status, "status");
        }
    }

    public record Problem(String kind, String subject, String detail, long count) {

        public static final String MISSING_TEXTURE = "missing_texture";
        public static final String MISSING_MODEL = "missing_model";
        public static final String INVALID_JSON = "invalid_json";
        public static final String MISSING_FONT = "missing_font";
        public static final String MISSING_GLYPH = "missing_glyph";
        public static final String RELOAD_FAILED = "reload_failed";

        public Problem {
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(subject, "subject");
        }
    }

    public record Log(List<LogLine> items, String nextCursor, boolean truncated, long dropped) {

        public Log {
            Objects.requireNonNull(nextCursor, "nextCursor");
            items = items == null ? List.of() : List.copyOf(items);
        }
    }

    public record LogLine(
            long sequence,
            long epochMillis,
            long visit,
            String level,
            String logger,
            String message,
            String thrown) {

        public LogLine {
            Objects.requireNonNull(level, "level");
            Objects.requireNonNull(message, "message");
        }
    }
}
