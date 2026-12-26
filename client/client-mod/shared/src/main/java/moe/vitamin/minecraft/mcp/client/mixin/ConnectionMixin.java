package moe.vitamin.minecraft.mcp.client.mixin;

import java.util.Locale;
import moe.vitamin.minecraft.mcp.client.ClientControl;
import moe.vitamin.minecraft.mcp.contract.client.PackStatus;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.common.ServerboundResourcePackPacket;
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

    @Inject(method = "send(Lnet/minecraft/network/protocol/Packet;)V", at = @At("HEAD"))
    private void vitaminmcp$packReported(Packet<?> packet, CallbackInfo callback) {
        ClientControl control = ClientControl.active();
        if (control != null && packet instanceof ServerboundResourcePackPacket answer) {
            PackStatus.of(answer.action().name().toLowerCase(Locale.ROOT))
                    .ifPresent(status -> control.diagnosis().packs().reported(this, answer.id(), status));
        }
    }
}
