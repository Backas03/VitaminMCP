package moe.vitamin.minecraft.mcp.client.mixin;

import io.netty.channel.ChannelFuture;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.Connection;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(ConnectScreen.class)
public interface ConnectScreenAccessor {

    @Accessor("aborted")
    void vitaminmcp$abort(boolean aborted);

    @Accessor("channelFuture")
    ChannelFuture vitaminmcp$opening();

    @Accessor("connection")
    Connection vitaminmcp$connection();

    @Accessor("parent")
    Screen vitaminmcp$parent();
}
