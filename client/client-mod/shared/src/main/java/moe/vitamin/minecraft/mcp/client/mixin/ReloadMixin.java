package moe.vitamin.minecraft.mcp.client.mixin;

import java.util.List;
import moe.vitamin.minecraft.mcp.client.ClientControl;
import net.minecraft.client.ResourceLoadStateTracker;
import net.minecraft.server.packs.PackResources;
import net.minecraft.server.packs.repository.PackSource;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ResourceLoadStateTracker.class)
abstract class ReloadMixin {

    @Inject(
            method = "startReload(Lnet/minecraft/client/ResourceLoadStateTracker$ReloadReason;Ljava/util/List;)V",
            at = @At("HEAD"))
    private void vitaminmcp$reloadStarted(
            ResourceLoadStateTracker.ReloadReason reason, List<PackResources> packs, CallbackInfo callback) {
        ClientControl control = ClientControl.active();
        if (control != null) {
            control.diagnosis().reloadStarted(packs.stream().map(pack -> pack.location().source())
                    .anyMatch(source -> source == PackSource.SERVER || source == PackSource.WORLD));
        }
    }

    @Inject(method = "startRecovery(Ljava/lang/Throwable;)V", at = @At("HEAD"))
    private void vitaminmcp$reloadFailed(Throwable failure, CallbackInfo callback) {
        ClientControl control = ClientControl.active();
        if (control != null) {
            control.diagnosis().reloadFailed(failure);
        }
    }
}
