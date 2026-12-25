package moe.vitamin.minecraft.mcp.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.platform.Window;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import net.minecraft.client.KeyboardHandler;
import net.minecraft.client.Minecraft;
import net.minecraft.client.MouseHandler;
import org.junit.jupiter.api.Test;

class MixinsApplyTest {

    private static final String PREFIX = "vitaminmcp$";

    @Test
    void everyInjectionLandsInTheRealClasses() {
        Set<String> found = new TreeSet<>();
        for (Class<?> target : List.of(Minecraft.class, InputConstants.class, MouseHandler.class, Window.class)) {
            for (Method method : target.getDeclaredMethods()) {
                String name = method.getName();
                if (name.startsWith("handler$") && name.contains(PREFIX)) {
                    found.add(name.substring(name.indexOf(PREFIX) + PREFIX.length()));
                }
            }
        }
        assertEquals(new TreeSet<>(Set.of("dropForeignMove", "frameFinished", "frameStarted",
                "heldByControl", "staysActive", "tick")), found);
    }

    @Test
    void theInputHandlersCanBeCalled() {
        assertTrue(implementsInvoker(KeyboardHandler.class, "KeyboardHandlerInvoker"));
        assertTrue(implementsInvoker(MouseHandler.class, "MouseHandlerInvoker"));
    }

    private static boolean implementsInvoker(Class<?> target, String invoker) {
        for (Class<?> type : target.getInterfaces()) {
            if (type.getSimpleName().equals(invoker)) {
                return true;
            }
        }
        return false;
    }
}
