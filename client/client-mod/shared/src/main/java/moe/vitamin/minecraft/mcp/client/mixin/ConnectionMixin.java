package moe.vitamin.minecraft.mcp.client.mixin;

import moe.vitamin.minecraft.mcp.client.ClientControl;
import net.minecraft.network.Connection;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Connection.class)
abstract class ConnectionMixin {

    @Inject(
            method = {
                "initiateServerboundPlayConnection(Ljava/lang/String;I"
                        + "Lnet/minecraft/network/protocol/login/ClientLoginPacketListener;)V",
                "initiateServerboundPlayConnection(Ljava/lang/String;I"
                        + "Lnet/minecraft/network/ProtocolInfo;Lnet/minecraft/network/ProtocolInfo;"
                        + "Lnet/minecraft/network/ClientboundPacketListener;Z)V"
            },
            at = @At("HEAD"),
            require = 2)
    private void vitaminmcp$opened(CallbackInfo callback) {
        ClientControl control = ClientControl.active();
        if (control != null) {
            control.opened((Connection) (Object) this);
        }
    }
}
