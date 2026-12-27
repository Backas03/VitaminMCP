package moe.vitamin.minecraft.mcp.client;

import moe.vitamin.minecraft.mcp.client.access.ModConfig;
import moe.vitamin.minecraft.mcp.client.launch.GameEnd;
import moe.vitamin.minecraft.mcp.client.launch.LaunchedGame;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.entrypoint.PreLaunchEntrypoint;

public final class ClientPreLaunch implements PreLaunchEntrypoint {

    @Override
    public void onPreLaunch() {
        FabricLoader loader = FabricLoader.getInstance();
        LaunchedGame.begin(loader.getLaunchArguments(false),
                loader.getConfigDir().resolve(ModConfig.FILE_NAME).toAbsolutePath(), GameEnd.ofThisProcess());
    }
}
