package moe.vitamin.minecraft.mcp.client.mixin;

import java.util.function.Supplier;
import moe.vitamin.minecraft.mcp.client.ClientControl;
import net.minecraft.client.renderer.ItemModelShaper;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.resources.ResourceLocation;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ItemModelShaper.class)
abstract class MissingItemModelMixin {

    @Shadow
    @Final
    private Supplier<BakedModel> missingModel;

    @Inject(
            method = "getItemModel(Lnet/minecraft/resources/ResourceLocation;)"
                    + "Lnet/minecraft/client/resources/model/BakedModel;",
            at = @At("RETURN"),
            require = 1)
    private void vitaminmcp$itemModelAsked(ResourceLocation id, CallbackInfoReturnable<BakedModel> callback) {
        ClientControl control = ClientControl.active();
        if (control != null && callback.getReturnValue() == missingModel.get()) {
            control.diagnosis().itemModelMissing(id);
        }
    }

    @Inject(method = "invalidateCache()V", at = @At("HEAD"), require = 1)
    private void vitaminmcp$modelsReplaced(CallbackInfo callback) {
        ClientControl control = ClientControl.active();
        if (control != null) {
            control.diagnosis().modelsReplaced();
        }
    }
}
