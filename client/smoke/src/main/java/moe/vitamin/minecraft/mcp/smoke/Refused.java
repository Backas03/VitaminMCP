package moe.vitamin.minecraft.mcp.smoke;

final class Refused extends SmokeException {

    private static final long serialVersionUID = 1L;

    private final String code;

    Refused(String message, String code) {
        super(message);
        this.code = code;
    }

    String code() {
        return code;
    }
}
