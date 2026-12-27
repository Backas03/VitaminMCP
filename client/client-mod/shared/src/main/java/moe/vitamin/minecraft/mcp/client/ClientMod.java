package moe.vitamin.minecraft.mcp.client;

import java.io.IOException;
import moe.vitamin.minecraft.mcp.client.launch.LaunchedGame;
import net.fabricmc.api.ClientModInitializer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class ClientMod implements ClientModInitializer {

    private static final Logger LOGGER = LoggerFactory.getLogger("vitaminmcp-client");

    @Override
    public void onInitializeClient() {
        try {
            ClientControl.start(Boolean.getBoolean("vitaminmcp.client.harness"));
        } catch (IOException | RuntimeException failure) {
            String why = "VitaminMCP cannot see this client because its server did not start";
            LaunchedGame launched = LaunchedGame.current();
            if (launched == null) {
                LOGGER.error(why, failure);
            } else {
                launched.giveUp(why, failure);
            }
        }
    }
}
