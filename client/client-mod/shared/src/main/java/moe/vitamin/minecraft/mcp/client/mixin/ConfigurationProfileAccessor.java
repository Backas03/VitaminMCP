package moe.vitamin.minecraft.mcp.client.mixin;

import com.mojang.authlib.GameProfile;
import net.minecraft.client.multiplayer.ClientConfigurationPacketListenerImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(ClientConfigurationPacketListenerImpl.class)
public interface ConfigurationProfileAccessor {

    @Accessor("localGameProfile")
    GameProfile vitaminmcp$localGameProfile();
}
