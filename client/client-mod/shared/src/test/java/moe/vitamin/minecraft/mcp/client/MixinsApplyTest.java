package moe.vitamin.minecraft.mcp.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.platform.Window;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import net.minecraft.client.KeyboardHandler;
import net.minecraft.client.Minecraft;
import net.minecraft.client.MouseHandler;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.multiplayer.ClientConfigurationPacketListenerImpl;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.Connection;
import org.junit.jupiter.api.Test;

class MixinsApplyTest {

    private static final String PREFIX = "vitaminmcp$";

    @Test
    void everyInjectionLandsInTheRealClasses() {
        Set<String> found = new TreeSet<>();
        for (Class<?> target : List.of(Minecraft.class, InputConstants.class, MouseHandler.class, Window.class,
                Connection.class, ConnectScreen.class, ClientPacketListener.class)) {
            for (Method method : target.getDeclaredMethods()) {
                String name = method.getName();
                if (name.startsWith("handler$") && name.contains(PREFIX)) {
                    found.add(name.substring(name.indexOf(PREFIX) + PREFIX.length()));
                }
            }
        }
        assertEquals(new TreeSet<>(Set.of("connecting", "dropForeignMove", "frameFinished", "frameStarted",
                "heldByControl", "markTitle", "opened", "staysActive", "takeOwnPong", "tick")), found);
    }

    @Test
    void theInputHandlersCanBeCalled() {
        assertTrue(implementsInvoker(KeyboardHandler.class, "KeyboardHandlerInvoker"));
        assertTrue(implementsInvoker(MouseHandler.class, "MouseHandlerInvoker"));
    }

    @Test
    void theHiddenPartsOfTheGameCanBeRead() {
        assertTrue(implementsInvoker(NativeImage.class, "NativeImageInvoker"));
        assertTrue(implementsInvoker(ClientLevel.class, "LightQueueAccessor"));
        assertTrue(implementsInvoker(ClientConfigurationPacketListenerImpl.class, "ConfigurationProfileAccessor"));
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
