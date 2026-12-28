package moe.vitamin.minecraft.mcp.contract.client;

import java.util.List;
import java.util.Objects;

public record ClientState(
        String phase,
        long visit,
        boolean synced,
        String syncSkipped,
        long frame,
        int fps,
        boolean focused,
        boolean minimized,
        boolean reloading,
        boolean terrainReady,
        Player player,
        Screen screen,
        Hud hud,
        Window window) {

    public static final int MOST_SLOTS = 200;
    public static final int MOST_TOOLTIP_LINES = 40;
    public static final int MOST_BOSS_BARS = 20;

    public ClientState {
        Objects.requireNonNull(phase, "phase");
    }

    public record Player(double x, double y, double z, float yaw, float pitch, String dimension) {
    }

    public record Screen(String type, String title, boolean container, List<Slot> slots, boolean truncated) {

        public Screen {
            Objects.requireNonNull(type, "type");
            slots = slots == null ? List.of() : List.copyOf(slots);
        }
    }

    public record Slot(
            int slot, String inventory, int index, int x, int y, int width, int height, Item item) {

        public static final String MENU = "menu";
        public static final String PLAYER = "player";

        public Slot {
            Objects.requireNonNull(inventory, "inventory");
        }

        public SlotArea area() {
            return new SlotArea(slot, x, y, width, height);
        }
    }

    public record Item(String id, int count, String name, List<String> tooltip) {

        public Item {
            Objects.requireNonNull(id, "id");
            tooltip = tooltip == null ? List.of() : List.copyOf(tooltip);
        }
    }

    public record Hud(List<BossBar> bossBars, String actionBar, String title, String subtitle, Sidebar sidebar,
            boolean truncated) {

        public Hud {
            bossBars = bossBars == null ? List.of() : List.copyOf(bossBars);
        }
    }

    public record BossBar(String title, float progress) {
    }

    public record Sidebar(String title, List<Line> lines) {

        public Sidebar {
            lines = lines == null ? List.of() : List.copyOf(lines);
        }
    }

    public record Line(String text, String score) {
    }

    public record Window(int width, int height, int guiScale, int guiWidth, int guiHeight) {
    }
}
