package moe.vitamin.minecraft.mcp.client.input;

public interface InputSink {

    boolean knows(String key);

    void key(String key, boolean down, int modifiers);

    void cursor(double x, double y);

    void character(int codePoint, int modifiers);
}
