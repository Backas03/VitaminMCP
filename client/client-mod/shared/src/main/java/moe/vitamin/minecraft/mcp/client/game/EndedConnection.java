package moe.vitamin.minecraft.mcp.client.game;

public interface EndedConnection {

    void vitaminmcp$end(Rejoin.Cause cause);

    Rejoin.Cause vitaminmcp$cause();
}
