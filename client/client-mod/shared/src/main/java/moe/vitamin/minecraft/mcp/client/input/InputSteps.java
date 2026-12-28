package moe.vitamin.minecraft.mcp.client.input;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import moe.vitamin.minecraft.mcp.client.control.Refusal;
import moe.vitamin.minecraft.mcp.contract.client.ActStep;
import moe.vitamin.minecraft.mcp.contract.client.ActStepResult;
import moe.vitamin.minecraft.mcp.contract.client.ActTarget;
import moe.vitamin.minecraft.mcp.contract.client.ClientError;

final class InputSteps {

    static final int CONFIRM_TICKS = 100;

    private final Hands hands;
    private final InputOrder order;
    private final SlotPause pause;
    private final Set<String> held = new LinkedHashSet<>();

    private int ticks = -1;
    private String looked;
    private String clicking;

    InputSteps(Hands hands, InputOrder order, SlotPause pause) {
        this.hands = hands;
        this.order = order;
        this.pause = pause;
        for (ActStep step : order.steps()) {
            String name = switch (step) {
                case ActStep.Press press -> press.key();
                case ActStep.Down down -> down.key();
                case ActStep.Up up -> up.key();
                case ActStep.Slot slot -> slot.key();
                default -> null;
            };
            if (name != null) {
                hands.requireKnown(name);
            }
        }
    }

    void tick() {
        ticks++;
    }

    int ticks() {
        return Math.max(0, ticks);
    }

    Action start(ActStep step) {
        return switch (step) {
            case ActStep.Press press -> new Press(press);
            case ActStep.Down down -> new Down(down);
            case ActStep.Up up -> new Up(up);
            case ActStep.Move move -> new Move(move);
            case ActStep.Scroll scroll -> new Scroll(scroll);
            case ActStep.Text text -> new Text(text);
            case ActStep.Wait wait -> new Wait(wait);
            case ActStep.Slot slot -> new Slot(slot);
            case ActStep.Widget widget -> new Widget(widget);
            case ActStep.Look look -> new Look(look);
            case ActStep.LookBlock look -> new Look(look);
            case ActStep.LookEntity look -> new Look(look);
            case ActStep.ProxyCommand command -> new Command(command);
        };
    }

    boolean pressing() {
        return !held.isEmpty();
    }

    void releaseAll() {
        RuntimeException failure = null;
        LinkageError outdated = null;
        for (String key : new ArrayList<>(held).reversed()) {
            try {
                release(key);
            } catch (RuntimeException thrown) {
                failure = thrown;
            } catch (LinkageError thrown) {
                outdated = thrown;
            }
        }
        if (failure != null) {
            throw failure;
        }
        if (outdated != null) {
            throw outdated;
        }
    }

    private String bound(String name) {
        String key = hands.key(name);
        if (key == null) {
            throw new Refusal(ClientError.INPUT_IGNORED,
                    "No key is bound to " + name + " in this game's controls, so it cannot be pressed.");
        }
        return key;
    }

    private void press(String key) {
        held.add(key);
        hands.key(key, true, Modifiers.of(held));
    }

    private void release(String key) {
        held.remove(key);
        hands.key(key, false, Modifiers.of(held));
        if (key.equals(clicking)) {
            clicking = null;
            if (order.sync() != null) {
                pause.clicked(order.sync().get());
            }
        }
    }

    private List<String> press(List<String> modifiers, String key) {
        List<String> pressed = new ArrayList<>(modifiers.stream().map(hands::modifier).toList());
        pressed.add(key);
        Set<String> all = new HashSet<>(held);
        for (String next : pressed) {
            if (!all.add(next)) {
                throw new Refusal(ClientError.INPUT_IGNORED,
                        next + " is already held down, so the game would not notice that it is pressed again.");
            }
        }
        pressed.forEach(this::press);
        return pressed;
    }

    private void release(List<String> pressed) {
        pressed.reversed().forEach(this::release);
    }

    abstract class Action {
        private final ActStep step;
        ActTarget at;
        Boolean verified;

        private Action(ActStep step) {
            this.step = step;
        }

        abstract boolean advance();

        ActStepResult result() {
            return new ActStepResult(step.type(), at, hands.screenTitle(), null, null, verified);
        }
    }

    private final class Press extends Action {
        private final ActStep.Press step;
        private List<String> pressed;
        private int pressedAt;
        private int releasedAt;
        private Object screen;
        private Object block;

        private Press(ActStep.Press step) {
            super(step);
            this.step = step;
        }

