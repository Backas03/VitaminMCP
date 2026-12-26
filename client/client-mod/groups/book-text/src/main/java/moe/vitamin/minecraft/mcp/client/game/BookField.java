package moe.vitamin.minecraft.mcp.client.game;

import java.util.List;
import moe.vitamin.minecraft.mcp.client.input.TextField;
import moe.vitamin.minecraft.mcp.client.mixin.BookEditAccessor;
import net.minecraft.client.gui.screens.Screen;

final class BookField {

    private BookField() {
    }

    static TextField of(Screen screen) {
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
}
