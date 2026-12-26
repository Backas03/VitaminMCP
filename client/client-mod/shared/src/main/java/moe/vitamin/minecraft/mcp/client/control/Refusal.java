package moe.vitamin.minecraft.mcp.client.control;

import java.util.List;
import moe.vitamin.minecraft.mcp.contract.client.ActFailure;
import moe.vitamin.minecraft.mcp.contract.client.ActStepResult;
import moe.vitamin.minecraft.mcp.contract.client.ClientError;

public final class Refusal extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final int status;
    private final String code;
    private final transient ActFailure progress;

    public Refusal(ClientError error, String message) {
        this(error.status(), error.wire(), message, 0, List.of());
    }

    private Refusal(int status, String code, String message, int ticks, List<ActStepResult> results) {
        super(message);
        this.status = status;
        this.code = code;
        this.progress = new ActFailure(code, message, ticks, results);
    }

    public static Refusal badRequest(String message) {
        return new Refusal(ClientError.BAD_REQUEST, message);
    }

    public static Refusal conflict(String code, String message) {
        return new Refusal(409, code, message, 0, List.of());
    }

    public Refusal after(int ticks, List<ActStepResult> results) {
        return new Refusal(status, code, getMessage(), ticks, results);
    }

    public int status() {
        return status;
    }

    public String code() {
        return code;
    }

    ActFailure progress() {
        return progress;
    }
}
