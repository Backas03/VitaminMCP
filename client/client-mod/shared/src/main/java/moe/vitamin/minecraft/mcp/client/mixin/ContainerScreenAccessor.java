package moe.vitamin.minecraft.mcp.client.mixin;

import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.world.inventory.Slot;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(AbstractContainerScreen.class)
public interface ContainerScreenAccessor {

    @Accessor("leftPos")
    int vitaminmcp$left();

    @Accessor("topPos")
    int vitaminmcp$top();

    @Accessor("hoveredSlot")
    Slot vitaminmcp$hoveredSlot();

    @Accessor("lastClickSlot")
    Slot vitaminmcp$lastClickSlot();

    @Accessor("lastClickSlot")
    void vitaminmcp$forgetClick(Slot none);
}
