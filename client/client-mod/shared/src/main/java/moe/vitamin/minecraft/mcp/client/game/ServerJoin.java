package moe.vitamin.minecraft.mcp.client.game;

import java.net.InetSocketAddress;
import moe.vitamin.minecraft.mcp.client.access.AllowedServers;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.resolver.ServerAddress;

public final class ServerJoin {

    private ServerJoin() {
    }

    public static void to(InetSocketAddress server) {
        Minecraft minecraft = Minecraft.getInstance();
        minecraft.execute(() -> {
            ServerData data = data(server);
            ConnectScreen.startConnecting(
                    new TitleScreen(), minecraft, ServerAddress.parseString(data.ip), data, false, null);
        });
    }

    static ServerData data(InetSocketAddress server) {
        return new ServerData("VitaminMCP", AllowedServers.entryFor(server), ServerData.Type.OTHER);
    }
}
