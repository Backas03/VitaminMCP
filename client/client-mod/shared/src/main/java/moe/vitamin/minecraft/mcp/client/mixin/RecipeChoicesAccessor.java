package moe.vitamin.minecraft.mcp.client.mixin;

import net.minecraft.client.gui.screens.recipebook.OverlayRecipeComponent;
import net.minecraft.client.gui.screens.recipebook.RecipeBookPage;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(RecipeBookPage.class)
public interface RecipeChoicesAccessor {

    @Accessor("overlay")
    OverlayRecipeComponent vitaminmcp$choices();
}
