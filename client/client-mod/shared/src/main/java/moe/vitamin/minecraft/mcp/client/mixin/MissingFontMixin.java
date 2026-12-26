package moe.vitamin.minecraft.mcp.client.mixin;

import moe.vitamin.minecraft.mcp.client.ClientControl;
import net.minecraft.client.gui.font.FontManager;
import net.minecraft.client.gui.font.FontSet;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(FontManager.class)
abstract class MissingFontMixin {

    @Shadow
    @Final
    private FontSet missingFontSet;

    @Inject(method = "getFontSetRaw", at = @At("RETURN"))
    private void vitaminmcp$fontLookedUp(@Coerce Object font, CallbackInfoReturnable<FontSet> callback) {
        ClientControl control = ClientControl.active();
        if (control != null && callback.getReturnValue() == missingFontSet) {
            control.diagnosis().fontMissing(font);
        }
    }

    @Inject(method = "apply", at = @At("HEAD"))
    private void vitaminmcp$fontsReplaced(CallbackInfo callback) {
        ClientControl control = ClientControl.active();
        if (control != null) {
            control.diagnosis().fontsReplaced();
        }
    }
}
