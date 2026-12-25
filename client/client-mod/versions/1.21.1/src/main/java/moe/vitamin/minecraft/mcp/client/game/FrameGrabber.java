package moe.vitamin.minecraft.mcp.client.game;

import com.mojang.blaze3d.platform.NativeImage;
import java.util.function.Consumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;

public final class FrameGrabber {

    private FrameGrabber() {
    }

    public static void grab(Consumer<NativeImage> whenRead) {
        whenRead.accept(Screenshot.takeScreenshot(Minecraft.getInstance().getMainRenderTarget()));
    }
}
