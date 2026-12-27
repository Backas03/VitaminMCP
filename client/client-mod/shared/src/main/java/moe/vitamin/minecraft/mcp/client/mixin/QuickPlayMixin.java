package moe.vitamin.minecraft.mcp.client.mixin;

import moe.vitamin.minecraft.mcp.client.game.ServerJoin;
import moe.vitamin.minecraft.mcp.client.launch.LaunchedGame;
import net.minecraft.client.Minecraft;
import net.minecraft.client.quickplay.QuickPlay;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(QuickPlay.class)
abstract class QuickPlayMixin {

    @Inject(
            method = "joinMultiplayerWorld(Lnet/minecraft/client/Minecraft;Ljava/lang/String;)V",
            at = @At("HEAD"),
            cancellable = true)
    private static void vitaminmcp$joinOfTheTicket(Minecraft minecraft, String address, CallbackInfo callback) {
        LaunchedGame launched = LaunchedGame.current();
        if (launched != null) {
            launched.join(ServerJoin::to);
            callback.cancel();
        }
    }
}
