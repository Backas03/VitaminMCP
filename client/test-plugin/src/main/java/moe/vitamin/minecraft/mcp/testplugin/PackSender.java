package moe.vitamin.minecraft.mcp.testplugin;

import java.util.UUID;
import org.bukkit.entity.Player;

final class PackSender {

    private PackSender() {
    }

    static String replace(Player player, String[] args) {
        if (!args[0].equals("true") && !args[0].equals("false")) {
            return "Incorrect argument for command: required must be true or false";
        }
        player.removeResourcePacks();
        player.addResourcePack(UUID.randomUUID(), args[1], null, null, args[0].equals("true"));
        return "Sent a resource pack to " + player.getName();
    }
}
