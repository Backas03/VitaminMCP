package moe.vitamin.minecraft.mcp.smoke;

final class JoinStalled extends SmokeException {

    private static final long serialVersionUID = 1L;

    private final String line;

    JoinStalled(String player, String line) {
        super("the server dropped " + player + " before the player was in the world: " + line);
        this.line = line;
    }

    String line() {
        return line;
    }
}
