package moe.vitamin.minecraft.mcp.testplugin;

import java.util.function.BiConsumer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

record PlayerCommand(BiConsumer<Player, String[]> action) implements CommandExecutor {

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (sender instanceof Player player) {
            action.accept(player, args);
        } else {
            sender.sendMessage("Only a player may use this.");
        }
        return true;
    }
}
