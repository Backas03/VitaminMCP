package moe.vitamin.minecraft.mcp.client.mixin;

import moe.vitamin.minecraft.mcp.client.ClientControl;
import net.minecraft.client.gui.screens.inventory.AnvilScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(AnvilScreen.class)
abstract class AnvilNameMixin {

    @Inject(method = "onNameChanged(Ljava/lang/String;)V", at = @At("HEAD"), cancellable = true)
    private void vitaminmcp$keepTheName(String name, CallbackInfo callback) {
        ClientControl control = ClientControl.active();
        if (control != null && control.layingOut()) {
            callback.cancel();
        }
    }
}
