package moe.vitamin.minecraft.mcp.client.record;

public interface Lens {

    FrameSize open();

    boolean aim(int millis);

    void collect(Film film, boolean all);

    void close();
}
