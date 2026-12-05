package dev.slotmc.genrush.store;

import dev.slotmc.genrush.GenRush;
import dev.slotmc.genrush.util.Items;
import dev.slotmc.genrush.util.Menu;
import dev.slotmc.genrush.util.Num;
import dev.slotmc.genrush.util.Text;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The Credit Shop (/store, store.yml), ported from SlotCore. Category tabs on top of every page; each category is a
 * list of products, or generated from the rank ladder (type: ranks / rank-upgrades, paying only the difference).
 * Prices can be on sale, products can have a purchase limit, and every purchase goes through a confirm menu.
 */
public final class Store {
    private final GenRush plugin;
    private YamlConfiguration cfg;

    public Store(GenRush plugin) { this.plugin = plugin; }

    public void load() {
        File f = new File(plugin.getDataFolder(), "store.yml");
        if (!f.exists()) plugin.saveResource("store.yml", false);
        cfg = YamlConfiguration.loadConfiguration(f);
    }

    /** Why a product can't be bought right now (BUY = it can). */
    private enum State { BUY, OWNED, LOCKED, LIMIT, TOO_EXPENSIVE }

    /** A product ready to show and sell: from a products: entry or built from the rank ladder. */
    private record Product(String id, ConfigurationSection look, String name, List<String> lore, Map<String, String> ph,
                           long price, int limit, List<String> commands, State state) {}

    private List<String> categoryIds() {
        ConfigurationSection c = cfg.getConfigurationSection("categories");
        return c == null ? List.of() : new ArrayList<>(c.getKeys(false));
    }

    public List<String> categories() { return categoryIds(); }

    private ConfigurationSection category(String id) { return id == null ? null : cfg.getConfigurationSection("categories." + id); }

    private Map<String, String> basePh(Player p) {
        Map<String, String> ph = new HashMap<>();
        ph.put("player", p.getName());
        ph.put("balance", Num.commas(plugin.credits().get(p.getUniqueId())));
        return ph;
    }

    /** % off: the product's sale:, else its category's, else the global one. */
    private double sale(ConfigurationSection category, ConfigurationSection product) {
        if (product != null && product.contains("sale")) return product.getDouble("sale");
        if (category != null && category.contains("sale")) return category.getDouble("sale");
        return cfg.getDouble("sale", 0);
    }

    private static long discounted(long price, double sale) { return Math.max(0, Math.round(price * (1 - sale / 100))); }

    /** "{original} → {price}" text, with the struck-through original only while on sale. */
    private String priceText(long original, long price) {
        String fmt = cfg.getString(price < original ? "price-format-sale" : "price-format", "&a{price} &fCredits");
        return fmt.replace("{original}", Num.commas(original)).replace("{price}", Num.commas(price));
    }

    private String list(List<String> lines, String color) {
        List<String> out = new ArrayList<>();
        String fmt = cfg.getString("list-line", "{color} - &7{line}");
        for (String l : lines) out.add(fmt.replace("{color}", color).replace("{line}", l));
        return String.join("\n", out);
    }

    // ------------------------------------------------------------ building products

    private List<Product> products(Player p, String categoryId) {
        ConfigurationSection cat = category(categoryId);
        if (cat == null) return List.of();
        String type = cat.getString("type", "products");
        if (type.equalsIgnoreCase("ranks") || type.equalsIgnoreCase("rank-upgrades")) return rankProducts(p, cat, type.equalsIgnoreCase("rank-upgrades"));
        List<Product> out = new ArrayList<>();
        ConfigurationSection ps = cat.getConfigurationSection("products");
        if (ps == null) return out;
        long have = plugin.credits().get(p.getUniqueId());
        for (String key : ps.getKeys(false)) {
            ConfigurationSection pr = ps.getConfigurationSection(key);
            if (pr == null) continue;
            String id = categoryId + "." + key;
            long original = pr.getLong("price", 0), price = discounted(original, sale(cat, pr));
            int limit = pr.getInt("limit", 0), bought = plugin.credits().bought(p.getUniqueId(), id);
            String color = pr.getString("color", cat.getString("color", "&f"));
            String perm = pr.getString("owned-permission", "");
            State state = !perm.isEmpty() && p.hasPermission(perm) ? State.OWNED
                    : limit > 0 && bought >= limit ? State.LIMIT : have < price ? State.TOO_EXPENSIVE : State.BUY;
            Map<String, String> ph = basePh(p);
            ph.put("name", pr.getString("name", key));
            ph.put("color", color);
            ph.put("subtitle", pr.getString("subtitle", cat.getString("name", "")));
            ph.put("description", String.join("\n", pr.getStringList("description")));
            ph.put("amount", String.valueOf(pr.getInt("amount", 1)));
            ph.put("price", priceText(original, price));
            ph.put("type", pr.getString("type", ""));
            ph.put("limit_line", limit > 0 ? cfg.getString("limit-line", "{color} * &7Bought: &f{bought}&7/&f{limit}")
                    .replace("{bought}", String.valueOf(bought)).replace("{limit}", String.valueOf(limit)).replace("{color}", color) : "");
            out.add(new Product(id, pr, pr.getString("name", key), cfg.getStringList("product-lore"), ph, price, limit, pr.getStringList("commands"), state));
        }
        return out;
    }

