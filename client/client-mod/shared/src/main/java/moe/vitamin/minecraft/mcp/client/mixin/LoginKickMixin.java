package moe.vitamin.minecraft.mcp.client.mixin;

import moe.vitamin.minecraft.mcp.client.game.EndedConnection;
import moe.vitamin.minecraft.mcp.client.game.Rejoin;
import net.minecraft.client.multiplayer.ClientHandshakePacketListenerImpl;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.login.ClientboundLoginDisconnectPacket;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ClientHandshakePacketListenerImpl.class)
abstract class LoginKickMixin {

    @Shadow
    @Final
    private Connection connection;

    @Inject(
            method = "handleDisconnect(Lnet/minecraft/network/protocol/login/ClientboundLoginDisconnectPacket;)V",
            at = @At("HEAD"))
    private void vitaminmcp$turnedAway(ClientboundLoginDisconnectPacket message, CallbackInfo callback) {
        ((EndedConnection) connection).vitaminmcp$end(Rejoin.Cause.KICKED);
    }
}
