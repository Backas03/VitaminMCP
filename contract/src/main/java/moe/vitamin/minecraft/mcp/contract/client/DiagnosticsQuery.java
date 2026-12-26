package moe.vitamin.minecraft.mcp.contract.client;

public record DiagnosticsQuery(ClientLogCursor cursor, Long since, int limit) {

    public static final int DEFAULT_LIMIT = 50;
    public static final int MAX_LIMIT = 200;

    public DiagnosticsQuery {
        if (cursor != null && since != null) {
            throw new IllegalArgumentException("Give cursor or since, not both.");
        }
        if (since != null && since < 0) {
            throw new IllegalArgumentException("since must not be negative but was: " + since);
        }
        if (limit < 1 || limit > MAX_LIMIT) {
            throw new IllegalArgumentException("limit must be from 1 to " + MAX_LIMIT + " but was: " + limit);
        }
    }

    public static DiagnosticsQuery latest() {
        return new DiagnosticsQuery(null, null, DEFAULT_LIMIT);
    }
}
