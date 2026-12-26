package moe.vitamin.minecraft.mcp.testplugin;

import io.netty.channel.Channel;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInboundHandlerAdapter;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.IntPredicate;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

final class NmsWire implements FakeMenu.Wire {

    private static final String HANDLER = "vitaminmcp-test-menu";

    private final Object listener;
    private final Channel channel;
    private final ClassLoader loader;

    NmsWire(Player player) {
        loader = player.getClass().getClassLoader();
        try {
            Object handle = player.getClass().getMethod("getHandle").invoke(player);
            listener = field(handle, "connection");
            channel = (Channel) field(field(listener, "connection"), "channel");
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("cannot reach the connection of " + player.getName(), e);
        }
    }

    void listen(Consumer<PacketFields.Click> click, Runnable close, IntPredicate owns) {
        if (channel.pipeline().get(HANDLER) != null) {
            channel.pipeline().remove(HANDLER);
        }
        channel.pipeline().addBefore("packet_handler", HANDLER, new ChannelInboundHandlerAdapter() {
            @Override
            public void channelRead(ChannelHandlerContext context, Object message) {
                String kind = message.getClass().getSimpleName();
                boolean ours = (kind.equals(PacketFields.CLICK) || kind.equals(PacketFields.CLOSE))
                        && owns.test(PacketFields.containerId(message));
                if (!ours) {
                    context.fireChannelRead(message);
                } else if (kind.equals(PacketFields.CLICK)) {
                    click.accept(PacketFields.click(message));
                } else {
                    close.run();
                }
            }
        });
    }

    @Override
    public void open(int id, String title) {
        try {
            Class<?> menuType = type("net.minecraft.world.inventory.MenuType");
            Class<?> component = type("net.minecraft.network.chat.Component");
            send(type("net.minecraft.network.protocol.game.ClientboundOpenScreenPacket")
                    .getConstructor(int.class, menuType, component)
                    .newInstance(id, menuType.getField("GENERIC_9x3").get(null),
                            component.getMethod("literal", String.class).invoke(null, title)));
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("cannot open the packet menu", e);
        }
    }

    @Override
    public void fill(int id, int stateId, List<FakeMenu.Item> items) {
        try {
            Object empty = type("net.minecraft.world.item.ItemStack").getField("EMPTY").get(null);
            @SuppressWarnings("unchecked")
            List<Object> stacks = (List<Object>) type("net.minecraft.core.NonNullList")
                    .getMethod("withSize", int.class, Object.class)
                    .invoke(null, items.size(), empty);
            Method copy = type("org.bukkit.craftbukkit.inventory.CraftItemStack")
                    .getMethod("asNMSCopy", ItemStack.class);
            for (int slot = 0; slot < items.size(); slot++) {
                if (items.get(slot) != FakeMenu.Item.NONE) {
                    Material material = items.get(slot) == FakeMenu.Item.BUY
                            ? Material.DIAMOND
                            : Material.LIME_CONCRETE;
                    stacks.set(slot, copy.invoke(null, new ItemStack(material)));
                }
            }
            Constructor<?> packet = Arrays
                    .stream(type("net.minecraft.network.protocol.game.ClientboundContainerSetContentPacket")
                            .getConstructors())
                    .filter(constructor -> constructor.getParameterCount() == 4
                            && constructor.getParameterTypes()[0] == int.class)
                    .findFirst()
                    .orElseThrow(() -> new IllegalStateException("no container content constructor"));
            send(packet.newInstance(id, stateId, stacks, empty));
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("cannot fill the packet menu", e);
        }
    }

    private void send(Object packet) throws ReflectiveOperationException {
        type("net.minecraft.server.network.ServerCommonPacketListenerImpl")
                .getMethod("send", type("net.minecraft.network.protocol.Packet"))
                .invoke(listener, packet);
    }

    private Class<?> type(String name) throws ClassNotFoundException {
        return Class.forName(name, true, loader);
    }

    private static Object field(Object target, String name) throws ReflectiveOperationException {
        for (Class<?> type = target.getClass(); type != null; type = type.getSuperclass()) {
            for (Field field : type.getDeclaredFields()) {
                if (field.getName().equals(name)) {
                    field.setAccessible(true);
                    return field.get(target);
                }
            }
        }
        throw new NoSuchFieldException(target.getClass() + "." + name);
    }
}