        @Override
        boolean advance() {
            if (pressed == null) {
                String key = bound(step.key());
                hands.requireInput();
                if (step.expect() != null) {
                    hands.requireTarget(step.expect(), looked);
                }
                hands.requirePress(step.key(), key, step.expect());
                at = hands.pointed();
                screen = hands.screen();
                if (ActStep.BROKEN.equals(step.until())) {
                    block = hands.blockKind(step.expect().block());
                    hands.watch(step.expect().block());
                }
                pressed = press(step.modifiers(), key);
                pressedAt = ticks;
                return false;
            }
            boolean over = ticks - pressedAt >= step.ticks();
            return switch (step.until()) {
                case ActStep.CLOSED -> closed(over);
                case ActStep.BROKEN -> broken(over);
                case null, default -> {
                    if (over) {
                        hands.requireRelease(pressed.getLast());
                        release(pressed);
                    } else {
                        hands.requireInput();
                    }
                    yield over;
                }
            };
        }

        private boolean closed(boolean over) {
            if (hands.screen() == screen) {
                if (over) {
                    throw new Refusal(ClientError.INPUT_IGNORED, "The screen \"" + hands.screenTitle()
                            + "\" is still open after " + step.ticks() + " ticks. The game may have refused what was "
                            + "entered, or a list of suggestions took the key.");
                }
                hands.requireInput();
                return false;
            }
            release(pressed);
            verified = true;
            return true;
        }

        private boolean broken(boolean over) {
            String expected = step.expect().block();
            boolean gone = !hands.blockKind(expected).equals(block);
            if (releasedAt == 0) {
                boolean broke = gone || hands.brokeWatched();
                if (!broke && hands.screen() != null) {
                    throw new Refusal(ClientError.TARGET_MISMATCH, "The screen \"" + hands.screenTitle()
                            + "\" opened before block " + expected + " broke, and the game let go of every key.");
                }
                if (!broke && over) {
                    throw new Refusal(ClientError.TIMEOUT, "Block " + expected + " is still there after "
                            + step.ticks() + " ticks.");
                }
                if (!broke) {
                    hands.requireInput();
                    return false;
                }
                release(pressed);
                releasedAt = ticks;
            }
            boolean confirmed = hands.confirmed(expected);
            if (gone && confirmed) {
                verified = true;
                return true;
            }
            if (ticks - releasedAt < CONFIRM_TICKS) {
                return false;
            }
            throw confirmed
                    ? new Refusal(ClientError.TARGET_MISMATCH, "The server put block " + expected
                            + " back. It refused to let this player break it.")
                    : new Refusal(ClientError.TIMEOUT, "Block " + expected + " broke in the game, but the server did "
                            + "not confirm it within " + CONFIRM_TICKS + " ticks.");
        }
    }

    private final class Down extends Action {
        private final ActStep.Down step;

        private Down(ActStep.Down step) {
            super(step);
            this.step = step;
        }

        @Override
        boolean advance() {
            String key = bound(step.key());
            hands.requireInput();
            hands.requirePress(step.key(), key, null);
            at = hands.pointed();
            press(List.of(), key);
            return true;
        }
    }

    private final class Up extends Action {
        private final ActStep.Up step;

        private Up(ActStep.Up step) {
            super(step);
            this.step = step;
        }

        @Override
        boolean advance() {
            String key = bound(step.key());
            if (!held.contains(key)) {
                throw new Refusal(ClientError.INPUT_IGNORED,
                        step.key() + " is bound to another key than when it was pressed.");
            }
            hands.requireRelease(key);
            release(key);
            return true;
        }
    }

    private final class Move extends Action {
        private final ActStep.Move step;
        private long movedAt = -1;

        private Move(ActStep.Move step) {
            super(step);
            this.step = step;
        }

        @Override
        boolean advance() {
            if (movedAt < 0) {
                hands.requireInput();
                hands.move(step.x(), step.y(), order.width(), order.height());
                movedAt = hands.framesDrawn();
                return false;
            }
            if (hands.framesDrawn() == movedAt) {
                return false;
            }
            hands.requireMoved();
            at = hands.pointed();
            return true;
        }
    }

    private final class Scroll extends Action {
        private final ActStep.Scroll step;

        private Scroll(ActStep.Scroll step) {
            super(step);
            this.step = step;
        }

        @Override
        boolean advance() {
            hands.requireInput();
            hands.scroll(step.amount());
            return true;
        }
    }

