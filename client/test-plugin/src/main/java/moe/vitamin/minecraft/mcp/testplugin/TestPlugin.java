package moe.vitamin.minecraft.mcp.testplugin;

import java.util.Objects;
import org.bukkit.Bukkit;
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
    }

    private void register(String name, ConsoleCommand command) {
        Objects.requireNonNull(getCommand(name), name).setExecutor(command);
    }
}
