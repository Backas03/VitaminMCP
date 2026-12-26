package moe.vitamin.minecraft.mcp.testplugin;

import java.util.Objects;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandExecutor;
import org.bukkit.plugin.java.JavaPlugin;

public final class TestPlugin extends JavaPlugin {

    @Override
    public void onEnable() {
        Menu menu = Menu.load();
        register("vmcpgui", new ConsoleCommand(2, Bukkit::getPlayerExact, (player, title) -> {
            player.openInventory(menu.open(String.join(" ", title)));
            return "Opened the menu for " + player.getName();
        }));
        register("vmcppack", new ConsoleCommand(3, Bukkit::getPlayerExact, PackSender::replace));
        ActLog log = new ActLog(getLogger()::info);
        ActListener listener = new ActListener(log);
        getServer().getPluginManager().registerEvents(listener, this);
        ActCommands act = new ActCommands(this, listener, log);
        register("vmcpshop", new PlayerCommand(act::shop));
        register("vmcpfake", new PlayerCommand(act::packetShop));
        register("vmcpanvil", new PlayerCommand(act::anvil));
        register("vmcpsign", new PlayerCommand(act::sign));
        register("vmcpbench", new PlayerCommand(act::bench));
        register("vmcpdialog", new PlayerCommand(act::dialog));
    }

    private void register(String name, CommandExecutor command) {
        Objects.requireNonNull(getCommand(name), name).setExecutor(command);
    }
}
