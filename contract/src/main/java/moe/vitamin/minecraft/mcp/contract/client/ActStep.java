package moe.vitamin.minecraft.mcp.contract.client;

import java.util.List;
import java.util.Objects;
import java.util.regex.Pattern;

public sealed interface ActStep {

    String BROKEN = "broken";
    String CLOSED = "closed";
    String LEFT_CLICK = "key.mouse.left";
    List<String> MODIFIERS = List.of("shift", "control", "alt");
    List<String> FACES = List.of("down", "up", "north", "south", "west", "east");
    Pattern ENTITY_TYPE = Pattern.compile("[a-z0-9_.-]{1,64}:[a-z0-9_./-]{1,128}");
    Pattern BLOCK = Pattern.compile("-?\\d{1,8} -?\\d{1,8} -?\\d{1,8}");
    int MAX_TEXT = 1_024;
    int MAX_COMMAND = 256;
    double MAX_SCROLL = 100;
    double DEFAULT_RADIUS = 2.0;
    double MAX_RADIUS = 16.0;

    String type();

    default int ticks() {
        return 0;
    }

    record Press(String key, int ticks, List<String> modifiers, String until, ActExpect expect) implements ActStep {

        public static final String TYPE = "press";

        public Press {
            requireText(key, "key");
            requireTicks(ticks);
            modifiers = eachOnce(modifiers);
            if (until != null) {
                requireEnd(until, expect);
            }
        }

        @Override
        public String type() {
            return TYPE;
        }
    }

    record Down(String key) implements ActStep {

        public static final String TYPE = "down";

        public Down {
            requireText(key, "key");
        }

        @Override
        public String type() {
            return TYPE;
        }
    }

    record Up(String key) implements ActStep {

        public static final String TYPE = "up";

        public Up {
            requireText(key, "key");
        }

        @Override
        public String type() {
            return TYPE;
        }
    }

    record Move(double x, double y) implements ActStep {

        public static final String TYPE = "move";

        public Move {
            requireFinite(x, "x");
            requireFinite(y, "y");
        }

        @Override
        public String type() {
            return TYPE;
        }
    }

    record Scroll(double amount) implements ActStep {

        public static final String TYPE = "scroll";

        public Scroll {
            requireFinite(amount, "amount");
            if (amount == 0 || Math.abs(amount) > MAX_SCROLL) {
                throw new IllegalArgumentException("amount must be from -" + MAX_SCROLL + " to " + MAX_SCROLL
                        + " and not 0 but was: " + amount);
            }
        }

        @Override
        public String type() {
            return TYPE;
        }
    }

    record Text(String text) implements ActStep {

        public static final String TYPE = "text";

        public Text {
            Objects.requireNonNull(text, "text");
            if (text.isEmpty() || text.length() > MAX_TEXT) {
                throw new IllegalArgumentException(
                        "text must hold from 1 to " + MAX_TEXT + " characters but held: " + text.length());
            }
            if (text.codePoints().anyMatch(Character::isISOControl)) {
                throw new IllegalArgumentException("text must not hold control characters. "
                        + "Press key.keyboard.enter or key.keyboard.tab instead.");
            }
        }

        @Override
        public String type() {
            return TYPE;
        }
    }

    record Wait(int ticks) implements ActStep {

        public static final String TYPE = "wait";

        public Wait {
            requireTicks(ticks);
        }

        @Override
        public String type() {
            return TYPE;
        }
    }

    record Slot(int slot, String key, List<String> modifiers) implements ActStep {

        public static final String TYPE = "slot";

        public Slot {
            if (slot < 0) {
                throw new IllegalArgumentException("slot must not be negative but was: " + slot);
            }
            requireText(key, "key");
            modifiers = eachOnce(modifiers);
        }

        @Override
        public String type() {
            return TYPE;
        }
    }

    record Widget(String label, Integer index) implements ActStep {

        public static final String TYPE = "widget";

        public Widget {
            requireText(label, "label");
            if (index != null && index < 0) {
                throw new IllegalArgumentException("index must not be negative but was: " + index);
            }
        }

        @Override
        public String type() {
            return TYPE;
        }
    }

    record Look(double x, double y, double z) implements ActStep {

