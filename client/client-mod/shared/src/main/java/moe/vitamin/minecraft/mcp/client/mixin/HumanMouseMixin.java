package moe.vitamin.minecraft.mcp.client.mixin;

import java.nio.file.Path;
import java.util.List;
import moe.vitamin.minecraft.mcp.client.ClientControl;
import net.minecraft.client.MouseHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(MouseHandler.class)
abstract class HumanMouseMixin {

    @Inject(method = "onMove(JDD)V", at = @At("HEAD"), cancellable = true)
    private void vitaminmcp$dropForeignMove(long window, double x, double y, CallbackInfo callback) {
        ClientControl control = ClientControl.active();
        if (control != null && control.dropsMouseMove()) {
            callback.cancel();
        }
    }

    @Inject(method = "onScroll(JDD)V", at = @At("HEAD"), cancellable = true)
    private void vitaminmcp$dropForeignScroll(long window, double x, double y, CallbackInfo callback) {
        ClientControl control = ClientControl.active();
        if (control != null && control.dropsHumanInput()) {
            callback.cancel();
        }
    }

    @Inject(method = "onDrop(JLjava/util/List;I)V", at = @At("HEAD"), cancellable = true)
    private void vitaminmcp$dropForeignFiles(long window, List<Path> files, int failed, CallbackInfo callback) {
        ClientControl control = ClientControl.active();
        if (control != null && control.dropsHumanInput()) {
            callback.cancel();
        }
    }

    @Inject(method = "turnPlayer(D)V", at = @At("HEAD"), cancellable = true)
    private void vitaminmcp$keepTheLook(double seconds, CallbackInfo callback) {
        ClientControl control = ClientControl.active();
        if (control != null && control.dropsHumanInput()) {
            callback.cancel();
        }
    }
}
