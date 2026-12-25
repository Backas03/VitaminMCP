package moe.vitamin.minecraft.mcp.client.input;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import moe.vitamin.minecraft.mcp.client.control.Refusal;

public record InputScript(List<InputStep> steps, int ticks) {

    private static final int MAX_TICKS = 1200;

    public static InputScript parse(String body) {
        Builder builder = new Builder();
        try {
            for (JsonElement step : JsonParser.parseString(body).getAsJsonObject().getAsJsonArray("steps")) {
                builder.add(step.getAsJsonObject());
            }
        } catch (Refusal refusal) {
            throw refusal;
        } catch (RuntimeException malformed) {
            throw Refusal.badRequest("expected {\"steps\":[{\"type\":...}]}: " + malformed.getMessage());
        }
        return builder.build();
    }

    private static final class Builder {
        private final List<InputStep> steps = new ArrayList<>();
        private final Set<String> held = new HashSet<>();
        private int ticks;

        private void add(JsonObject step) {
            String type = text(step, "type");
            switch (type) {
                case "press" -> press(step);
                case "down" -> down(text(step, "key"));
                case "up" -> up(text(step, "key"));
                case "move" -> steps.add(new InputStep.Move(number(step, "x"), number(step, "y")));
                case "text" -> steps.add(new InputStep.Text(text(step, "text")));
                case "wait" -> hold(ticks(step));
                default -> throw Refusal.badRequest("unknown step type: " + type);
            }
        }

        private void press(JsonObject step) {
            List<String> modifiers = modifiers(step);
            String key = text(step, "key");
            modifiers.forEach(this::down);
            down(key);
            hold(step.has("ticks") ? ticks(step) : 1);
            up(key);
            modifiers.reversed().forEach(this::up);
        }

        private void down(String key) {
            if (!held.add(key)) {
                throw Refusal.badRequest(key + " is already held down");
            }
            steps.add(new InputStep.Down(key));
        }

        private void up(String key) {
            if (!held.remove(key)) {
                throw Refusal.badRequest(key + " is not held down");
            }
            steps.add(new InputStep.Up(key));
        }

        private void hold(int count) {
            ticks += count;
            if (ticks > MAX_TICKS) {
                throw Refusal.badRequest("a request may last at most " + MAX_TICKS + " ticks");
            }
            steps.add(new InputStep.Wait(count));
        }

        private InputScript build() {
            if (steps.isEmpty()) {
                throw Refusal.badRequest("steps is empty");
            }
            return new InputScript(List.copyOf(steps), ticks);
        }

        private static List<String> modifiers(JsonObject step) {
            List<String> keys = new ArrayList<>();
            if (step.has("modifiers")) {
                for (JsonElement modifier : step.getAsJsonArray("modifiers")) {
                    String key = Modifiers.keyFor(modifier.getAsString());
                    if (key == null) {
                        throw Refusal.badRequest("modifiers may hold shift, control and alt");
                    }
                    keys.add(key);
                }
            }
            return keys;
        }

        private static int ticks(JsonObject step) {
            double ticks = number(step, "ticks");
            if (ticks < 1 || ticks > MAX_TICKS || ticks != Math.rint(ticks)) {
                throw Refusal.badRequest("ticks must be a whole number from 1 to " + MAX_TICKS);
            }
            return (int) ticks;
        }

        private static String text(JsonObject step, String field) {
            if (step.get(field) instanceof JsonPrimitive value && value.isString() && !value.getAsString().isEmpty()) {
                return value.getAsString();
            }
            throw Refusal.badRequest(field + " must be a non-empty string");
        }

        private static double number(JsonObject step, String field) {
            if (step.get(field) instanceof JsonPrimitive value && value.isNumber()
                    && Double.isFinite(value.getAsDouble())) {
                return value.getAsDouble();
            }
            throw Refusal.badRequest(field + " must be a number");
        }
    }
}
