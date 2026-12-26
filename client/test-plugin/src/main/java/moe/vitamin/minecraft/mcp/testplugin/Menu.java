package moe.vitamin.minecraft.mcp.testplugin;

import com.google.gson.Gson;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;

record Menu(int size, List<Item> items) {

    record Item(int slot, String material, int amount, String name, List<String> lore) {

        ItemStack stack() {
            ItemStack stack = new ItemStack(Material.valueOf(material), amount);
            stack.editMeta(meta -> {
                meta.displayName(Component.text(name, NamedTextColor.GOLD));
                if (!lore.isEmpty()) {
                    meta.lore(lore.stream().map(line -> Component.text(line, NamedTextColor.GRAY)).toList());
                }
            });
            return stack;
        }
    }

    static Menu load() {
        try (InputStream in = Menu.class.getResourceAsStream("/menu.json");
                Reader reader = new InputStreamReader(in, StandardCharsets.UTF_8)) {
            return new Gson().fromJson(reader, Menu.class);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    Inventory open(String title) {
        Inventory inventory = Bukkit.createInventory(null, size, Component.text(title));
        items.forEach(item -> inventory.setItem(item.slot(), item.stack()));
        return inventory;
    }
}
