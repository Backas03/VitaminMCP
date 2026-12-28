package moe.vitamin.minecraft.mcp.client.control;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import moe.vitamin.minecraft.mcp.client.input.KeyPlan;
import moe.vitamin.minecraft.mcp.contract.client.ActExpect;
import moe.vitamin.minecraft.mcp.contract.client.ActRelease;
import moe.vitamin.minecraft.mcp.contract.client.ActRequest;
import moe.vitamin.minecraft.mcp.contract.client.ActStep;

public final class ActBody {

    private static final Pattern SLOT_KEYS =
            Pattern.compile("key\\.(mouse\\..+|drop|swapOffhand|hotbar\\.[1-9])");

    private ActBody() {
    }

    static ActRequest request(String body) {
        JsonFields fields = new JsonFields(ScreenshotBody.fields(body));
        String holder = fields.text("holder");
        int holdMillis = fields.whole("holdMillis", 0);
        long visit = fields.count("visit");
        boolean joining = Boolean.TRUE.equals(fields.flag("joining"));
        Integer width = fields.whole("width", null);
        Integer height = fields.whole("height", null);
        List<ActStep> steps = steps(fields.list("steps"));
        fields.noOthers();
        ActRequest request = valid("", () -> new ActRequest(
                holder, holdMillis, visit, joining, width, height, steps));
        for (ActStep step : steps) {
            if (step instanceof ActStep.Move move
                    && (move.x() < 0 || move.y() < 0 || move.x() >= width || move.y() >= height)) {
                throw Refusal.badRequest("x and y must lie inside the picture of " + width + "x" + height
                        + " but were: " + move.x() + ", " + move.y());
            }
        }
        return request;
    }

    static ActRelease release(String body) {
        JsonFields fields = new JsonFields(ScreenshotBody.fields(body));
        String holder = fields.text("holder");
        fields.noOthers();
        return valid("", () -> new ActRelease(holder));
    }

    public static List<ActStep> harness(String body) {
        JsonFields fields = new JsonFields(ScreenshotBody.fields(body));
        List<ActStep> steps = steps(fields.list("steps"));
        fields.noOthers();
        if (steps.isEmpty()) {
            throw Refusal.badRequest("steps is empty.");
        }
        return steps;
    }

    private static List<ActStep> steps(JsonArray list) {
        List<ActStep> steps = new ArrayList<>();
        for (JsonElement element : list) {
            String where = "steps[" + steps.size() + "]";
            steps.add(valid(where + ": ", () -> step(JsonFields.of(element, where))));
        }
        KeyPlan.check(steps);
        return steps;
    }

    private static ActStep step(JsonFields fields) {
        String type = fields.text("type");
        ActStep step = switch (type) {
            case ActStep.Press.TYPE -> new ActStep.Press(fields.text("key"), fields.whole("ticks", 1),
                    fields.texts("modifiers"), fields.text("until", null), expect(fields.object("expect")));
            case ActStep.Down.TYPE -> new ActStep.Down(fields.text("key"));
            case ActStep.Up.TYPE -> new ActStep.Up(fields.text("key"));
            case ActStep.Move.TYPE -> new ActStep.Move(fields.number("x"), fields.number("y"));
            case ActStep.Scroll.TYPE -> new ActStep.Scroll(fields.number("amount"));
            case ActStep.Text.TYPE -> new ActStep.Text(fields.text("text"));
            case ActStep.Wait.TYPE -> new ActStep.Wait(fields.whole("ticks"));
            case ActStep.Slot.TYPE -> new ActStep.Slot(fields.whole("slot"),
                    slotKey(fields.text("key", ActStep.LEFT_CLICK)), fields.texts("modifiers"));
            case ActStep.Widget.TYPE -> new ActStep.Widget(fields.text("label"), fields.whole("index", null));
            case ActStep.Look.TYPE -> new ActStep.Look(fields.number("x"), fields.number("y"), fields.number("z"));
            case ActStep.LookBlock.TYPE -> new ActStep.LookBlock(fields.text("block"), fields.text("face", null));
            case ActStep.LookEntity.TYPE -> new ActStep.LookEntity(
                    fields.number("x"), fields.number("y"), fields.number("z"),
                    fields.number("radius", ActStep.DEFAULT_RADIUS), fields.text("entityType", null));
            case ActStep.ProxyCommand.TYPE -> new ActStep.ProxyCommand(fields.text("command"));
            default -> throw Refusal.badRequest("There is no step \"" + type + "\".");
        };
        fields.noOthers();
        return step;
    }

    private static String slotKey(String key) {
        if (!SLOT_KEYS.matcher(key).matches()) {
            throw Refusal.badRequest("key must be a mouse button, key.drop, key.swapOffhand or key.hotbar.1 to "
                    + "key.hotbar.9 but was: " + key);
        }
        return key;
    }

    private static ActExpect expect(JsonFields fields) {
        if (fields == null) {
            return null;
        }
        ActExpect expect = new ActExpect(fields.text("block", null), fields.text("face", null),
                fields.text("entity", null), fields.text("screen", null), fields.flag("screenOpen"));
        fields.noOthers();
        return expect;
    }

    private static <T> T valid(String where, Supplier<T> value) {
        try {
            return value.get();
        } catch (IllegalArgumentException wrong) {
            throw Refusal.badRequest(where + wrong.getMessage());
        } catch (Refusal refusal) {
            throw where.isEmpty() || refusal.getMessage().startsWith("steps[")
                    ? refusal
                    : Refusal.badRequest(where + refusal.getMessage());
        }
    }
}
