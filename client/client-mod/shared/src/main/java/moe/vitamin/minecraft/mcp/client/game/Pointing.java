package moe.vitamin.minecraft.mcp.client.game;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;
import moe.vitamin.minecraft.mcp.client.capture.PlainText;
import moe.vitamin.minecraft.mcp.client.mixin.RecipeChoicesAccessor;
import moe.vitamin.minecraft.mcp.client.mixin.RecipeSearchAccessor;
import moe.vitamin.minecraft.mcp.contract.client.ActTarget;
import net.minecraft.client.gui.components.AbstractStringWidget;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.FittingMultiLineTextWidget;
import net.minecraft.client.gui.components.MultiLineEditBox;
import net.minecraft.client.gui.components.StringWidget;
import net.minecraft.client.gui.components.events.ContainerEventHandler;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.screens.Screen;

final class Pointing {

    private static final int RECIPE_BOOK_BESIDE = 379;
    private static final int RECIPE_BOOK_WIDTH = 147;
    private static final int RECIPE_BOOK_HEIGHT = 166;
    private static final int RECIPE_BOOK_SHIFT = 86;
    private static final int RECIPE_BOOK_TABS = 30;

    record Widget(AbstractWidget widget, List<GuiEventListener> path) {

        double x() {
            return widget.getX() + widget.getWidth() / 2.0;
        }

        double y() {
            return widget.getY() + widget.getHeight() / 2.0;
        }
    }

    private Pointing() {
    }

    static Widget widget(Screen screen, String label, Integer index, BooleanSupplier late) {
        List<Widget> found = new ArrayList<>();
        if (!collect(screen, label, List.of(), found, late)) {
            throw Crosshair.mismatch("Finding labels took too long in this request, so \"" + label + "\" on the screen \""
                    + title(screen) + "\" was not looked for any further and not clicked. Click by x and y instead, or "
                    + "click fewer labels in one request.");
        }
        if (found.isEmpty()) {
            throw Crosshair.mismatch("The screen \"" + title(screen) + "\" shows no button or field with the label \""
                    + label + "\".");
        }
        if (index == null && found.size() > 1) {
            throw Crosshair.mismatch("The screen \"" + title(screen) + "\" shows " + found.size()
                    + " buttons or fields with the label \"" + label + "\". Give an index from 0 to "
                    + (found.size() - 1) + ".");
        }
        int chosen = index == null ? 0 : index;
        if (chosen >= found.size()) {
            throw Crosshair.mismatch("There is no index " + chosen + ". The screen \"" + title(screen) + "\" shows "
                    + found.size() + " with the label \"" + label + "\", counted from 0.");
        }
        Widget widget = found.get(chosen);
        requireClickable(screen, widget, label, widget.x(), widget.y());
        return widget;
    }

    private static boolean collect(
            ContainerEventHandler container, String label, List<GuiEventListener> above, List<Widget> found,
            BooleanSupplier late) {
        GuiEventListener before = null;
        for (GuiEventListener child : container.children()) {
            if (late.getAsBoolean()) {
                return false;
            }
            GuiEventListener previous = before;
            before = child;
            if (above.contains(child) || child instanceof AbstractWidget hidden && !hidden.visible) {
                continue;
            }
            List<GuiEventListener> path = new ArrayList<>(above);
            path.add(child);
            if (child instanceof AbstractWidget widget && !onlyText(widget)
                    && isLabel(labelledBy(widget, previous), label)) {
                found.add(new Widget(widget, path));
            }
            if (child instanceof ContainerEventHandler inner && !collect(inner, label, path, found, late)) {
                return false;
            }
        }
        return true;
    }

    private static boolean onlyText(GuiEventListener widget) {
        return widget instanceof AbstractStringWidget || widget instanceof FittingMultiLineTextWidget;
    }

    private static AbstractWidget labelledBy(AbstractWidget widget, GuiEventListener previous) {
        return widget instanceof MultiLineEditBox && start(widget, PlainText.LONGEST_READ).isBlank()
                && previous instanceof StringWidget text && text.visible ? text : widget;
    }

    private static boolean isLabel(AbstractWidget widget, String label) {
        return start(widget, label.length() + 1).equals(label) || ScreenReader.line(widget.getMessage()).equals(label);
    }

    private static String start(AbstractWidget widget, int longest) {
        return UnfoldedText.read(widget.getMessage(), longest);
    }

    static void requireClickable(Screen screen, Widget found, String label, double x, double y) {
        String what = "\"" + label + "\"";
        if (!found.widget().isActive()) {
            throw Crosshair.mismatch(what + " is there but not active, so it cannot be clicked.");
        }
        if (x < 0 || y < 0 || x >= screen.width || y >= screen.height) {
            throw Crosshair.mismatch(what + " is outside the window.");
        }
        for (GuiEventListener part : found.path()) {
            if (part != found.widget() && part instanceof AbstractWidget area && !area.isMouseOver(x, y)) {
                throw Crosshair.mismatch(what + " is scrolled out of view. Scroll until it shows.");
            }
        }
        String cover = recipeBookOver(screen, x, y);
        ContainerEventHandler container = screen;
        for (GuiEventListener part : found.path()) {
            GuiEventListener first = container.getChildAt(x, y).orElse(null);
            if (cover == null && first != part) {
                cover = first == null ? "something" : describe(first);
            }
            if (part instanceof ContainerEventHandler inner) {
                container = inner;
            }
        }
        if (cover != null) {
            throw Crosshair.mismatch(what + " is covered by " + cover + ", which takes the click first.");
        }
    }

    static String over(Screen screen, double x, double y) {
        String book = recipeBookOver(screen, x, y);
        return book != null ? book : screen.getChildAt(x, y).map(Pointing::describe).orElse(null);
    }

    private static String recipeBookOver(Screen screen, double x, double y) {
        int left = (screen.width - RECIPE_BOOK_WIDTH) / 2 - RECIPE_BOOK_SHIFT;
        int top = (screen.height - RECIPE_BOOK_HEIGHT) / 2;
        boolean inside = x >= left - RECIPE_BOOK_TABS && x < left + RECIPE_BOOK_WIDTH
                && y >= top && y < top + RECIPE_BOOK_HEIGHT;
        for (GuiEventListener child : screen.children()) {
            if (child instanceof RecipeSearchAccessor book && book.vitaminmcp$visible()
                    && (inside || screen.width < RECIPE_BOOK_BESIDE || choosing(book))) {
                return "the recipe book";
            }
        }
        return null;
    }

    private static boolean choosing(RecipeSearchAccessor book) {
        return ((RecipeChoicesAccessor) book.vitaminmcp$page()).vitaminmcp$choices().isVisible();
    }

    static ActTarget at(Screen screen, double x, double y) {
        AbstractWidget under = null;
        GuiEventListener at = screen;
        for (int depth = 0; at instanceof ContainerEventHandler container && depth < 16; depth++) {
            at = container.getChildAt(x, y).orElse(null);
            under = at instanceof AbstractWidget widget ? widget : under;
        }
        if (under != null) {
            return new ActTarget(null, null, null, null, null, ScreenReader.line(under.getMessage()));
        }
        Integer slot = ScreenReader.hoveredSlot(screen);
        return slot == null ? null : new ActTarget(null, null, null, null, slot, null);
    }

    static String title(Screen screen) {
        return PlainText.line(GameWindow.describe(screen));
    }

    private static String describe(GuiEventListener listener) {
        return listener instanceof AbstractWidget widget
                ? "\"" + ScreenReader.line(widget.getMessage()) + "\""
                : "another part of the screen";
    }
}
