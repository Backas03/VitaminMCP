package moe.vitamin.minecraft.mcp.client.game;

import net.minecraft.client.player.LocalPlayer;

final class JoinedWorld {

    private JoinedWorld() {
    }

    static boolean loaded(LocalPlayer player) {
        return player.connection.hasClientLoaded();
    }
}
