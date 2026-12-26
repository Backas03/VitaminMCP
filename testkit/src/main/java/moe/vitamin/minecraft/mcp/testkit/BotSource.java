package moe.vitamin.minecraft.mcp.testkit;

import java.io.IOException;
import moe.vitamin.minecraft.mcp.bot.core.BotRunner;

@FunctionalInterface
public interface BotSource {

    BotRunner bots() throws IOException;
}