    /** One product per rank of the ladder: the full rank, or the upgrade from the best rank the player has. */
    private List<Product> rankProducts(Player p, ConfigurationSection cat, boolean upgrade) {
        List<Product> out = new ArrayList<>();
        ConfigurationSection ladder = cfg.getConfigurationSection("ranks");
        if (ladder == null) return out;
        List<String> ids = new ArrayList<>(ladder.getKeys(false));
        int best = best(p);
        long have = plugin.credits().get(p.getUniqueId());
        for (int i = 0; i < ids.size(); i++) {
            ConfigurationSection r = ladder.getConfigurationSection(ids.get(i));
            // color: "#hex" dyes the leather chestplate and colours the text
            String hex = r.getString("color", "#FFFFFF"), color = hex.startsWith("#") ? "&" + hex : hex;
            long full = r.getLong("price", 0), original = full;
            if (upgrade && best >= 0 && best < i) original = full - ladder.getLong(ids.get(best) + ".price", 0);
            long price = discounted(original, sale(cat, null));
            State state = i <= best ? (upgrade ? State.LOCKED : State.OWNED) : have < price ? State.TOO_EXPENSIVE : State.BUY;
            Map<String, String> ph = basePh(p);
            ph.put("name", r.getString("name", ids.get(i)));
            ph.put("color", color);
            ph.put("rank", ids.get(i));
            ph.put("current", best >= 0 ? ladder.getString(ids.get(best) + ".name", ids.get(best)) : cfg.getString("no-rank", "&7No Rank"));
            ph.put("perks", list(r.getStringList("perks"), color));
            ph.put("commands", list(r.getStringList("commands"), color));
            ph.put("price", priceText(original, price));
            ph.put("type", r.getString("type", "Permanent"));
            ph.put("limit_line", "");
            List<String> commands = new ArrayList<>();
            for (String c : cfg.getStringList("rank-commands")) commands.add(c.replace("{rank}", ids.get(i)));
            if (cfg.getBoolean("remove-lower-ranks", true)) for (int j = 0; j < i; j++)
                for (String c : cfg.getStringList("rank-remove-commands")) commands.add(c.replace("{rank}", ids.get(j)));
            out.add(new Product("rank." + ids.get(i), r, cfg.getString(upgrade ? "rank-upgrade-name" : "rank-name", "{name}").replace("{name}", r.getString("name", ids.get(i))),
                    cfg.getStringList(upgrade ? "rank-upgrade-lore" : "rank-lore"), ph, price, 0, commands, state));
        }
        return out;
    }

    /** Index of the best rank of the ladder the player has (its permission:), -1 = none. */
    private int best(Player p) {
        ConfigurationSection ladder = cfg.getConfigurationSection("ranks");
        if (ladder == null) return -1;
        List<String> ids = new ArrayList<>(ladder.getKeys(false));
        int best = -1;
        for (int i = 0; i < ids.size(); i++) if (p.hasPermission(ladder.getString(ids.get(i) + ".permission", "-"))) best = i;
        return best;
    }

    /** The product's icon: its look, its name, the lore template; a template line that is only an empty placeholder is dropped. */
    private ItemStack icon(Product pr) {
        ConfigurationSection look = pr.state() == State.LOCKED && cfg.isConfigurationSection("locked-icon") ? cfg.getConfigurationSection("locked-icon") : pr.look();
        ItemStack it = Items.build(look, pr.ph());
        Map<String, String> ph = new HashMap<>(pr.ph());
        ph.put("action", Text.replace(cfg.getString("actions." + pr.state().name().toLowerCase().replace('_', '-'), ""), ph));
        List<String> lines = new ArrayList<>();
        for (String l : pr.lore()) {
            String t = l.trim();
            if (t.startsWith("{") && t.endsWith("}") && t.indexOf('}') == t.length() - 1 && ph.getOrDefault(t.substring(1, t.length() - 1), "").isEmpty()) continue;
            lines.add(l);
        }
        String nameFmt = cfg.getString(pr.id().startsWith("rank.") ? "rank-title" : "product-title", "&f{amount}x &8| {color}{name}");
        it.editMeta(m -> {
            m.displayName(Text.item(Text.replace(nameFmt.replace("{name}", pr.name()), ph)));
            m.lore(Items.lore(Text.replace(lines, ph)));
        });
        return it;
    }

    // ------------------------------------------------------------ menus

    public void open(Player p) {
        String def = cfg.getString("default-category", "");
        openCategory(p, category(def) != null ? def : categoryIds().isEmpty() ? "" : categoryIds().get(0));
    }

