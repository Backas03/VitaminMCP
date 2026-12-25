package moe.vitamin.minecraft.mcp.client.game;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.platform.Window;
import java.util.HashSet;
import java.util.Set;
import moe.vitamin.minecraft.mcp.client.input.InputSink;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;

public final class GameInput implements InputSink {

    private final Set<Integer> heldKeyCodes = new HashSet<>();
    private boolean dispatching;

    public boolean holds(int keyCode) {
        return heldKeyCodes.contains(keyCode);
    }

    public boolean dispatching() {
        return dispatching;
    }

    @Override
    public boolean knows(String name) {
        try {
            InputConstants.Key key = InputConstants.getKey(name);
            return key.getType() != InputConstants.Type.SCANCODE && !key.equals(InputConstants.UNKNOWN);
        } catch (IllegalArgumentException unknown) {
            return false;
        }
    }

    @Override
    public void key(String name, boolean down, int modifiers) {
        InputConstants.Key key = InputConstants.getKey(name);
        boolean mouse = key.getType() == InputConstants.Type.MOUSE;
        if (!mouse && down) {
            heldKeyCodes.add(key.getValue());
        } else if (!mouse) {
            heldKeyCodes.remove(key.getValue());
        }
        try {
            dispatch(() -> {
                if (mouse) {
                    InputDispatch.button(key.getValue(), down, modifiers);
                } else {
                    InputDispatch.key(key.getValue(), down, modifiers);
                }
            });
        } finally {
            if (!down) {
                KeyMapping.set(key, false);
            }
        }
    }

    @Override
    public void cursor(double x, double y) {
        Window window = Minecraft.getInstance().getWindow();
        double windowX = x * window.getScreenWidth() / window.getWidth();
        double windowY = y * window.getScreenHeight() / window.getHeight();
        dispatch(() -> InputDispatch.cursor(windowX, windowY));
    }

    @Override
    public void character(int codePoint, int modifiers) {
        dispatch(() -> InputDispatch.character(codePoint, modifiers));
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
