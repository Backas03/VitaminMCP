package moe.vitamin.minecraft.mcp.client.game;

import java.lang.reflect.Field;
import net.minecraft.network.chat.Component;

final class GameObjects {

    private GameObjects() {
    }

    static <T> T withoutConstructor(Class<T> type) throws ReflectiveOperationException {
        Class<?> unsafe = Class.forName("sun.misc.Unsafe");
        Field instance = unsafe.getDeclaredField("theUnsafe");
        instance.setAccessible(true);
        return type.cast(unsafe.getMethod("allocateInstance", Class.class).invoke(instance.get(null), type));
    }

    static Component longText() {
        return Component.translatableWithFallback("vitaminmcp.long", "%1$s".repeat(200), "a".repeat(1_000));
    }

    static Component endlessText() {
        Component text = Component.empty();
        for (int i = 0; i < 60; i++) {
            text = Component.translatableWithFallback("vitaminmcp.twice", "%1$s%1$s", text);
        }
        return text;
    }

    static void set(Object target, String name, Object value) throws ReflectiveOperationException {
        set(target.getClass(), target, name, value);
    }

    static void set(Class<?> type, Object target, String name, Object value) throws ReflectiveOperationException {
        Field field = field(type, name);
        field.setAccessible(true);
        field.set(target, value);
    }

    private static Field field(Class<?> type, String name) throws NoSuchFieldException {
        try {
            return type.getDeclaredField(name);
        } catch (NoSuchFieldException missing) {
            if (type.getSuperclass() == null) {
                throw missing;
            }
            return field(type.getSuperclass(), name);
        }
    }
}
