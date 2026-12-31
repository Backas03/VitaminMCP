package moe.vitamin.minecraft.mcp.contract.client;

public record RecordRequest(int maxMillis) {

    public static final int MIN_MILLIS = 1_000;
    public static final int MAX_MILLIS = 60_000;

    public RecordRequest {
        if (maxMillis < MIN_MILLIS || maxMillis > MAX_MILLIS) {
            throw new IllegalArgumentException(
                    "maxMillis must be from " + MIN_MILLIS + " to " + MAX_MILLIS + " but was: " + maxMillis);
        }
    }
}
