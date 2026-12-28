package moe.vitamin.minecraft.mcp.client.mixin;

import io.netty.channel.ChannelHandlerContext;
import io.netty.handler.timeout.TimeoutException;
import java.io.IOException;
import java.util.concurrent.atomic.AtomicReference;
import moe.vitamin.minecraft.mcp.client.game.EndedConnection;
import moe.vitamin.minecraft.mcp.client.game.Rejoin;
import net.minecraft.network.Connection;
import net.minecraft.network.DisconnectionDetails;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Connection.class)
abstract class ConnectionEndMixin implements EndedConnection {

    @Unique
    private final AtomicReference<Rejoin.Cause> vitaminmcp$first = new AtomicReference<>();

    @Shadow
    public abstract boolean isConnected();

    @Inject(
            method = "channelInactive(Lio/netty/channel/ChannelHandlerContext;)V",
            at = @At("HEAD"),
            remap = false)
    private void vitaminmcp$closedByTheOtherSide(ChannelHandlerContext context, CallbackInfo callback) {
        vitaminmcp$end(Rejoin.Cause.LOST);
    }

    @Inject(
            method = "exceptionCaught(Lio/netty/channel/ChannelHandlerContext;Ljava/lang/Throwable;)V",
            at = @At("HEAD"),
            remap = false)
    private void vitaminmcp$failed(ChannelHandlerContext context, Throwable failure, CallbackInfo callback) {
        if (isConnected() && (failure instanceof TimeoutException || failure instanceof IOException)) {
            vitaminmcp$end(Rejoin.Cause.LOST);
        }
    }

    @Inject(method = "disconnect(Lnet/minecraft/network/DisconnectionDetails;)V", at = @At("HEAD"))
    private void vitaminmcp$endedHere(DisconnectionDetails details, CallbackInfo callback) {
        if (isConnected()) {
            vitaminmcp$end(Rejoin.Cause.LEFT);
        }
    }

    @Override
    public void vitaminmcp$end(Rejoin.Cause cause) {
        vitaminmcp$first.compareAndSet(null, cause);
    }

    @Override
    public Rejoin.Cause vitaminmcp$cause() {
        return vitaminmcp$first.get();
    }
}
