package moe.vitamin.minecraft.mcp.client.mixin;

import moe.vitamin.minecraft.mcp.client.ClientControl;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.font.glyphs.BakedGlyph;
import net.minecraft.client.gui.font.glyphs.SpecialGlyphs;
import net.minecraft.network.chat.FontDescription;
import net.minecraft.network.chat.Style;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Font.class)
abstract class MissingGlyphMixin {

    @Inject(
            method = "getGlyph(ILnet/minecraft/network/chat/Style;)"
                    + "Lnet/minecraft/client/gui/font/glyphs/BakedGlyph;",
            at = @At("RETURN"))
    private void vitaminmcp$glyphDrawn(
            int character, Style style, CallbackInfoReturnable<BakedGlyph> callback) {
        ClientControl control = ClientControl.active();
        if (control != null && callback.getReturnValue().info() == SpecialGlyphs.MISSING && !style.isObfuscated()
                && style.getFont() instanceof FontDescription.Resource font) {
            control.diagnosis().glyphMissing(font.id(), character);
        }
    }
}
