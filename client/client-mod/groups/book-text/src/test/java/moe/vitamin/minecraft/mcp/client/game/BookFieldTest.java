package moe.vitamin.minecraft.mcp.client.game;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import moe.vitamin.minecraft.mcp.client.input.TextField;
import net.minecraft.client.gui.font.TextFieldHelper;
import net.minecraft.client.gui.screens.inventory.BookEditScreen;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class BookFieldTest {

    @BeforeAll
    static void loadTheGame() throws ReflectiveOperationException {
        FakeMinecraft.load();
    }

    @Test
    void readsThePageOrTheTitleThatIsBeingWritten() throws ReflectiveOperationException {
        try (FakeMinecraft fake = new FakeMinecraft()) {
            BookEditScreen book = fake.show(BookEditScreen.class, "Book");
            GameObjects.set(book, "pages", List.of("first", "second"));
            GameObjects.set(book, "currentPage", 1);
            GameObjects.set(book, "pageEdit", helper("second"));
            GameObjects.set(book, "title", "Name");
            GameObjects.set(book, "titleEdit", helper("Name"));
            TextField page = TextFields.receiving(book);
            assertEquals("second", page.value());
            assertEquals("second!", page.with("!"));
            GameObjects.set(book, "isSigning", true);
            assertEquals("Name", TextFields.receiving(book).value());
        }
    }

    private static TextFieldHelper helper(String value) {
        TextFieldHelper helper = new TextFieldHelper(() -> value, text -> { }, () -> "", text -> { }, text -> true);
        helper.setCursorToEnd();
        return helper;
    }
}
