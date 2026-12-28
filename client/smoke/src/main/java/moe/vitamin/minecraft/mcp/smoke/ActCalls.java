package moe.vitamin.minecraft.mcp.smoke;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

final class ActCalls {

    static final String TOOL = "client_act";
    static final String PAIRED = "paired";

    private ActCalls() {
    }

    static Map<String, Object> arguments(String session, List<Map<String, Object>> actions) {
        return Map.of("session", session, "steps", actions);
    }

    static Map<String, Object> inScenario(Map<String, Object> action) {
        Map<String, Object> step = new LinkedHashMap<>(action);
        step.put("client", PAIRED);
        return step;
    }

    static Map<String, Object> command(String command) {
        return action("command", "command", command);
    }

    static Map<String, Object> clickSlot(int slot, String click) {
        return action("click_slot", "slot", slot, "click", click);
    }

    static Map<String, Object> scroll(double amount) {
        return action("scroll", "amount", amount);
    }

    static Map<String, Object> closeMenu() {
        return action("close_menu");
    }

    static Map<String, Object> useBlock(int x, int y, int z) {
        return action("use_block", "x", x, "y", y, "z", z);
    }

    static Map<String, Object> breakBlock(int x, int y, int z, int ticks) {
        return action("break_block", "x", x, "y", y, "z", z, "ticks", ticks);
    }

    static Map<String, Object> useEntity(double x, double y, double z, String type) {
        return action("use_entity", "x", x, "y", y, "z", z, "entityType", type);
    }

    static Map<String, Object> attackEntity(double x, double y, double z, String type) {
        return action("attack_entity", "x", x, "y", y, "z", z, "entityType", type);
    }

    static Map<String, Object> lookAt(double x, double y, double z) {
        return action("look_at", "x", x, "y", y, "z", z);
    }

    static Map<String, Object> jump() {
        return action("jump");
    }

    static Map<String, Object> pressKey(String key, int ticks, String... modifiers) {
        return action("press_key", "key", key, "ticks", ticks, "modifiers", List.of(modifiers));
    }

    static Map<String, Object> typeText(String text) {
        return action("type_text", "text", text);
    }

    static Map<String, Object> clickWidget(String label) {
        return action("click_widget", "label", label);
    }

    static Map<String, Object> clickAt(int x, int y, String picture) {
        return action("click_at", "x", x, "y", y, "button", "left", "picture", picture);
    }

    static Map<String, Object> waitTicks(int ticks) {
        return action("wait_ticks", "ticks", ticks);
    }

    static Map<String, Object> packLoaded(int timeoutMillis) {
        return action("client_pack_loaded", "timeoutMillis", timeoutMillis);
    }

    static Map<String, Object> rejoin() {
        return action("rejoin");
    }

    private static Map<String, Object> action(String name, Object... fields) {
        Map<String, Object> action = new LinkedHashMap<>();
        action.put("action", name);
        for (int at = 0; at < fields.length; at += 2) {
            action.put((String) fields[at], fields[at + 1]);
        }
        return action;
    }
}
