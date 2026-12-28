package moe.vitamin.minecraft.mcp.client.mixin;

import moe.vitamin.minecraft.mcp.client.ClientControl;
import net.minecraft.client.multiplayer.ClientConfigurationPacketListenerImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ClientConfigurationPacketListenerImpl.class)
abstract class ConfigurationStartMixin {

    @Inject(
            method = "handleEnabledFeatures(Lnet/minecraft/network/protocol/configuration/"
                    + "ClientboundUpdateEnabledFeaturesPacket;)V",
            at = @At("HEAD"))
    private void vitaminmcp$configurationStarted(CallbackInfo callback) {
        ClientControl control = ClientControl.active();
        if (control != null) {
            control.configurationStarted();
        }
    }
}
