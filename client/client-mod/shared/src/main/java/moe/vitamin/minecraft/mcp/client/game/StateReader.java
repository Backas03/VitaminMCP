package moe.vitamin.minecraft.mcp.client.game;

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
        boolean[] cut = {false};
        ClientState.Hud hud = state.inWorld() ? HudReader.read(minecraft, cut) : null;
        boolean truncated = hud != null && hud.bossBars().size() > ClientState.MOST_BOSS_BARS;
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
                ScreenReader.read(minecraft, truncated || cut[0]),
                truncated ? cut(hud) : hud);
    }

    private static ClientState.Hud cut(ClientState.Hud hud) {
        return new ClientState.Hud(hud.bossBars().subList(0, ClientState.MOST_BOSS_BARS),
                hud.actionBar(), hud.title(), hud.subtitle(), hud.sidebar(), hud.truncated());
    }

    private static ClientState.Player player(LocalPlayer player) {
        return new ClientState.Player(player.getX(), player.getY(), player.getZ(),
                Mth.wrapDegrees(player.getYRot()), player.getXRot(), PlayProtocol.dimension(player.level()));
    }
}
