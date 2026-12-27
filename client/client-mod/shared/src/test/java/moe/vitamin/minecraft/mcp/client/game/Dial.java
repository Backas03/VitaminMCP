package moe.vitamin.minecraft.mcp.client.game;

import io.netty.channel.ChannelFuture;
import java.lang.reflect.Method;
import java.net.InetSocketAddress;
import net.minecraft.network.Connection;

public final class Dial {

    private Dial() {
    }

    public static ChannelFuture open(InetSocketAddress address, Connection connection)
            throws ReflectiveOperationException {
        for (Method method : Connection.class.getMethods()) {
            if (method.getName().equals("connect") && method.getReturnType() == ChannelFuture.class) {
                Class<?> transport = method.getParameterTypes()[1];
                Object plain = transport == boolean.class ? false
                        : transport.getMethod("remote", boolean.class).invoke(null, false);
                return (ChannelFuture) method.invoke(null, address, plain, connection);
            }
        }
        throw new AssertionError("Connection has no connect method");
    }
}
