package moe.vitamin.minecraft.mcp.client.mixin;

import io.netty.channel.ChannelFuture;
import java.net.InetSocketAddress;
import moe.vitamin.minecraft.mcp.client.game.DialedConnection;
import moe.vitamin.minecraft.mcp.client.launch.LaunchedGame;
import net.minecraft.network.Connection;
import net.minecraft.server.network.EventLoopGroupHolder;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Connection.class)
abstract class DialMixin implements DialedConnection {

    @Unique
    private volatile InetSocketAddress vitaminmcp$address;

    @Inject(
            method = "connect(Ljava/net/InetSocketAddress;Lnet/minecraft/server/network/EventLoopGroupHolder;"
                    + "Lnet/minecraft/network/Connection;)Lio/netty/channel/ChannelFuture;",
            at = @At("HEAD"))
    private static void vitaminmcp$rememberDialed(
            InetSocketAddress address, EventLoopGroupHolder eventLoops, Connection connection,
            CallbackInfoReturnable<ChannelFuture> callback) {
        LaunchedGame.dialing(address);
        ((DialedConnection) connection).vitaminmcp$dial(address);
    }

    @Override
    public void vitaminmcp$dial(InetSocketAddress address) {
        vitaminmcp$address = address;
    }

    @Override
    public InetSocketAddress vitaminmcp$dialed() {
        return vitaminmcp$address;
    }
}
