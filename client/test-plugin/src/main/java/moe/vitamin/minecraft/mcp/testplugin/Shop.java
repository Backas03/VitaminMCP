package moe.vitamin.minecraft.mcp.testplugin;

import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;

final class Shop implements InventoryHolder {

    static final int SIZE = 54;
    static final int BUY = 13;
    static final int MARKED = 9;
    static final String TITLE = "VitaminMCP Shop";

    private Inventory inventory;

    static Inventory create() {
        Shop shop = new Shop();
        shop.inventory = Bukkit.createInventory(shop, SIZE, Component.text(TITLE));
        shop.inventory.setItem(0, new ItemStack(Material.PAPER));
        shop.inventory.setItem(BUY, new ItemStack(Material.DIAMOND));
        shop.inventory.setItem(29, new ItemStack(Material.EMERALD));
        shop.inventory.setItem(31, new ItemStack(Material.GOLD_INGOT));
        shop.inventory.setItem(33, new ItemStack(Material.IRON_INGOT));
        return shop.inventory;
    }

    void clicked(int slot) {
        if (slot == BUY) {
            for (int marked = 0; marked < MARKED; marked++) {
                inventory.setItem(marked, new ItemStack(Material.LIME_CONCRETE));
            }
        }
    }

    @Override
    public Inventory getInventory() {
        return inventory;
    }
}
