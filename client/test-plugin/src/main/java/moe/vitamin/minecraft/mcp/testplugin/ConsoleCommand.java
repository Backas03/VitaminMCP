package moe.vitamin.minecraft.mcp.testplugin;

import java.util.Arrays;
import java.util.function.Function;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

final class ConsoleCommand implements CommandExecutor {

    interface Action {
        String on(Player player, String[] rest);
    }

    private final int arguments;
    private final Function<String, Player> players;
    private final Action action;

    ConsoleCommand(int arguments, Function<String, Player> players, Action action) {
        this.arguments = arguments;
        this.players = players;
        this.action = action;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (sender instanceof Player) {
            sender.sendMessage("Only the console may use this.");
            return true;
        }
        if (args.length < arguments) {
            return false;
        }
        Player player = players.apply(args[0]);
        sender.sendMessage(player == null
                ? "No player was found"
                : action.on(player, Arrays.copyOfRange(args, 1, args.length)));
        return true;
    }
}
