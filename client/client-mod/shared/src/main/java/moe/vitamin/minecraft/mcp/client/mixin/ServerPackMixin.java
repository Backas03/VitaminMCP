package moe.vitamin.minecraft.mcp.client.mixin;

import moe.vitamin.minecraft.mcp.client.ClientControl;
import moe.vitamin.minecraft.mcp.client.diagnostics.ServerPacks;
import moe.vitamin.minecraft.mcp.client.game.DialedConnection;
import moe.vitamin.minecraft.mcp.client.launch.LaunchedGame;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientCommonPacketListenerImpl;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.common.ClientboundResourcePackPopPacket;
import net.minecraft.network.protocol.common.ClientboundResourcePackPushPacket;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ClientCommonPacketListenerImpl.class)
abstract class ServerPackMixin {

    @Shadow
    @Final
    protected Connection connection;

    @Inject(
            method = "handleResourcePackPush("
                    + "Lnet/minecraft/network/protocol/common/ClientboundResourcePackPushPacket;)V",
            at = @At("HEAD"))
    private void vitaminmcp$packPushed(ClientboundResourcePackPushPacket pack, CallbackInfo callback) {
        ClientControl control = ClientControl.active();
        if (control != null && Minecraft.getInstance().isSameThread()) {
            control.diagnosis().packs().pushed(connection, pack.id(), pack.url(), pack.required());
        }
    }

    @ModifyVariable(
            method = "handleResourcePackPush("
                    + "Lnet/minecraft/network/protocol/common/ClientboundResourcePackPushPacket;)V",
            at = @At("STORE"))
    private ServerData.ServerPackStatus vitaminmcp$acceptPack(ServerData.ServerPackStatus chosen) {
        if (!LaunchedGame.acceptsPacksOf(((DialedConnection) connection).vitaminmcp$dialed())) {
            return chosen;
        }
        Minecraft.getInstance().getDownloadedPackSource().allowServerPacks();
        return ServerData.ServerPackStatus.ENABLED;
    }

    @Inject(
            method = "handleResourcePackPop("
                    + "Lnet/minecraft/network/protocol/common/ClientboundResourcePackPopPacket;)V",
            at = @At("HEAD"))
    private void vitaminmcp$packPopped(ClientboundResourcePackPopPacket pack, CallbackInfo callback) {
        ClientControl control = ClientControl.active();
        if (control != null && Minecraft.getInstance().isSameThread()) {
            ServerPacks packs = control.diagnosis().packs();
            pack.id().ifPresentOrElse(id -> packs.popped(connection, id), () -> packs.poppedAll(connection));
        }
    }
}
