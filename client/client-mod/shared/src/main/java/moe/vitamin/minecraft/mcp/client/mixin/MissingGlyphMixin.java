package moe.vitamin.minecraft.mcp.client.mixin;

import com.mojang.blaze3d.font.GlyphInfo;
import moe.vitamin.minecraft.mcp.client.ClientControl;
import net.minecraft.client.gui.font.FontManager;
import net.minecraft.client.gui.font.FontSet;
import net.minecraft.client.gui.font.glyphs.BakedGlyph;
import net.minecraft.client.gui.font.glyphs.SpecialGlyphs;
import net.minecraft.resources.ResourceLocation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(FontSet.class)
abstract class MissingGlyphMixin {

    @Shadow
    public abstract ResourceLocation name();

    @Shadow
    public abstract GlyphInfo getGlyphInfo(int character, boolean filterFishy);

    @Inject(
            method = "computeBakedGlyph(I)Lnet/minecraft/client/gui/font/glyphs/BakedGlyph;",
            at = @At("RETURN"))
    private void vitaminmcp$glyphDrawn(int character, CallbackInfoReturnable<BakedGlyph> callback) {
        ClientControl control = ClientControl.active();
        if (control != null && getGlyphInfo(character, false) == SpecialGlyphs.MISSING
                && !FontManager.MISSING_FONT.equals(name())) {
            control.diagnosis().glyphMissing(name(), character);
        }
    }
}
