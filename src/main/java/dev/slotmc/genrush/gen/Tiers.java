package dev.slotmc.genrush.gen;

import dev.slotmc.genrush.GenRush;
import dev.slotmc.genrush.util.Items;
import dev.slotmc.genrush.util.Num;
import dev.slotmc.genrush.util.Text;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * The generator tiers from gens.yml: the gen block, what it drops and what that sells for, and the cost to
 * upgrade to the next tier. Gen items and drops carry their tier in the PDC (keys {@code genrush:gen} and
 * {@code genrush:drop}), so prices always come from the current config.
 */
public final class Tiers {
    public static final NamespacedKey GEN_KEY = new NamespacedKey("genrush", "gen");
    public static final NamespacedKey DROP_KEY = new NamespacedKey("genrush", "drop");

    /** One tier. {@code upgradeCost} is the price to go from this tier to the next (0 at the top). */
    public record Tier(int id, String name, Material block, ConfigurationSection drop, double value, double upgradeCost) { }

    private final TreeMap<Integer, Tier> tiers = new TreeMap<>();
    private ConfigurationSection genItem;

    public void load(FileConfiguration cfg) {
        tiers.clear();
        genItem = cfg.getConfigurationSection("gen-item");
        ConfigurationSection sec = cfg.getConfigurationSection("tiers");
        if (sec == null) return;
        for (String k : sec.getKeys(false)) {
            ConfigurationSection t = sec.getConfigurationSection(k);
            int id;
            try { id = Integer.parseInt(k); } catch (NumberFormatException e) { continue; }
            if (t == null) continue;
            Material block = Items.material(t.getString("block"), Material.COAL_ORE);
            if (!block.isBlock()) {
                GenRush.get().getLogger().warning("gens.yml tier " + k + ": " + block + " is not a block");
                block = Material.COAL_ORE;
            }
            tiers.put(id, new Tier(id, t.getString("name", "Tier " + id), block,
                    t.getConfigurationSection("drop"), t.getDouble("drop.value", 1), t.getDouble("upgrade-cost", 0)));
        }
    }

    public Tier get(int id) { return tiers.get(id); }

    public Tier first() { return tiers.isEmpty() ? null : tiers.firstEntry().getValue(); }

    /** The next tier, or null at the top. */
    public Tier next(int id) {
        Map.Entry<Integer, Tier> e = tiers.higherEntry(id);
        return e == null ? null : e.getValue();
    }

    public int count() { return tiers.size(); }

    public Map<String, String> ph(Tier t) {
        Tier n = next(t.id());
        String plain = t.name().replaceAll("(?i)&[lonmk]", "");   // the name without bold etc., for inside a sentence
        String drop = t.drop() == null ? plain + " Drop" : t.drop().getString("name", plain + " Drop").replaceAll("(?i)&[lonmk]", "");
        return Map.of("tier", String.valueOf(t.id()), "name", t.name(), "plain", plain, "drop", drop, "value", Num.fmt(t.value()),
                "next", n == null ? "&7Max" : n.name(), "cost", n == null ? "-" : Num.fmt(t.upgradeCost()));
    }

    /** The placeable gen item of a tier. */
    public ItemStack genItem(Tier t, int amount) {
        ItemStack item = new ItemStack(t.block(), Math.max(1, amount));
        ItemMeta meta = item.getItemMeta();
        Map<String, String> ph = ph(t);
        if (genItem != null) {
            meta.displayName(Text.item(Text.replace(genItem.getString("name", "{name}"), ph)));
            if (genItem.contains("lore")) meta.lore(Items.lore(Text.replace(genItem.getStringList("lore"), ph)));
            Items.apply(meta, genItem, ph);
        } else meta.itemName(Text.item(t.name()));
        meta.getPersistentDataContainer().set(GEN_KEY, PersistentDataType.INTEGER, t.id());
        item.setItemMeta(meta);
        return item;
    }

    /** What a gen of this tier drops. */
    public ItemStack drop(Tier t) {
        ItemStack item;
        if (t.drop() != null) item = Items.build(t.drop(), ph(t));
        else item = new ItemStack(Material.COAL);
        item.setAmount(1);
        ItemMeta meta = item.getItemMeta();
        meta.getPersistentDataContainer().set(DROP_KEY, PersistentDataType.INTEGER, t.id());
        item.setItemMeta(meta);
        return item;
    }

    /** The gen tier of an item, or -1. */
    public static int genTier(ItemStack item) { return tag(item, GEN_KEY); }

    /** The drop tier of an item, or -1. */
    public static int dropTier(ItemStack item) { return tag(item, DROP_KEY); }

    private static int tag(ItemStack item, NamespacedKey key) {
        if (item == null || !item.hasItemMeta()) return -1;
        Integer v = item.getItemMeta().getPersistentDataContainer().get(key, PersistentDataType.INTEGER);
        return v == null ? -1 : v;
    }

    public List<Tier> all() { return new ArrayList<>(tiers.values()); }
}
