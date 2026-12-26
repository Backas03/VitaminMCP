package moe.vitamin.minecraft.mcp.testplugin;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.Sign;
import org.bukkit.block.sign.Side;
import org.bukkit.entity.Player;
import org.bukkit.inventory.InventoryView;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;

final class ActCommands {

    private static final int LEVELS = 30;
    private static final long TICKS_BEFORE_THE_SIGN_OPENS = 4;

    private final Plugin plugin;
    private final ActListener listener;
    private final ActLog log;
    private final Map<UUID, FakeMenu> fakes = new ConcurrentHashMap<>();

    ActCommands(Plugin plugin, ActListener listener, ActLog log) {
        this.plugin = plugin;
        this.listener = listener;
        this.log = log;
    }

    void shop(Player player, String[] args) {
        player.openInventory(Shop.create());
    }

    void packetShop(Player player, String[] args) {
        NmsWire wire = new NmsWire(player);
        FakeMenu menu = new FakeMenu(player.getName(), wire, log);
        fakes.put(player.getUniqueId(), menu);
        player.closeInventory();
        wire.listen(
                click -> Bukkit.getScheduler().runTask(plugin,
                        () -> menu.click(click.slot(), click.button(), click.type())),
                () -> Bukkit.getScheduler().runTask(plugin, menu::close),
                id -> id == FakeMenu.ID && fakes.get(player.getUniqueId()) == menu);
        menu.open();
    }

    void anvil(Player player, String[] args) {
        player.setLevel(LEVELS);
        InventoryView view = player.openAnvil(null, true);
        listener.anvil(player);
        view.getTopInventory().setItem(0, new ItemStack(Material.PAPER));
    }

    void sign(Player player, String[] args) {
        Block block = player.getLocation().getBlock().getRelative(2, 0, 0);
        block.setType(Material.OAK_SIGN);
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (block.getState() instanceof Sign sign) {
                player.openSign(sign, Side.FRONT);
            }
        }, TICKS_BEFORE_THE_SIGN_OPENS);
    }

    void bench(Player player, String[] args) {
        player.openWorkbench(null, true);
    }

    void dialog(Player player, String[] args) {
        log.say("dialog", player.getName(), "value=" + String.join(" ", args));
    }
}
