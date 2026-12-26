package moe.vitamin.minecraft.mcp.client.input;

public final class Scale {

    private Scale() {
    }

    public static double convert(double value, int from, int to) {
        return value * to / from;
    }
}
