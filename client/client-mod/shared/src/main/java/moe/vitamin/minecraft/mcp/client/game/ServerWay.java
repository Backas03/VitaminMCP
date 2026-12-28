package moe.vitamin.minecraft.mcp.client.game;

import io.netty.channel.ChannelFuture;
import java.net.InetSocketAddress;
import java.util.Optional;
import moe.vitamin.minecraft.mcp.client.mixin.ConnectScreenAccessor;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.multiplayer.JoinMultiplayerScreen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.resolver.ResolvedServerAddress;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.client.multiplayer.resolver.ServerNameResolver;
import net.minecraft.network.Connection;

public final class ServerWay implements Rejoin.Way {

    private record Known(ServerAddress asked, InetSocketAddress server) {
    }

    private static volatile Known known;

    private final ConnectScreen screen;
    private final ServerAddress address;
    private final ServerData server;

    public ServerWay(ConnectScreen screen, ServerAddress address, ServerData server) {
        this.screen = screen;
        this.address = address;
        this.server = server;
    }

    public static Optional<InetSocketAddress> known(ServerAddress asked) {
        Known now = known;
        return now != null && now.asked() == asked ? Optional.of(now.server()) : Optional.empty();
    }

    String host() {
        return address.getHost();
    }

    int port() {
        return address.getPort();
    }

    @Override
    public InetSocketAddress lookUp() {
        return ServerNameResolver.DEFAULT.resolveAddress(new ServerAddress(host(), port()))
                .map(ResolvedServerAddress::asInetSocketAddress)
                .orElse(null);
    }

    @Override
    public void connect(InetSocketAddress found) {
        ServerAddress again = new ServerAddress(host(), port());
        known = new Known(again, found);
        ConnectScreen.startConnecting(new JoinMultiplayerScreen(new TitleScreen()), Minecraft.getInstance(), again,
                server, false, null);
    }

    @Override
    public void abort() {
        close();
        Minecraft.getInstance().setScreen(((ConnectScreenAccessor) screen).vitaminmcp$parent());
    }

    void close() {
        ConnectScreenAccessor opened = (ConnectScreenAccessor) screen;
        synchronized (screen) {
            opened.vitaminmcp$abort(true);
            ChannelFuture opening = opened.vitaminmcp$opening();
            if (opening != null) {
                opening.cancel(true);
            }
            Connection connection = opened.vitaminmcp$connection();
            if (connection != null) {
                connection.disconnect(ConnectScreen.ABORT_CONNECTION);
            }
        }
    }
}
