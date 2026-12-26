package moe.vitamin.minecraft.mcp.client.game;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import moe.vitamin.minecraft.mcp.client.GameVersion;
import moe.vitamin.minecraft.mcp.client.input.TextField;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.gui.screens.Screen;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class TextFieldsTest {

    private FakeMinecraft fake;

    @BeforeAll
    static void loadTheGame() throws ReflectiveOperationException {
        FakeMinecraft.load();
    }

    @BeforeEach
    void start() throws ReflectiveOperationException {
        fake = new FakeMinecraft();
    }

    @AfterEach
    void stop() throws ReflectiveOperationException {
        fake.close();
    }

    @Test
    void readsTheFieldThatHasTheFocus() throws ReflectiveOperationException {
        assertNull(TextFields.receiving(null));
        EditBox box = box("say hi", 6, 4);
        Screen chat = fake.show(ChatScreen.class, "Chat", box);
        assertNull(TextFields.receiving(chat));
        focus(chat, box);
        TextField field = TextFields.receiving(chat);
        assertEquals("say hi", field.value());
        assertEquals("say you", field.with("you"));
        GameObjects.set(box, "isEditable", false);
        assertNull(TextFields.receiving(chat));
    }

    @Test
    void cannotReadAFieldOfAnotherMod() throws ReflectiveOperationException {
        Screen chat = fake.show(ChatScreen.class, "Chat");
        assertFalse(TextFields.typesItsOwnWay(ChatScreen.class));
        assertFalse(TextFields.typesItsOwnWay(OtherScreen.class));
        OtherField other = GameObjects.withoutConstructor(OtherField.class);
        assertEquals(!GameVersion.atLeast("1.21.11"), TextFields.typesItsOwnWay(OtherField.class));
        focus(chat, other);
        if (TextFields.typesItsOwnWay(OtherField.class)) {
            assertSame(TextField.UNREADABLE, TextFields.receiving(chat));
        }
        assertNull(TextField.UNREADABLE.value());
        assertTrue(chat.children().isEmpty());
    }

    private static void focus(Screen screen, GuiEventListener on)
            throws ReflectiveOperationException {
        GameObjects.set(screen, "focused", on);
        GameObjects.set(on, "focused", true);
        assertSame(on, screen.getFocused());
    }

    private static EditBox box(String value, int cursor, int mark) throws ReflectiveOperationException {
        EditBox box = GameObjects.withoutConstructor(EditBox.class);
        GameObjects.set(box, "value", value);
        GameObjects.set(box, "cursorPos", cursor);
        GameObjects.set(box, "highlightPos", mark);
        GameObjects.set(box, "isEditable", true);
        box.visible = true;
        box.active = true;
        return box;
    }

    private abstract static class OtherScreen extends Screen {

        private OtherScreen() {
            super(null);
        }
    }

    private static final class OtherField extends EditBox {

        private OtherField() {
            super(null, 0, 0, null);
        }

        public boolean charTyped(char typed, int modifiers) {
            return false;
        }
    }
}