    private final class Text extends Action {
        private final ActStep.Text step;

        private Text(ActStep.Text step) {
            super(step);
            this.step = step;
        }

        @Override
        boolean advance() {
            hands.requireInput();
            TextField field = hands.textField();
            if (field == null) {
                throw new Refusal(ClientError.INPUT_IGNORED, "Nothing on screen takes text now. "
                        + "Click the text field first, or open the screen that has one.");
            }
            String before = field.value();
            String wanted = before == null ? null : field.with(step.text());
            step.text().codePoints().forEach(codePoint -> hands.type(codePoint, Modifiers.of(held)));
            if (before == null) {
                verified = false;
                return true;
            }
            String after = field.value();
            if (!wanted.equals(after)) {
                throw new Refusal(ClientError.INPUT_IGNORED, "The text field did not take the text as it is. It holds "
                        + after.length() + " characters now where " + wanted.length() + " were expected; it may be "
                        + "too short or refuse some characters.");
            }
            verified = true;
            return true;
        }
    }

    private final class Command extends Action {
        private final ActStep.ProxyCommand step;

        private Command(ActStep.ProxyCommand step) {
            super(step);
            this.step = step;
        }

        @Override
        boolean advance() {
            hands.command(step.command());
            return true;
        }
    }

    private final class Wait extends Action {
        private final int over;

        private Wait(ActStep.Wait step) {
            super(step);
            this.over = ticks + step.ticks();
        }

        @Override
        boolean advance() {
            if (ticks >= over) {
                return true;
            }
            if (!held.isEmpty()) {
                hands.requireInput();
            }
            return false;
        }
    }

    private final class Slot extends Action {
        private final ActStep.Slot step;
        private long movedAt = -1;
        private List<String> pressed;

        private Slot(ActStep.Slot step) {
            super(step);
            this.step = step;
        }

        @Override
        boolean advance() {
            if (pressed != null) {
                hands.requireRelease(pressed.getLast());
                release(pressed);
                return true;
            }
            String key = bound(step.key());
            hands.requireInput();
            if (movedAt < 0) {
                if (!pause.over()) {
                    return false;
                }
                hands.pointAtSlot(step.slot());
                movedAt = hands.framesDrawn();
                return false;
            }
            if (hands.framesDrawn() == movedAt) {
                return false;
            }
            hands.requireSlot(step.slot(), step.key(), key);
            if (!hands.clickedJustNow(step.slot(), key)) {
                at = new ActTarget(null, null, null, null, step.slot(), null);
                clicking = key;
                pressed = press(step.modifiers(), key);
                hands.requireSlotClicked(step.slot(), key);
            }
            return false;
        }
    }

    private final class Widget extends Action {
        private final ActStep.Widget step;
        private long movedAt = -1;
        private List<String> pressed;

        private Widget(ActStep.Widget step) {
            super(step);
            this.step = step;
        }

        @Override
        boolean advance() {
            if (pressed != null) {
                release(pressed);
                return true;
            }
            hands.requireInput();
            if (movedAt < 0) {
                hands.pointAtWidget(step.label(), step.index());
                movedAt = hands.framesDrawn();
                return false;
            }
            if (hands.framesDrawn() == movedAt) {
                return false;
            }
            hands.requireWidget(step.label());
            if (hands.clickedJustNow(ActStep.LEFT_CLICK)) {
                return false;
            }
            at = new ActTarget(null, null, null, null, null, step.label());
            pressed = press(List.of(), ActStep.LEFT_CLICK);
            return false;
        }
    }

    private final class Look extends Action {
        private final ActStep step;
        private boolean turned;

        private Look(ActStep step) {
            super(step);
            this.step = step;
        }

        @Override
        boolean advance() {
            if (!turned) {
                switch (step) {
                    case ActStep.LookBlock look -> hands.lookAtBlock(look.block(), look.face());
                    case ActStep.LookEntity look -> looked =
                            hands.lookAtEntity(look.x(), look.y(), look.z(), look.radius(), look.entityType());
                    case ActStep.Look look -> hands.look(look.x(), look.y(), look.z());
                    default -> throw new IllegalStateException(step.type());
                }
                turned = true;
                return false;
            }
            if (!hands.lookSent()) {
                return false;
            }
            at = hands.crosshair();
            return true;
        }

        @Override
        ActStepResult result() {
            return new ActStepResult(step.type(), at, hands.screenTitle(), hands.yaw(), hands.pitch(), null);
        }
    }
}
