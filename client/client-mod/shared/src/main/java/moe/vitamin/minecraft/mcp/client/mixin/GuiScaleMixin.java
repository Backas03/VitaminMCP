package moe.vitamin.minecraft.mcp.client.mixin;

import com.mojang.blaze3d.platform.Window;
import moe.vitamin.minecraft.mcp.client.ClientControl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

@Mixin(Window.class)
abstract class GuiScaleMixin {

    @ModifyVariable(method = "calculateScale", at = @At("HEAD"), argsOnly = true, ordinal = 0)
    private int vitaminmcp$guiScaleAskedFor(int chosen) {
        ClientControl control = ClientControl.active();
        return control == null ? chosen : control.guiScale(chosen);
    }
}
