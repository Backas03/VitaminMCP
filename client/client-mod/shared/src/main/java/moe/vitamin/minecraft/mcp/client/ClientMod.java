package moe.vitamin.minecraft.mcp.client;

import java.io.IOException;
import moe.vitamin.minecraft.mcp.client.control.ControlSettings;
import net.fabricmc.api.ClientModInitializer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class ClientMod implements ClientModInitializer {

    private static final Logger LOGGER = LoggerFactory.getLogger("vitaminmcp-client");

    @Override
    public void onInitializeClient() {
        try {
            ClientControl.start(ControlSettings.from(System::getProperty));
        } catch (IOException | IllegalArgumentException refused) {
            LOGGER.error("The control server did not start: {}", refused.getMessage());
        }
    }
}
