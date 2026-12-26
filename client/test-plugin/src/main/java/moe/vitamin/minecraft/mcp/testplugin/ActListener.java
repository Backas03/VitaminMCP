package moe.vitamin.minecraft.mcp.testplugin;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.SignChangeEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.PrepareAnvilEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.view.AnvilView;

final class ActListener implements Listener {

    static final String TAG = "vmcp";
    static final Material PROTECTED = Material.SPONGE;
    private static final int ANVIL_RESULT = 2;

    private final ActLog log;
    private final Set<UUID> atAnvil = new HashSet<>();

    ActListener(ActLog log) {
        this.log = log;
    }

    void anvil(Player player) {
        atAnvil.add(player.getUniqueId());
    }

    @EventHandler
    public void click(InventoryClickEvent event) {
        String player = event.getWhoClicked().getName();
        if (event.getView().getTopInventory().getHolder() instanceof Shop shop) {
            event.setCancelled(true);
            log.say("click", player, "slot=" + event.getRawSlot() + " type=" + event.getClick());
            log.say("cursor", player, "slot=" + event.getRawSlot() + " item=" + event.getCursor().getType());
            shop.clicked(event.getRawSlot());
        } else if (atAnvil.contains(event.getWhoClicked().getUniqueId())
                && event.getRawSlot() == ANVIL_RESULT) {
            log.say("anvil-taken", player, "name=" + name(event.getCurrentItem()));
        }
    }

    @EventHandler
    public void rename(PrepareAnvilEvent event) {
        if (event.getView() instanceof AnvilView view && atAnvil.contains(view.getPlayer().getUniqueId())) {
            log.say("anvil", view.getPlayer().getName(), "name=" + view.getRenameText());
        }
    }

    @EventHandler
    public void close(InventoryCloseEvent event) {
        atAnvil.remove(event.getPlayer().getUniqueId());
    }

    @EventHandler
    public void sign(SignChangeEvent event) {
        log.say("sign", event.getPlayer().getName(),
                "lines=" + plain(event.line(0)) + "|" + plain(event.line(1)));
    }

    @EventHandler
    public void protect(BlockBreakEvent event) {
        if (event.getBlock().getType() == PROTECTED) {
            event.setCancelled(true);
            log.say("protected", event.getPlayer().getName(), "");
        }
    }

    @EventHandler
    public void damage(EntityDamageByEntityEvent event) {
        if (event.getDamager() instanceof Player player && event.getEntity().getScoreboardTags().contains(TAG)) {
            log.say("damage", player.getName(), "");
        }
    }

    private static String name(ItemStack item) {
        return item == null || !item.hasItemMeta() ? "" : plain(item.getItemMeta().displayName());
    }

    private static String plain(Component text) {
        return text == null ? "" : PlainTextComponentSerializer.plainText().serialize(text);
    }
}
