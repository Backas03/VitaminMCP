package moe.vitamin.minecraft.mcp.client.mixin;

import java.util.Map;
import moe.vitamin.minecraft.mcp.client.ClientControl;
import net.minecraft.client.resources.model.ModelManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ModelManager.class)
abstract class MissingItemModelMixin {

    @Shadow
    private Map<?, ?> bakedItemStackModels;

    @Inject(method = "getItemModel", at = @At("HEAD"), require = 1)
    private void vitaminmcp$itemModelAsked(@Coerce Object id, CallbackInfoReturnable<?> callback) {
        ClientControl control = ClientControl.active();
        if (control != null && !bakedItemStackModels.containsKey(id)) {
            control.diagnosis().itemModelMissing(id);
        }
    }

    @Inject(method = "apply", at = @At("HEAD"), require = 1)
    private void vitaminmcp$modelsReplaced(CallbackInfo callback) {
        ClientControl control = ClientControl.active();
        if (control != null) {
            control.diagnosis().modelsReplaced();
        }
    }
}
