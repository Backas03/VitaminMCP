package moe.vitamin.minecraft.mcp.client.mixin;

import java.util.List;
import net.minecraft.client.gui.font.TextFieldHelper;
import net.minecraft.client.gui.screens.inventory.BookEditScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(BookEditScreen.class)
public interface BookEditAccessor {

    @Accessor("isSigning")
    boolean vitaminmcp$signing();

    @Accessor("title")
    String vitaminmcp$title();

    @Accessor("titleEdit")
    TextFieldHelper vitaminmcp$titleField();

    @Accessor("pages")
    List<String> vitaminmcp$pages();

    @Accessor("currentPage")
    int vitaminmcp$page();

    @Accessor("pageEdit")
    TextFieldHelper vitaminmcp$pageField();
}
