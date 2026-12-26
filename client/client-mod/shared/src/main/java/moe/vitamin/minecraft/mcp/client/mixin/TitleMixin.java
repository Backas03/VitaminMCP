package moe.vitamin.minecraft.mcp.client.mixin;

import moe.vitamin.minecraft.mcp.client.ClientControl;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Minecraft.class)
abstract class TitleMixin {

    @Inject(method = "createTitle()Ljava/lang/String;", at = @At("RETURN"), cancellable = true)
    private void vitaminmcp$markTitle(CallbackInfoReturnable<String> callback) {
        ClientControl control = ClientControl.active();
        if (control != null && control.titleMark() != null) {
            callback.setReturnValue(callback.getReturnValue() + control.titleMark());
        }
    }
}