    public void openCategory(Player p, String id) {
        ConfigurationSection cat = category(id);
        if (cat == null) { open(p); return; }
        Map<String, String> ph = basePh(p);
        ph.put("category", cat.getString("name", id));
        Menu menu = new Menu(cfg.getConfigurationSection("menu"), ph);

        // tabs
        for (String other : categoryIds()) {
            ConfigurationSection c = category(other);
            if (c == null || !c.isConfigurationSection("tab")) continue;
            Map<String, String> tph = new HashMap<>(ph);
            tph.put("name", c.getString("name", other));
            tph.put("color", c.getString("color", "&f"));
            tph.put("count", String.valueOf(products(p, other).size()));
            tph.put("description", String.join("\n", c.getStringList("description")));
            ItemStack tab = Items.build(c.getConfigurationSection("tab"), tph);
            List<String> lore = cfg.getStringList(other.equals(id) ? "tab-lore-selected" : "tab-lore");
            tab.editMeta(m -> {
                m.displayName(Text.item(Text.replace(cfg.getString("tab-title", "{color}&l{name}"), tph)));
                m.lore(Items.lore(Text.replace(lore, tph)));
                if (other.equals(id)) m.setEnchantmentGlintOverride(true);
            });
            menu.set(c.getInt("tab.slot"), tab, e -> openCategory(p, other));
        }

        // products: their own slot, the rank ladder's slots:, or the next free content slot
        List<Integer> content = Menu.slots(cfg.getConfigurationSection("menu"), "content-slots");
        List<Integer> rankSlots = Menu.slots(cat, "slots");
        List<String> rankIds = cfg.isConfigurationSection("ranks") ? new ArrayList<>(cfg.getConfigurationSection("ranks").getKeys(false)) : List.of();
        int next = 0;
        for (Product pr : products(p, id)) {
            int slot = pr.look().contains("slot") ? pr.look().getInt("slot") : next < content.size() ? content.get(next++) : -1;
            if (pr.id().startsWith("rank.")) {
                int idx = rankIds.indexOf(pr.id().substring(5));
                if (idx >= 0 && idx < rankSlots.size()) slot = rankSlots.get(idx);
            }
            if (slot < 0) continue;
            menu.set(slot, icon(pr), e -> click(p, id, pr));
        }
        menu.open(p);
    }

    private void click(Player p, String category, Product pr) {
        switch (pr.state()) {
            case OWNED -> plugin.msg(p, "store-owned");
            case LOCKED -> plugin.msg(p, "store-locked");
            case LIMIT -> plugin.msg(p, "store-limit", Map.of("limit", String.valueOf(pr.limit())));
            case TOO_EXPENSIVE -> plugin.msg(p, "store-not-enough", Map.of("cost", Num.commas(pr.price()),
                    "balance", Num.commas(plugin.credits().get(p.getUniqueId()))));
            case BUY -> {
                if (cfg.getBoolean("confirm", true)) openConfirm(p, category, pr);
                else { buy(p, category, pr); openCategory(p, category); }
            }
        }
    }

    private void openConfirm(Player p, String category, Product pr) {
        ConfigurationSection sec = cfg.getConfigurationSection("confirm-menu");
        Map<String, String> ph = new HashMap<>(pr.ph());
        ph.put("product", Text.replace(pr.name(), pr.ph()));
        Menu menu = new Menu(sec, ph);
        menu.set(sec.getInt("product-slot", 13), icon(pr), null);
        menu.set(sec.getInt("confirm.slot"), Items.build(sec.getConfigurationSection("confirm"), ph), e -> {
            buy(p, category, pr);
            openCategory(p, category);
        });
        menu.set(sec.getInt("cancel.slot"), Items.build(sec.getConfigurationSection("cancel"), ph), e -> openCategory(p, category));
        menu.open(p);
    }

    /** Re-checks the product (things may have changed since the menu opened), takes the Credits and runs its commands. */
    private void buy(Player p, String category, Product shown) {
        Product pr = null;
        for (Product x : products(p, category)) if (x.id().equals(shown.id())) pr = x;
        if (pr == null) return;
        if (pr.state() != State.BUY) { click(p, category, pr); return; }
        if (!plugin.credits().take(p.getUniqueId(), pr.price())) {
            plugin.msg(p, "store-not-enough", Map.of("cost", Num.commas(pr.price()), "balance", Num.commas(plugin.credits().get(p.getUniqueId()))));
            return;
        }
        if (pr.limit() > 0) plugin.credits().addBought(p.getUniqueId(), pr.id());
        Menu.runCommands(p, pr.commands(), basePh(p));
        plugin.msg(p, "store-bought", Map.of("product", Text.replace(pr.name(), pr.ph()), "price", Num.commas(pr.price())));
        p.playSound(p.getLocation(), cfg.getString("sound", "entity.player.levelup"), 1, 1.4f);
    }
}
