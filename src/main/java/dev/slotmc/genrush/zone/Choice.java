package dev.slotmc.genrush.zone;

import org.bukkit.Material;
import org.bukkit.block.data.BlockData;
import org.bukkit.inventory.ItemStack;

/**
 * One ore (mine) or crop (farm) a player can pick in /mine or /farm.
 *
 * @param stages  client block ids while a crop grows back, youngest first (empty = air until it is back)
 * @param fullId  client block id of the grown / unbroken block
 * @param item    what breaking one gives (tagged genrush:res = "zone:id", worth {@code value} in /sell)
 */
public record Choice(String zone, String id, String name, BlockData block, int fullId, int[] stages,
                     ItemStack item, double value, int prestige, Material icon) {

    /** genrush:res tag of this choice's item. */
    public String key() { return zone + ":" + id; }
}
