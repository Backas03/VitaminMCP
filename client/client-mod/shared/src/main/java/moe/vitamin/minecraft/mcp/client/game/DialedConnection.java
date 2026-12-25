package moe.vitamin.minecraft.mcp.client.game;

import java.net.InetSocketAddress;

public interface DialedConnection {

    void vitaminmcp$dial(InetSocketAddress address);

    InetSocketAddress vitaminmcp$dialed();
}
