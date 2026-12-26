package moe.vitamin.minecraft.mcp.client.mixin;

import net.minecraft.client.gui.font.TextFieldHelper;
import net.minecraft.client.gui.screens.inventory.AbstractSignEditScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(AbstractSignEditScreen.class)
public interface SignEditAccessor {

    @Accessor("messages")
    String[] vitaminmcp$lines();

    @Accessor("line")
    int vitaminmcp$line();

    @Accessor("signField")
    TextFieldHelper vitaminmcp$field();
}
