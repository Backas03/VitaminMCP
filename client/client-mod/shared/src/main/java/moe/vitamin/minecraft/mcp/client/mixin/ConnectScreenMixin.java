package moe.vitamin.minecraft.mcp.client.mixin;

import moe.vitamin.minecraft.mcp.client.ClientControl;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.TransferState;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ConnectScreen.class)
abstract class ConnectScreenMixin {

    @Inject(
            method = "connect(Lnet/minecraft/client/Minecraft;"
                    + "Lnet/minecraft/client/multiplayer/resolver/ServerAddress;"
                    + "Lnet/minecraft/client/multiplayer/ServerData;"
                    + "Lnet/minecraft/client/multiplayer/TransferState;)V",
            at = @At("HEAD"))
    private void vitaminmcp$connecting(
            Minecraft minecraft, ServerAddress address, ServerData server, TransferState transfer,
            CallbackInfo callback) {
        ClientControl control = ClientControl.active();
        if (control != null) {
            control.connecting((ConnectScreen) (Object) this, address, server);
        }
    }
}
