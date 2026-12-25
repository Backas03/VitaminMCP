package moe.vitamin.minecraft.mcp.client.control;

import moe.vitamin.minecraft.mcp.contract.client.ClientError;

public final class Refusal extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final int status;
    private final String code;

    public Refusal(ClientError error, String message) {
        this(error.status(), error.wire(), message);
    }

    private Refusal(int status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }

    public static Refusal badRequest(String message) {
        return new Refusal(ClientError.BAD_REQUEST, message);
    }

    public static Refusal conflict(String code, String message) {
        return new Refusal(409, code, message);
    }

    public int status() {
        return status;
    }

    public String code() {
        return code;
    }
}
