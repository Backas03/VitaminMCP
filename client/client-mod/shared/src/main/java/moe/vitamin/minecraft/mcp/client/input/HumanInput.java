package moe.vitamin.minecraft.mcp.client.input;

import java.util.HashSet;
import java.util.Set;
import java.util.function.BooleanSupplier;

public final class HumanInput {

    private static final int ESCAPE = 256;
    private static final int RELEASE = 0;
    private static final int PRESS = 1;

    private final BooleanSupplier running;
    private final BooleanSupplier unseenLayout;
    private final BooleanSupplier unseenSlots;
    private final BooleanSupplier stop;
    private final Set<Integer> buttons = new HashSet<>();
    private boolean escaped;

    public HumanInput(BooleanSupplier running, BooleanSupplier unseenLayout, BooleanSupplier unseenSlots,
            BooleanSupplier stop) {
        this.running = running;
        this.unseenLayout = unseenLayout;
        this.unseenSlots = unseenSlots;
        this.stop = stop;
    }

    public boolean dropped() {
        return running.getAsBoolean();
    }

    public boolean dropsScroll() {
        return dropped() || unseenLayout.getAsBoolean();
    }

    public boolean dropsKey(int key, int action) {
        if (key != ESCAPE) {
            return dropped() || action != RELEASE && unseenSlots.getAsBoolean();
        }
        if (action == PRESS) {
            escaped = stop.getAsBoolean();
        }
        boolean drop = escaped || dropped();
        if (action == RELEASE) {
            escaped = false;
        }
        return drop;
    }

    public boolean dropsButton(int button, int action) {
        if (action == RELEASE) {
            return buttons.remove(button) || dropped();
        }
        if (dropped() || unseenLayout.getAsBoolean()) {
            buttons.add(button);
            return true;
        }
        buttons.remove(button);
        return false;
    }

    public void holding(int button) {
        buttons.add(button);
    }
}
