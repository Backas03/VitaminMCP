package moe.vitamin.minecraft.mcp.client.game;

import java.util.List;
import moe.vitamin.minecraft.mcp.client.input.TextField;
import moe.vitamin.minecraft.mcp.client.mixin.BookEditAccessor;
import moe.vitamin.minecraft.mcp.contract.client.ActExpect;
import net.minecraft.client.Minecraft;
import net.minecraft.client.ToggleKeyMapping;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.player.LocalPlayer;

final class GameRules {

    static final Class<?>[] TYPED = {char.class, int.class};

    private GameRules() {
    }

    static void pick() {
        Minecraft.getInstance().gameRenderer.pick(1.0F);
    }

    static boolean loaded(LocalPlayer player) {
        return true;
    }

    static String controlKey() {
        return Minecraft.ON_OSX ? "key.keyboard.left.win" : "key.keyboard.left.control";
    }

    static String attackRefusedByItem(Minecraft minecraft, ActExpect expect) {
        return null;
    }

    static TextField ownField(Screen screen) {
        if (!(screen instanceof BookEditAccessor book)) {
            return null;
        }
        return book.vitaminmcp$signing()
                ? TextFields.of(book.vitaminmcp$titleField(), book::vitaminmcp$title)
                : TextFields.of(book.vitaminmcp$pageField(), () -> page(book));
    }

    private static String page(BookEditAccessor book) {
        List<String> pages = book.vitaminmcp$pages();
        int page = book.vitaminmcp$page();
        return page >= 0 && page < pages.size() ? pages.get(page) : "";
    }

    static boolean takeToggled(ToggleKeyMapping key) {
        return key.isDown();
    }

    static void handTogglesToScreen() {
    }
}
