package dev.slotmc.genrush.util;

import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

/**
 * Custom items for clients older than 1.21.4. Those don't read the item_model's item definition, so every item with
 * an item-model also gets a custom_model_data number made from the model key, and the resource pack's legacy overlay
 * (tools/legacy-models) maps that number to the same model. SlotCrates and SlotCosmetics use the same formula.
 */
public final class LegacyModel {
    private LegacyModel() {}

    /** "slotmc:gift_blue" -> a stable number from 100000 to 999999. */
    public static int cmd(String key) { return 100000 + Math.floorMod(key.toLowerCase().hashCode(), 900000); }

    /** Adds the number unless the item already has its own custom-model-data. */
    @SuppressWarnings("deprecation")
    public static void apply(ItemMeta meta, String key) {
        if (key == null || key.isEmpty() || meta.hasCustomModelData()) return;
        meta.setCustomModelData(cmd(key));
    }

    /** Gives the number to items made before it existed (item-model but no custom-model-data). */
    @SuppressWarnings("deprecation")
    public static void upgrade(Inventory inv) {
        if (inv == null) return;
        ItemStack[] items = inv.getContents();
        for (int i = 0; i < items.length; i++) {
            ItemStack it = items[i];
            if (it == null || !it.hasItemMeta()) continue;
            ItemMeta meta = it.getItemMeta();
            if (!meta.hasItemModel() || meta.hasCustomModelData()) continue;
            apply(meta, meta.getItemModel().toString());
            it.setItemMeta(meta);
            inv.setItem(i, it);
        }
    }

    /** Upgrades old items in player inventories, ender chests and opened containers. */
    public static final class Upgrade implements Listener {
        @EventHandler(priority = EventPriority.MONITOR)
        public void onJoin(PlayerJoinEvent e) {
            upgrade(e.getPlayer().getInventory());
            upgrade(e.getPlayer().getEnderChest());
        }

        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        public void onOpen(InventoryOpenEvent e) {
            if (e.getInventory().getHolder() != null) upgrade(e.getInventory());
        }
    }
}
