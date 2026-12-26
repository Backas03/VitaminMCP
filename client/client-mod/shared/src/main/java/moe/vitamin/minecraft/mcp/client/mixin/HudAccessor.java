package moe.vitamin.minecraft.mcp.client.mixin;

import java.util.Comparator;
import net.minecraft.client.gui.Gui;
import net.minecraft.network.chat.Component;
import net.minecraft.world.scores.PlayerScoreEntry;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(Gui.class)
public interface HudAccessor {

    @Accessor("overlayMessageString")
    Component vitaminmcp$actionBar();

    @Accessor("overlayMessageTime")
    int vitaminmcp$actionBarTime();

    @Accessor("title")
    Component vitaminmcp$title();

    @Accessor("subtitle")
    Component vitaminmcp$subtitle();

    @Accessor("titleTime")
    int vitaminmcp$titleTime();

    @Accessor("SCORE_DISPLAY_ORDER")
    static Comparator<PlayerScoreEntry> vitaminmcp$scoreOrder() {
        throw new AssertionError();
    }
}
