package moe.vitamin.minecraft.mcp.testkit;

import java.io.IOException;
import moe.vitamin.minecraft.mcp.bot.core.BotRunner;

@FunctionalInterface
public interface BotSource {

    BotRunner bots() throws IOException;

    default BotRunner.BotHandle spawn(BotRunner runner, String name, String clientIp, String auth,
            String account) throws IOException {
        return runner.spawn(name, clientIp, auth, account);
    }
}
