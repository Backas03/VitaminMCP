package moe.vitamin.minecraft.mcp.client.mixin;

import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.recipebook.RecipeBookComponent;
import net.minecraft.client.gui.screens.recipebook.RecipeBookPage;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(RecipeBookComponent.class)
public interface RecipeSearchAccessor {

    @Accessor("searchBox")
    EditBox vitaminmcp$search();

    @Accessor("recipeBookPage")
    RecipeBookPage vitaminmcp$page();

    @Invoker("isVisible")
    boolean vitaminmcp$visible();
}
