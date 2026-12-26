package moe.vitamin.minecraft.mcp.client.control;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

final class JsonFields {

    private final Map<String, JsonElement> values;
    private final Set<String> known = new HashSet<>();

    JsonFields(Map<String, JsonElement> values) {
        this.values = values;
    }

    static JsonFields of(JsonElement value, String what) {
        if (value instanceof JsonObject object) {
            return new JsonFields(object.asMap());
        }
        throw Refusal.badRequest(what + " must be a JSON object.");
    }

    String text(String name) {
        return required(name, text(name, null));
    }

    String text(String name, String otherwise) {
        JsonElement value = value(name);
        if (value == null) {
            return otherwise;
        }
        if (value instanceof JsonPrimitive text && text.isString()) {
            return text.getAsString();
        }
        throw Refusal.badRequest(name + " must be text.");
    }

    double number(String name) {
        return required(name, number(name, null));
    }

    Double number(String name, Double otherwise) {
        JsonElement value = value(name);
        if (value == null) {
            return otherwise;
        }
        if (value instanceof JsonPrimitive number && number.isNumber()) {
            return number.getAsDouble();
        }
        throw Refusal.badRequest(name + " must be a number.");
    }

    int whole(String name) {
        return required(name, whole(name, null));
    }

    Integer whole(String name, Integer otherwise) {
        Long number = integral(name);
        if (number == null) {
            return otherwise;
        }
        if (number.intValue() == number) {
            return number.intValue();
        }
        throw Refusal.badRequest(name + " is too large.");
    }

    long count(String name) {
        return required(name, integral(name));
    }

    private Long integral(String name) {
        Double number = number(name, null);
        if (number == null) {
            return null;
        }
        if (number.longValue() == number) {
            return number.longValue();
        }
        throw Refusal.badRequest(name + " must be a whole number.");
    }

    Boolean flag(String name) {
        JsonElement value = value(name);
        if (value == null) {
            return null;
        }
        if (value instanceof JsonPrimitive flag && flag.isBoolean()) {
            return flag.getAsBoolean();
        }
        throw Refusal.badRequest(name + " must be true or false.");
    }

    List<String> texts(String name) {
        List<String> texts = new ArrayList<>();
        for (JsonElement value : list(name)) {
            if (!(value instanceof JsonPrimitive text) || !text.isString()) {
                throw Refusal.badRequest(name + " must be a list of texts.");
            }
            texts.add(text.getAsString());
        }
        return texts;
    }

    JsonArray list(String name) {
        JsonElement value = value(name);
        if (value == null) {
            return new JsonArray();
        }
        if (value instanceof JsonArray list) {
            return list;
        }
        throw Refusal.badRequest(name + " must be a list.");
    }

    JsonFields object(String name) {
        JsonElement value = value(name);
        return value == null ? null : of(value, name);
    }

    void noOthers() {
        for (String name : values.keySet()) {
            if (!known.contains(name)) {
                throw Refusal.badRequest(
                        "Unknown field \"" + name + "\". This mod knows " + new TreeSet<>(known) + " here.");
            }
        }
    }

    private JsonElement value(String name) {
        known.add(name);
        JsonElement value = values.get(name);
        return value == null || value.isJsonNull() ? null : value;
    }

    private static <T> T required(String name, T value) {
        if (value == null) {
            throw Refusal.badRequest(name + " is missing.");
        }
        return value;
    }
}
