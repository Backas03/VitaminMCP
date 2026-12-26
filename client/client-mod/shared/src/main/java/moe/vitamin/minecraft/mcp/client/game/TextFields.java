package moe.vitamin.minecraft.mcp.client.game;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.function.IntSupplier;
import java.util.function.Supplier;
import moe.vitamin.minecraft.mcp.client.input.TextField;
import moe.vitamin.minecraft.mcp.client.mixin.CreativeSearchAccessor;
import moe.vitamin.minecraft.mcp.client.mixin.EditBoxAccessor;
import moe.vitamin.minecraft.mcp.client.mixin.MultiLineEditBoxAccessor;
import moe.vitamin.minecraft.mcp.client.mixin.MultilineTextFieldAccessor;
import moe.vitamin.minecraft.mcp.client.mixin.RecipeSearchAccessor;
import moe.vitamin.minecraft.mcp.client.mixin.SignEditAccessor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.MultiLineEditBox;
import net.minecraft.client.gui.components.MultilineTextField;
import net.minecraft.client.gui.components.events.ContainerEventHandler;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.font.TextFieldHelper;
import net.minecraft.client.gui.screens.Screen;

final class TextFields {

    private static final String GAME = "net.minecraft.";

    private TextFields() {
    }

    static TextField receiving(Screen screen) {
        if (screen == null) {
            return null;
        }
        if (typesItsOwnWay(screen.getClass())) {
            return TextField.UNREADABLE;
        }
        TextField own = GameRules.ownField(screen);
        if (own != null) {
            return own;
        }
        if (screen instanceof SignEditAccessor sign) {
            return of(sign.vitaminmcp$field(), () -> sign.vitaminmcp$lines()[sign.vitaminmcp$line()]);
        }
        if (screen instanceof CreativeSearchAccessor creative) {
            return of(creative.vitaminmcp$search());
        }
        for (GuiEventListener child : screen.children()) {
            if (child instanceof RecipeSearchAccessor book && book.vitaminmcp$visible()) {
                TextField search = of(book.vitaminmcp$search());
                if (search != null) {
                    return search;
                }
            }
        }
        return focused(screen.getFocused());
    }

    private static TextField focused(GuiEventListener start) {
        GuiEventListener at = start;
        while (at != null) {
            if (typesItsOwnWay(at.getClass())) {
                return TextField.UNREADABLE;
            }
            if (at instanceof EditBox box) {
                return of(box);
            }
            if (at instanceof MultiLineEditBox box) {
                return box.visible && box.isFocused() ? of(((MultiLineEditBoxAccessor) box).vitaminmcp$text()) : null;
            }
            at = at instanceof ContainerEventHandler container ? container.getFocused() : null;
        }
        return null;
    }

    static boolean typesItsOwnWay(Class<?> receiver) {
        for (Class<?> type = receiver; type != null && !type.getName().startsWith(GAME); type = type.getSuperclass()) {
            for (Method method : type.getDeclaredMethods()) {
                if (method.getReturnType() == boolean.class
                        && Arrays.equals(method.getParameterTypes(), GameRules.TYPED)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static TextField of(EditBox box) {
        return box == null || !box.canConsumeInput() ? null
                : of(box::getValue, box::getCursorPosition, ((EditBoxAccessor) box)::vitaminmcp$mark);
    }

    private static TextField of(MultilineTextField text) {
        return of(text::value, text::cursor, ((MultilineTextFieldAccessor) text)::vitaminmcp$mark);
    }

    static TextField of(TextFieldHelper helper, Supplier<String> value) {
        return of(value, helper::getCursorPos, helper::getSelectionPos);
    }

    private static TextField of(Supplier<String> value, IntSupplier cursor, IntSupplier mark) {
        return new TextField() {
            @Override
            public String value() {
                return value.get();
            }

            @Override
            public int cursor() {
                return cursor.getAsInt();
            }

            @Override
            public int mark() {
                return mark.getAsInt();
            }
        };
    }
}
