package moe.vitamin.minecraft.mcp.client.game;

import com.mojang.blaze3d.platform.Window;
import moe.vitamin.minecraft.mcp.client.capture.Sighting;
import moe.vitamin.minecraft.mcp.client.control.GameState;
import moe.vitamin.minecraft.mcp.contract.client.ClientState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.util.Mth;

public final class StateReader {

    private StateReader() {
    }

    public static ClientState read(Sighting now) {
        Minecraft minecraft = Minecraft.getInstance();
        GameState state = now.state();
        return new ClientState(
                now.place().phase().wire(),
                now.place().visitNumber(),
                now.synced(),
                now.syncSkipped(),
                state.frame(),
                minecraft.getFps(),
                state.focused(),
                state.minimized(),
                state.reloading(),
                state.terrainReady(),
                state.inWorld() ? player(minecraft.player) : null,
                ScreenReader.read(minecraft),
                state.inWorld() ? HudReader.read(minecraft) : null,
                window(minecraft.getWindow()));
    }

    private static ClientState.Window window(Window window) {
        return new ClientState.Window(window.getWidth(), window.getHeight(), DrawnView.guiScale(),
                window.getGuiScaledWidth(), window.getGuiScaledHeight());
    }

    private static ClientState.Player player(LocalPlayer player) {
        return new ClientState.Player(player.getX(), player.getY(), player.getZ(),
                Mth.wrapDegrees(player.getYRot()), player.getXRot(), PlayProtocol.dimension(player.level()));
    }
}
