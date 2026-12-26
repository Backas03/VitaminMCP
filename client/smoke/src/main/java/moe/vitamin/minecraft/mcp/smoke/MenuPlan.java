package moe.vitamin.minecraft.mcp.smoke;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

record MenuPlan(int size, List<Item> items) {

    record Item(int slot, String material, int amount, String name, List<String> lore) {
    }

    static MenuPlan read(Path file) throws IOException {
        Map<String, Object> root = Json.object(Json.parse(Files.readString(file)));
        List<Item> items = new ArrayList<>();
        for (Object element : Json.array(root.get("items"))) {
            Map<String, Object> item = Json.object(element);
            items.add(new Item(
                    ((Number) item.get("slot")).intValue(),
                    (String) item.get("material"),
                    ((Number) item.get("amount")).intValue(),
                    (String) item.get("name"),
                    Json.array(item.get("lore")).stream().map(String.class::cast).toList()));
        }
        return new MenuPlan(((Number) root.get("size")).intValue(), List.copyOf(items));
    }

    List<Object> assertedSlots() {
        List<Object> slots = new ArrayList<>();
        for (Item item : items) {
            Map<String, Object> slot = new LinkedHashMap<>();
            slot.put("slot", item.slot());
            slot.put("material", item.material());
            slot.put("amount", item.amount());
            slot.put("name", item.name());
            if (!item.lore().isEmpty()) {
                slot.put("lore", item.lore().getLast());
            }
            slots.add(slot);
        }
        slots.add(Map.of("slot", emptySlot(), "empty", true));
        return slots;
    }

    private int emptySlot() {
        for (int slot = 0; slot < size; slot++) {
            int candidate = slot;
            if (items.stream().noneMatch(item -> item.slot() == candidate)) {
                return slot;
            }
        }
        throw new IllegalArgumentException("the menu has no empty slot");
    }
}
