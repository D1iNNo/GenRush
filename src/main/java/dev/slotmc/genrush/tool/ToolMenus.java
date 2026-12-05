package dev.slotmc.genrush.tool;

import dev.slotmc.genrush.GenRush;
import dev.slotmc.genrush.util.Items;
import dev.slotmc.genrush.util.Menu;
import dev.slotmc.genrush.util.Num;
import dev.slotmc.genrush.util.Text;
import dev.slotmc.genrush.zone.Choice;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** The tool menu (enchants of the current mode, switch pickaxe / hoe) and the backpack menu, both laid out in tool.yml. */
public final class ToolMenus {
    private final GenRush plugin;

    public ToolMenus(GenRush plugin) { this.plugin = plugin; }

    private ConfigurationSection sec(String path) { return plugin.tools().cfg().getConfigurationSection(path); }

    private Map<String, String> ph(Player p) {
        Map<String, String> ph = plugin.tools().ph(p);
        ph.put("worth", Num.fmt(plugin.tools().backpackWorth(p)));
        ToolData d = plugin.tools().data(p);
        int maxUp = plugin.tools().cfg().getInt("backpack.max-upgrades", 50);
        ph.put("upgrade_cost", d.upgrades >= maxUp ? "-" : Num.fmt(plugin.tools().upgradeCost(d)));
        ph.put("upgrade_amount", Num.commas(plugin.tools().cfg().getLong("backpack.per-upgrade", 2500)));
        ph.put("upgrades", String.valueOf(d.upgrades));
        ph.put("max_upgrades", String.valueOf(maxUp));
        ph.put("balance", Num.fmt(plugin.eco().getBalance(p)));
        return ph;
    }

    // ------------------------------------------------------------------ tool menu

    public void open(Player p) {
        Tools tools = plugin.tools();
        ToolData d = tools.data(p);
        ConfigurationSection sec = sec("menu");
        Menu menu = new Menu(sec, ph(p));
        List<Integer> slots = sec == null ? List.of() : Menu.slots(sec, "enchant-slots");
        int i = 0;
        for (Enchant e : tools.enchants(d.mode).values()) {
            if (i >= slots.size()) break;
            menu.set(slots.get(i++), icon(p, d, e), click -> {
                int times = click.isShiftClick() ? Integer.MAX_VALUE : click.isRightClick() ? 10 : 1;
                tools.buy(p, e, times);
                open(p);
            });
        }
        menu.open(p);
    }

    private ItemStack icon(Player p, ToolData d, Enchant e) {
        int lvl = d.enchant(e.mode(), e.id());
        String state = d.level < e.unlockLevel() ? "locked" : lvl >= e.maxLevel() ? "maxed" : "unlocked";
        Map<String, String> ph = new HashMap<>();
        ph.put("enchant", e.name());
        ph.put("level", String.valueOf(lvl));
        ph.put("max", String.valueOf(e.maxLevel()));
        ph.put("unlock", String.valueOf(e.unlockLevel()));
        ph.put("cost", lvl >= e.maxLevel() ? "-" : Num.fmt(e.cost(lvl)));
        ph.put("tokens", Num.fmt(d.tokens));
        ph.put("tool_level", String.valueOf(d.level));
        ph.put("chance", Num.dec(e.chance(Math.max(1, lvl))));
        ConfigurationSection s = sec("enchant-icon");
        List<String> lore = new ArrayList<>();
        for (String line : s == null ? List.<String>of() : s.getStringList("lore")) {
            if (line.contains("{description}")) { for (String l : e.description()) lore.add(line.replace("{description}", l)); continue; }
            if (line.contains("{status}")) { lore.addAll(s.getStringList("status." + state)); continue; }
            lore.add(line);
        }
        ItemStack item = Items.simple(state.equals("locked") && s != null ? Items.material(s.getString("locked-material"), e.icon()) : e.icon(),
                Text.replace(s == null ? "{enchant}" : s.getString("name", "{enchant} &7{level}"), ph), Text.replace(lore, ph));
        if (state.equals("maxed")) {
            ItemMeta meta = item.getItemMeta();
            meta.setEnchantmentGlintOverride(true);
            item.setItemMeta(meta);
        }
        item.setAmount(Math.max(1, Math.min(64, lvl)));
        return item;
    }

    // ------------------------------------------------------------------ backpack

    public void openBackpack(Player p) {
        Tools tools = plugin.tools();
        ToolData d = tools.data(p);
        ConfigurationSection sec = sec("backpack-menu");
        Menu menu = new Menu(sec, ph(p));
        List<Integer> slots = sec == null ? List.of() : Menu.slots(sec, "content-slots");
        ConfigurationSection is = sec("backpack-menu.content-item");
        int i = 0;
        for (Map.Entry<String, Long> e : d.backpack.entrySet()) {
            if (i >= slots.size()) break;
            Choice c = plugin.zones().choice(e.getKey());
            if (c == null || e.getValue() <= 0) continue;
            Map<String, String> ph = Map.of("name", c.name(), "amount", Num.commas(e.getValue()),
                    "worth", Num.fmt(c.value() * e.getValue() * plugin.gens().sellMultiplier(p)));
            ItemStack item = Items.simple(c.icon(), Text.replace(is == null ? "{name}" : is.getString("name", "{name}"), ph),
                    is == null ? List.of() : Text.replace(is.getStringList("lore"), ph));
            item.setAmount((int) Math.max(1, Math.min(64, e.getValue())));
            menu.set(slots.get(i++), item, null);
        }
        menu.open(p);
    }

}