        public static final String TYPE = "look";

        public Look {
            requireFinite(x, "x");
            requireFinite(y, "y");
            requireFinite(z, "z");
        }

        @Override
        public String type() {
            return TYPE;
        }
    }

    record LookBlock(String block, String face) implements ActStep {

        public static final String TYPE = "look_block";

        public LookBlock {
            requireBlock(block);
            requireFace(face);
        }

        @Override
        public String type() {
            return TYPE;
        }
    }

    record LookEntity(double x, double y, double z, double radius, String entityType) implements ActStep {

        public static final String TYPE = "look_entity";

        public LookEntity {
            requireFinite(x, "x");
            requireFinite(y, "y");
            requireFinite(z, "z");
            if (!(radius > 0 && radius <= MAX_RADIUS)) {
                throw new IllegalArgumentException(
                        "radius must be above 0 and at most " + MAX_RADIUS + " but was: " + radius);
            }
            if (entityType != null && !ENTITY_TYPE.matcher(entityType).matches()) {
                throw new IllegalArgumentException(
                        "entityType must be an id such as minecraft:villager but was: " + entityType);
            }
        }

        @Override
        public String type() {
            return TYPE;
        }
    }

    record ProxyCommand(String command) implements ActStep {

        public static final String TYPE = "proxy_command";

        public ProxyCommand {
            Objects.requireNonNull(command, "command");
            if (command.startsWith("/")) {
                command = command.substring(1);
            }
            requireText(command, "command");
            if (command.startsWith("/")) {
                throw new IllegalArgumentException("command may start with one slash only but was: /" + command);
            }
            if (command.length() > MAX_COMMAND) {
                throw new IllegalArgumentException("command must hold at most " + MAX_COMMAND
                        + " characters after its slash but held: " + command.length());
            }
            if (command.codePoints().anyMatch(Character::isISOControl)) {
                throw new IllegalArgumentException("command must not hold control characters.");
            }
        }

        @Override
        public String type() {
            return TYPE;
        }
    }

    static void requireBlock(String block) {
        Objects.requireNonNull(block, "block");
        if (!BLOCK.matcher(block).matches()) {
            throw new IllegalArgumentException(
                    "block must be three whole numbers such as \"0 151 2\" but was: " + block);
        }
    }

    static void requireFace(String face) {
        if (face != null && !FACES.contains(face)) {
            throw new IllegalArgumentException("face must be one of " + FACES + " but was: " + face);
        }
    }

    private static void requireEnd(String until, ActExpect expect) {
        switch (until) {
            case BROKEN -> {
                if (expect == null || expect.block() == null) {
                    throw new IllegalArgumentException(
                            "until " + BROKEN + " needs expect.block, the block to break.");
                }
            }
            case CLOSED -> {
                if (expect == null || expect.screen() == null && !Boolean.TRUE.equals(expect.screenOpen())) {
                    throw new IllegalArgumentException("until " + CLOSED
                            + " needs expect.screen or expect.screenOpen true, the screen to close.");
                }
            }
            default -> throw new IllegalArgumentException(
                    "until must be " + BROKEN + " or " + CLOSED + " but was: " + until);
        }
    }

    private static void requireText(String text, String name) {
        Objects.requireNonNull(text, name);
        if (text.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank.");
        }
    }

    private static void requireTicks(int ticks) {
        if (ticks < 1 || ticks > ActRequest.MAX_TICKS) {
            throw new IllegalArgumentException(
                    "ticks must be from 1 to " + ActRequest.MAX_TICKS + " but was: " + ticks);
        }
    }

    private static void requireFinite(double value, String name) {
        if (!Double.isFinite(value)) {
            throw new IllegalArgumentException(name + " must be a finite number but was: " + value);
        }
    }

    private static List<String> eachOnce(List<String> modifiers) {
        List<String> held = modifiers == null ? List.of() : List.copyOf(modifiers);
        if (!MODIFIERS.containsAll(held) || held.stream().distinct().count() != held.size()) {
            throw new IllegalArgumentException("modifiers must be some of " + MODIFIERS + ", each once, but were: "
                    + held);
        }
        return held;
    }
}
