package moe.vitamin.minecraft.mcp.client.mixin;

import moe.vitamin.minecraft.mcp.client.ClientControl;
import moe.vitamin.minecraft.mcp.client.game.PlayProtocol;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.ping.ClientboundPongResponsePacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ClientPacketListener.class)
abstract class PongMixin {

    @Inject(
            method = "handlePongResponse(Lnet/minecraft/network/protocol/ping/ClientboundPongResponsePacket;)V",
            at = @At("HEAD"),
            cancellable = true)
    private void vitaminmcp$takeOwnPong(ClientboundPongResponsePacket pong, CallbackInfo callback) {
        ClientControl control = ClientControl.active();
        if (control != null && control.ownsPing(pong.time())) {
            PlayProtocol.continueOnGameThread(pong, (ClientPacketListener) (Object) this);
            control.answered(pong.time());
            callback.cancel();
        }
    }
}
