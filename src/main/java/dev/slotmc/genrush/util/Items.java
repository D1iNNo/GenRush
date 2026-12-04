package dev.slotmc.genrush.util;

import com.destroystokyo.paper.profile.PlayerProfile;
import com.destroystokyo.paper.profile.ProfileProperty;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.SkullMeta;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Builds items from config. Every GUI / item section accepts:
 *   material: DIAMOND_PICKAXE
 *   amount: 1
 *   name: "&#97CFF5Name"
 *   lore: [ "line", "line" ]
 *   custom-model-data: 1001
 *   item-model: "namespace:key"     (1.21.4+ resource pack item models)
 *   head: "<base64 texture>"        (only for PLAYER_HEAD)
 *   glow: true
 *   max-stack: 64                   (1-99; lets unstackable items like shulker boxes stack)
 *   hide-flags: true
 */
public final class Items {
    private Items() {}

    public static ItemStack build(ConfigurationSection sec, Map<String, String> ph) {
        if (sec == null) return new ItemStack(Material.STONE);
        Material mat = material(Text.replace(sec.getString("material", "STONE"), ph), Material.STONE);
        ItemStack item = new ItemStack(mat, Math.max(1, sec.getInt("amount", 1)));
        ItemMeta meta = item.getItemMeta();
        if (meta == null) return item;
        if (sec.contains("name")) meta.displayName(Text.item(Text.replace(sec.getString("name"), ph)));
        if (sec.contains("lore")) meta.lore(lore(Text.replace(sec.getStringList("lore"), ph)));
        apply(meta, sec, ph);
        if (sec.getBoolean("hide-flags", true)) hideDefaultAttributes(meta);
        item.setItemMeta(meta);
        return item;
    }

    /**
     * Since 1.20.5 HIDE_ATTRIBUTES only hides modifiers the item stores itself, so armor and tools still
     * show their defaults ("When on Body: +3 Armor"). A stored no-op modifier replaces the defaults and is hidden.
     * Only used by build() (icons, vouchers), never on worn armor or the pickaxe, which go through apply().
     */
    private static void hideDefaultAttributes(ItemMeta meta) {
        if (meta.hasAttributeModifiers()) return;
        meta.addAttributeModifier(org.bukkit.attribute.Attribute.LUCK, new org.bukkit.attribute.AttributeModifier(
                new NamespacedKey("slotcore", "hide"), 0, org.bukkit.attribute.AttributeModifier.Operation.ADD_NUMBER,
                org.bukkit.inventory.EquipmentSlotGroup.ANY));
    }

    @SuppressWarnings("deprecation")
    public static void apply(ItemMeta meta, ConfigurationSection sec, Map<String, String> ph) {
        int cmd = sec.getInt("custom-model-data", 0);
        if (cmd > 0) meta.setCustomModelData(cmd);
        String model = sec.getString("item-model", "");
        if (model != null && !model.isEmpty()) {
            NamespacedKey key = NamespacedKey.fromString(Text.replace(model, ph).toLowerCase());
            if (key != null) {
                try { meta.setItemModel(key); } catch (Throwable ignored) { }
                LegacyModel.apply(meta, key.toString());
            }
        }
        if (sec.getBoolean("glow", false)) meta.setEnchantmentGlintOverride(true);
        int stack = sec.getInt("max-stack", 0);
        if (stack > 0) meta.setMaxStackSize(Math.min(99, stack));
        if (sec.getBoolean("hide-flags", true)) meta.addItemFlags(ItemFlag.values());
        if (meta instanceof org.bukkit.inventory.meta.LeatherArmorMeta leather && sec.contains("color")) {
            String hex = Text.replace(sec.getString("color", ""), ph).replace("#", "").trim();
            try { leather.setColor(org.bukkit.Color.fromRGB(Integer.parseInt(hex, 16))); } catch (NumberFormatException ignored) { }
        }
        if (meta instanceof SkullMeta skull && sec.contains("head")) {
            String head = Text.replace(sec.getString("head", ""), ph);
            if (head.length() > 20) {
                PlayerProfile profile = Bukkit.createProfile(UUID.nameUUIDFromBytes(head.getBytes()), "slot");
                profile.setProperty(new ProfileProperty("textures", head));
                skull.setPlayerProfile(profile);
            } else if (!head.isEmpty()) {
                skull.setOwningPlayer(Bukkit.getOfflinePlayer(head));
            }
        }
    }

    public static List<Component> lore(List<String> lines) {
        List<Component> out = new ArrayList<>();
        for (String l : lines) out.add(Text.item(l));
        return out;
    }

    public static Material material(String name, Material def) {
        if (name == null) return def;
        Material m = Material.matchMaterial(name.trim().toUpperCase());
        return m == null ? def : m;
    }

    public static ItemStack simple(Material m, String name, List<String> lore) {
        ItemStack i = new ItemStack(m);
        ItemMeta meta = i.getItemMeta();
        meta.displayName(Text.item(name));
        if (lore != null) meta.lore(lore(lore));
        meta.addItemFlags(ItemFlag.values());
        i.setItemMeta(meta);
        return i;
    }
}
