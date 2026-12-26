package moe.vitamin.minecraft.mcp.client.game;

import java.lang.reflect.Field;

final class GameObjects {

    private GameObjects() {
    }

    static <T> T withoutConstructor(Class<T> type) throws ReflectiveOperationException {
        Class<?> unsafe = Class.forName("sun.misc.Unsafe");
        Field instance = unsafe.getDeclaredField("theUnsafe");
        instance.setAccessible(true);
        return type.cast(unsafe.getMethod("allocateInstance", Class.class).invoke(instance.get(null), type));
    }

    static void set(Object target, String name, Object value) throws ReflectiveOperationException {
        Field field = field(target.getClass(), name);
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
