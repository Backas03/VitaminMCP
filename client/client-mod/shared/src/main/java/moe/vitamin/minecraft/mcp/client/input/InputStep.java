package moe.vitamin.minecraft.mcp.client.input;

public sealed interface InputStep {

    record Down(String key) implements InputStep {
    }

    record Up(String key) implements InputStep {
    }

    record Move(double x, double y) implements InputStep {
    }

    record Text(String text) implements InputStep {
    }

    record Wait(int ticks) implements InputStep {
    }
}
