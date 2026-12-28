package moe.vitamin.minecraft.mcp.client.mixin;

import java.util.Optional;
import moe.vitamin.minecraft.mcp.client.game.ServerWay;
import moe.vitamin.minecraft.mcp.client.launch.LaunchedGame;
import net.minecraft.client.multiplayer.resolver.ResolvedServerAddress;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.client.multiplayer.resolver.ServerNameResolver;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ServerNameResolver.class)
abstract class ServerNameMixin {

    @Inject(
            method = "resolveAddress(Lnet/minecraft/client/multiplayer/resolver/ServerAddress;)Ljava/util/Optional;",
            at = @At("HEAD"),
            cancellable = true)
    private void vitaminmcp$serverOfTheTicket(
            ServerAddress address, CallbackInfoReturnable<Optional<ResolvedServerAddress>> callback) {
        LaunchedGame.serverAt(address.getHost(), address.getPort())
                .ifPresent(server -> callback.setReturnValue(Optional.of(ResolvedServerAddress.from(server))));
    }

    @Inject(
            method = "resolveAddress(Lnet/minecraft/client/multiplayer/resolver/ServerAddress;)Ljava/util/Optional;",
            at = @At("HEAD"),
            cancellable = true)
    private void vitaminmcp$serverOfTheRejoin(
            ServerAddress address, CallbackInfoReturnable<Optional<ResolvedServerAddress>> callback) {
        ServerWay.known(address)
                .ifPresent(server -> callback.setReturnValue(Optional.of(ResolvedServerAddress.from(server))));
    }
}
