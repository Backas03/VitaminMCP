package moe.vitamin.minecraft.mcp.contract.client;

public final class ClientWire {

    public static final int VERSION = 1;
    public static final String HELLO = "/v1/hello";
    public static final String SCREENSHOT = "/v1/screenshot";
    public static final String STATE = "/v1/state";
    public static final String DIAGNOSTICS = "/v1/diagnostics";
    public static final String WAIT = "/v1/wait";
    public static final String ACT = "/v1/act";
    public static final String REJOIN = "/v1/rejoin";
    public static final String RECORD = "/v1/record";
    public static final String RECORD_FRAMES = "/v1/record/frames";
    public static final int MAX_REQUEST_BYTES = 64 * 1024;
    public static final int MAX_RESPONSE_BYTES = 32 * 1024 * 1024;

    private ClientWire() {
    }
}
