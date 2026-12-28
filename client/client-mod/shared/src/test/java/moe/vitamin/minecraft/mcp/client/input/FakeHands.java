package moe.vitamin.minecraft.mcp.client.input;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import moe.vitamin.minecraft.mcp.client.control.Refusal;
import moe.vitamin.minecraft.mcp.contract.client.ActExpect;
import moe.vitamin.minecraft.mcp.contract.client.ActTarget;
import moe.vitamin.minecraft.mcp.contract.client.ClientError;

final class FakeHands implements Hands {

    final List<String> events = new ArrayList<>();
    final Map<String, String> actions = new HashMap<>(Map.of(
            "key.attack", "key.mouse.left", "key.use", "key.mouse.right", "key.drop", "key.keyboard.q"));
    final Map<String, Object> blocks = new HashMap<>();
    String failOn;
    Refusal refusePress;
    Refusal refuseTarget;
    Refusal refuseSlot;
    Refusal refuseSlotClick;
    Refusal refuseRelease;
    String opened;
    String opensOn;
    boolean ready = true;
    boolean overlay;
    boolean taken;
    boolean confirmed = true;
    String watched;
    boolean brokeWatched;
    boolean lookSent = true;
    long frames;
    Object screen;
    String title;
    ActTarget at;
    String clickedJustNow;
    Field field;
    boolean unreadable;
    ActExpect expected;
    String looked;

    static final class Field implements TextField {
        String value;
        int cursor;
        int mark;
        int longest = 100;

        Field(String value) {
            this.value = value;
            this.cursor = value.length();
            this.mark = cursor;
        }

        @Override
        public String value() {
            return value;
        }

        @Override
        public int cursor() {
            return cursor;
        }

        @Override
        public int mark() {
            return mark;
        }

        private void type(int codePoint) {
            String longer = with(Character.toString(codePoint));
            if (longer.length() <= longest) {
                cursor = Math.min(cursor, mark) + Character.charCount(codePoint);
                mark = cursor;
                value = longer;
            }
        }
    }

    void record(String event) {
        if (failOn != null && event.startsWith(failOn)) {
            throw new IllegalStateException(event);
        }
        events.add(event);
    }

    List<String> pressed() {
        return events.stream().filter(event -> event.startsWith("+") || event.startsWith("-")).toList();
    }

    @Override
    public boolean ready() {
        return ready;
    }

    @Override
    public void take(String holder) {
        taken = true;
    }

    @Override
    public void giveBack() {
        taken = false;
        record("give back");
    }

    @Override
    public void requireKnown(String name) {
        if (name.endsWith("nope")) {
            throw Refusal.badRequest("unknown key: " + name);
        }
    }

    @Override
    public String key(String name) {
        return name.equals("key.unbound") ? null : actions.getOrDefault(name, name);
    }

    @Override
    public String modifier(String name) {
        return Modifiers.keyFor(name);
    }

    @Override
    public void key(String key, boolean down, int modifiers) {
        String event = (down ? "+" : "-") + key;
        record(event + " " + modifiers);
        if (event.equals(opensOn)) {
            opened = "a link";
        }
    }

    @Override
    public void type(int codePoint, int modifiers) {
        record("char " + codePoint + " " + modifiers);
        if (field != null) {
            field.type(codePoint);
        }
    }

    @Override
    public void scroll(double amount) {
        record("scroll " + amount);
    }

    @Override
    public void command(String command) {
        record("send /" + command);
    }

    @Override
    public void requireInput() {
        if (overlay) {
            throw new Refusal(ClientError.INPUT_IGNORED, "overlay");
        }
    }

    @Override
    public void requireNothingOpened() {
        if (opened != null) {
            throw new Refusal(ClientError.INPUT_IGNORED, opened);
        }
    }

    @Override
    public void requirePress(String name, String key, ActExpect expect) {
        if (refusePress != null) {
            throw refusePress;
        }
    }

    @Override
    public void requireTarget(ActExpect expect, String lookedAt) {
        expected = expect;
        looked = lookedAt;
        if (refuseTarget != null) {
            throw refuseTarget;
        }
    }

    @Override
    public ActTarget pointed() {
        return at;
    }

    @Override
    public ActTarget crosshair() {
        return at;
    }

    @Override
    public long framesDrawn() {
        return frames;
    }

    @Override
    public Object screen() {
        return screen;
    }

    @Override
    public String screenTitle() {
        return title;
    }

    @Override
    public void move(double x, double y, Integer width, Integer height) {
        record("move " + x + " " + y);
    }

    @Override
    public void requireMoved() {
        record("moved");
    }

    @Override
    public void pointAtSlot(int slot) {
        record("point at slot " + slot);
    }

    @Override
    public void requireSlot(int slot, String name, String key) {
        if (refuseSlot != null) {
            throw refuseSlot;
        }
    }

    @Override
    public void requireSlotClicked(int slot, String key) {
        record("clicked slot " + slot);
        if (refuseSlotClick != null) {
            throw refuseSlotClick;
        }
    }

    @Override
    public void requireRelease(String key) {
        if (refuseRelease != null) {
            throw refuseRelease;
        }
    }

    @Override
    public boolean clickedJustNow(int slot, String key) {
        return (slot + " " + key).equals(clickedJustNow);
    }

    @Override
    public boolean clickedJustNow(String key) {
        return key.equals(clickedJustNow);
    }

    @Override
    public void pointAtWidget(String label, Integer index) {
        record("point at " + label + " " + index);
    }

    @Override
    public void requireWidget(String label) {
        record("over " + label);
    }

    @Override
    public TextField textField() {
        return unreadable ? TextField.UNREADABLE : field;
    }

    @Override
    public Object blockKind(String block) {
        return blocks.get(block);
    }

    void breaks(String block, Object left) {
        blocks.put(block, left);
        brokeWatched |= block.equals(watched);
    }

    @Override
    public void watch(String block) {
        watched = block;
        brokeWatched = false;
    }

    @Override
    public boolean brokeWatched() {
        return brokeWatched;
    }

    @Override
    public boolean confirmed(String block) {
        return confirmed;
    }

    @Override
    public void look(double x, double y, double z) {
        record("look " + x + " " + y + " " + z);
    }

    @Override
    public void lookAtBlock(String block, String face) {
        record("look at " + block + " " + face);
    }

    @Override
    public String lookAtEntity(double x, double y, double z, double radius, String entityType) {
        record("look near " + x + " " + y + " " + z);
        return "the entity";
    }

    @Override
    public boolean lookSent() {
        return lookSent;
    }

    @Override
    public float yaw() {
        return 90;
    }

    @Override
    public float pitch() {
        return 45;
    }
}
