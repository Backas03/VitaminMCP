package moe.vitamin.minecraft.mcp.client.mixin;

import moe.vitamin.minecraft.mcp.client.ClientControl;
import net.minecraft.client.KeyboardHandler;
import net.minecraft.client.input.PreeditEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(KeyboardHandler.class)
abstract class PreeditMixin {

    @Inject(
            method = "preeditCallback(JLnet/minecraft/client/input/PreeditEvent;)V",
            at = @At("HEAD"),
            cancellable = true)
    private void vitaminmcp$dropForeignPreedit(long window, PreeditEvent event, CallbackInfo callback) {
        ClientControl control = ClientControl.active();
        if (control != null && control.dropsHumanInput()) {
            callback.cancel();
        }
    }
}
