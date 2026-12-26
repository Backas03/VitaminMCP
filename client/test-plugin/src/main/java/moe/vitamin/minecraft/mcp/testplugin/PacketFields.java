package moe.vitamin.minecraft.mcp.testplugin;

import java.lang.reflect.Method;

final class PacketFields {

    static final String CLICK = "ServerboundContainerClickPacket";
    static final String CLOSE = "ServerboundContainerClosePacket";

    record Click(int containerId, int slot, int button, String type) {
    }

    private PacketFields() {
    }

    static int containerId(Object packet) {
        return number(packet, "containerId", "getContainerId");
    }

    static Click click(Object packet) {
        return new Click(
                containerId(packet),
                number(packet, "slotNum", "getSlotNum"),
                number(packet, "buttonNum", "getButtonNum"),
                String.valueOf(read(packet, "clickType", "getClickType", "containerInput")));
    }

    private static int number(Object packet, String... names) {
        return ((Number) read(packet, names)).intValue();
    }

    private static Object read(Object packet, String... names) {
        for (String name : names) {
            try {
                Method method = packet.getClass().getMethod(name);
                method.setAccessible(true);
                return method.invoke(packet);
            } catch (NoSuchMethodException other) {
                continue;
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException("cannot read " + name + " of " + packet.getClass(), e);
            }
        }
        throw new IllegalStateException(packet.getClass() + " has none of " + String.join(", ", names));
    }
}
