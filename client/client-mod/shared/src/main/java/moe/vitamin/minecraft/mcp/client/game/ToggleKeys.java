package moe.vitamin.minecraft.mcp.client.game;

import java.util.HashSet;
import java.util.Set;
import moe.vitamin.minecraft.mcp.client.mixin.ToggleKeyAccessor;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.ToggleKeyMapping;

final class ToggleKeys {

    private final Set<ToggleKeyMapping> on = new HashSet<>();

    void save(KeyMapping[] keys) {
        on.clear();
        for (KeyMapping key : keys) {
            if (key instanceof ToggleKeyMapping toggle && GameRules.takeToggled(toggle) && toggles(toggle)) {
                on.add(toggle);
            }
        }
        KeyMapping.resetToggleKeys();
    }

    void restore(KeyMapping[] keys) {
        for (KeyMapping key : keys) {
            if (key instanceof ToggleKeyMapping toggle && toggles(toggle)) {
                letGo(toggle);
                if (on.contains(toggle)) {
                    toggle.setDown(true);
                }
            }
        }
        GameRules.handTogglesToScreen();
        on.clear();
    }

    static void letGo(KeyMapping key) {
        if (key instanceof ToggleKeyMapping toggle) {
            GameRules.takeToggled(toggle);
            ((ToggleKeyAccessor) toggle).vitaminmcp$reset();
        } else {
            key.setDown(false);
        }
    }

    private static boolean toggles(ToggleKeyMapping key) {
        return ((ToggleKeyAccessor) key).vitaminmcp$toggles().getAsBoolean();
    }
}
