package moe.vitamin.minecraft.mcp.client.game;

import com.mojang.blaze3d.platform.InputConstants;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.MouseHandler;

final class GameInput {

    private static final long DOUBLE_CLICK_NANOS = TimeUnit.MILLISECONDS.toNanos(260);

    private final Set<Integer> heldKeyCodes = new HashSet<>();
    private boolean dispatching;
    private String clicked;
    private long clickedAt;

    boolean holds(int keyCode) {
        return heldKeyCodes.contains(keyCode);
    }

    boolean dispatching() {
        return dispatching;
    }

    boolean justClicked(String button) {
        return button.equals(clicked) && System.nanoTime() - clickedAt < DOUBLE_CLICK_NANOS;
    }

    static boolean knows(String name) {
        try {
            InputConstants.Key key = InputConstants.getKey(name);
            return key.getType() != InputConstants.Type.SCANCODE && !key.equals(InputConstants.UNKNOWN);
        } catch (IllegalArgumentException unknown) {
            return false;
        }
    }

    static boolean mouse(String name) {
        return InputConstants.getKey(name).getType() == InputConstants.Type.MOUSE;
    }

    void key(String name, boolean down, int modifiers) {
        InputConstants.Key key = InputConstants.getKey(name);
        boolean mouse = key.getType() == InputConstants.Type.MOUSE;
        if (!mouse && down) {
            heldKeyCodes.add(key.getValue());
        } else if (!mouse) {
            heldKeyCodes.remove(key.getValue());
        } else if (down) {
            clicked = name;
            clickedAt = System.nanoTime();
        }
        try {
            if (mouse) {
                button(key.getValue(), down, modifiers);
            } else {
                dispatch(() -> InputDispatch.key(key.getValue(), down, modifiers));
            }
        } finally {
            if (!down) {
                letGo(name);
            }
        }
    }

    void button(int button, boolean down, int modifiers) {
        dispatch(() -> InputDispatch.button(button, down, modifiers));
    }

    void cursor(double x, double y) {
        MouseHandler mouse = Minecraft.getInstance().mouseHandler;
        dispatch(() -> {
            InputDispatch.cursor(mouse.xpos(), mouse.ypos());
            InputDispatch.cursor(x, y);
        });
    }

    void scroll(double amount) {
        dispatch(() -> InputDispatch.scroll(amount));
    }

    void character(int codePoint, int modifiers) {
        dispatch(() -> InputDispatch.character(codePoint, modifiers));
    }

    private static void letGo(String name) {
        for (KeyMapping mapping : Minecraft.getInstance().options.keyMappings) {
            if (mapping.saveString().equals(name)) {
                ToggleKeys.letGo(mapping);
            }
        }
    }

    private void dispatch(Runnable event) {
        dispatching = true;
        try {
            event.run();
        } finally {
            dispatching = false;
        }
    }
}
