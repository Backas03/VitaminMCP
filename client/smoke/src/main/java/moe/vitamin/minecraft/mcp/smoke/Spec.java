package moe.vitamin.minecraft.mcp.smoke;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

record Spec(Map<String, Object> root) {

    record Rect(int x, int y, int width, int height) {
    }

    record Sample(int x, int y, String a, String b) {
        String color(String set) {
            return "a".equals(set) ? a : b;
        }
    }

    static Spec load(Path file) throws IOException {
        return new Spec(Json.object(Json.parse(Files.readString(file))));
    }

    Object get(String... path) {
        return Json.at(root, path);
    }

    String text(String... path) {
        return (String) get(path);
    }

    int integer(String... path) {
        return ((Number) get(path)).intValue();
    }

    double decimal(String... path) {
        return ((Number) get(path)).doubleValue();
    }

    List<String> texts(String... path) {
        return Json.array(get(path)).stream().map(String.class::cast).toList();
    }

    int[] rgb(String... path) {
        return Json.array(get(path)).stream().mapToInt(value -> ((Number) value).intValue()).toArray();
    }

    Rect rect(String... path) {
        Map<String, Object> value = Json.object(get(path));
        return new Rect(number(value, "x"), number(value, "y"), number(value, "width"), number(value, "height"));
    }

    List<Sample> samples() {
        List<Sample> samples = new ArrayList<>();
        for (Object element : Json.array(get("worldMarker", "judge", "samples"))) {
            Map<String, Object> value = Json.object(element);
            samples.add(new Sample(number(value, "x"), number(value, "y"),
                    (String) value.get("a"), (String) value.get("b")));
        }
        return List.copyOf(samples);
    }

    private static int number(Map<String, Object> value, String key) {
        return ((Number) value.get(key)).intValue();
    }
}
