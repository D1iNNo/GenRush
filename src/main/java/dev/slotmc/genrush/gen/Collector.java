package dev.slotmc.genrush.gen;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import dev.slotmc.genrush.GenRush;
import dev.slotmc.genrush.gen.Tiers.Tier;
import dev.slotmc.genrush.util.Formula;
import dev.slotmc.genrush.util.Items;
import dev.slotmc.genrush.util.Menu;
import dev.slotmc.genrush.util.Num;
import dev.slotmc.genrush.util.Text;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.OfflinePlayer;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.inventory.InventoryMoveItemEvent;
import org.bukkit.event.inventory.InventoryPickupItemEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;

/**
 * Collector Hoppers (config.yml collector): a placeable hopper item. Gen drops that flow into it (water streams,
 * falling onto it) are stored inside it instead of the hopper's inventory. Each hopper holds base + upgrades ×
 * per-upgrade drops; upgrades cost money and stay on the hopper when it's picked up. Right-click opens it,
 * breaking it sells what's inside and gives the hopper back. /sell empties all of a player's hoppers.
 */
public final class Collector implements Listener {
    public static final NamespacedKey KEY = new NamespacedKey("genrush", "collector");
    private static final Gson GSON = new Gson();

    /** One placed Collector Hopper. contents: gen tier id → drops stored. */
    public static final class Hopper {
        public final String world;
        public final int x, y, z;
        public final UUID owner;
        public int upgrades;
        public final Map<String, Long> contents = new LinkedHashMap<>();
        boolean dirty;

        Hopper(String world, int x, int y, int z, UUID owner, int upgrades) {
            this.world = world; this.x = x; this.y = y; this.z = z; this.owner = owner; this.upgrades = upgrades;
        }

        public String key() { return Gen.key(world, x, y, z); }

        public long stored() {
            long n = 0;
            for (long v : contents.values()) n += v;
            return n;
        }

        Block block() {
            World w = Bukkit.getWorld(world);
            return w == null ? null : w.getBlockAt(x, y, z);
        }
    }

    private final GenRush plugin;
    private final Map<String, Hopper> hoppers = new HashMap<>();
    private final Map<UUID, Set<String>> byOwner = new HashMap<>();

    public Collector(GenRush plugin) { this.plugin = plugin; }

    private ConfigurationSection cfg() { return plugin.getConfig().getConfigurationSection("collector"); }

    private String str(String path, String def) { return cfg() == null ? def : cfg().getString(path, def); }

    // ------------------------------------------------------------------ storage

    public void loadAll() {
        for (Object[] r : plugin.db().loadCollectors()) {
            Hopper h = new Hopper((String) r[0], (int) r[1], (int) r[2], (int) r[3], (UUID) r[4], (int) r[5]);
            String json = (String) r[6];
            if (json != null && !json.isEmpty()) {
                Map<String, Long> m = GSON.fromJson(json, new TypeToken<Map<String, Long>>() { }.getType());
                if (m != null) h.contents.putAll(m);
            }
            add(h);
        }
        Bukkit.getScheduler().runTaskTimer(plugin, this::saveDirty, 600, 600);
    }

    private void add(Hopper h) {
        hoppers.put(h.key(), h);
        byOwner.computeIfAbsent(h.owner, k -> new HashSet<>()).add(h.key());
    }

    private void remove(Hopper h) {
        hoppers.remove(h.key());
        Set<String> own = byOwner.get(h.owner);
        if (own != null) { own.remove(h.key()); if (own.isEmpty()) byOwner.remove(h.owner); }
        plugin.db().deleteCollector(h.world, h.x, h.y, h.z);
    }

    private void save(Hopper h) {
        h.dirty = false;
        plugin.db().saveCollector(h.world, h.x, h.y, h.z, h.owner, h.upgrades, GSON.toJson(h.contents));
    }

    public void saveDirty() { for (Hopper h : hoppers.values()) if (h.dirty) save(h); }

    public Hopper at(Block b) { return hoppers.get(Gen.key(b)); }

    private Hopper at(Location l) { return l == null || l.getWorld() == null ? null : hoppers.get(Gen.key(l.getWorld().getName(), l.getBlockX(), l.getBlockY(), l.getBlockZ())); }

    public List<Hopper> of(UUID owner) {
        List<Hopper> out = new ArrayList<>();
        for (String k : byOwner.getOrDefault(owner, Set.of())) { Hopper h = hoppers.get(k); if (h != null) out.add(h); }
        return out;
    }

    public int placed(UUID owner) { return byOwner.getOrDefault(owner, Set.of()).size(); }

    public int max() { return cfg() == null ? 5 : cfg().getInt("max-per-player", 5); }

    // ------------------------------------------------------------------ capacity, upgrades, selling

    public long capacity(Hopper h) {
        return (cfg() == null ? 2000 : cfg().getLong("base", 2000)) + (long) h.upgrades * (cfg() == null ? 1000 : cfg().getLong("per-upgrade", 1000));
    }

    public int maxUpgrades() { return cfg() == null ? 50 : cfg().getInt("max-upgrades", 50); }

    public double upgradeCost(Hopper h) {
        return Formula.eval(str("upgrade-cost-formula", "5000 * 1.5^{upgrades}"), "upgrades", (double) h.upgrades);
    }

    public long stored(UUID owner) { long n = 0; for (Hopper h : of(owner)) n += h.stored(); return n; }

    public long capacity(UUID owner) { long n = 0; for (Hopper h : of(owner)) n += capacity(h); return n; }

    private Tier tier(String key) {
        try { return plugin.tiers().get(Integer.parseInt(key)); } catch (NumberFormatException e) { return null; }
    }

    /** Empties one hopper: {drops, money before the sell multiplier}. */
    private double[] take(Hopper h) {
        double count = 0, money = 0;
        for (Map.Entry<String, Long> e : h.contents.entrySet()) {
            Tier t = tier(e.getKey());
            if (t == null) continue;
            count += e.getValue();
            money += t.value() * e.getValue();
        }
        h.contents.clear();
        h.dirty = true;
        return new double[]{count, money};
    }

    /** Empties every hopper of a player (for /sell): {drops, money before the sell multiplier}. */
    public double[] takeAll(UUID owner) {
        double count = 0, money = 0;
        for (Hopper h : of(owner)) { double[] r = take(h); count += r[0]; money += r[1]; }
        return new double[]{count, money};
    }

    private double worth(Hopper h, Player p) {
        double money = 0;
        for (Map.Entry<String, Long> e : h.contents.entrySet()) {
            Tier t = tier(e.getKey());
            if (t != null) money += t.value() * e.getValue();
        }
        return money * plugin.gens().sellMultiplier(p);
    }

    /** Sells one hopper's drops to its owner (online: with their sell multiplier). Returns the money. */
    private double sell(Hopper h) {
        double[] r = take(h);
        if (r[0] <= 0) return 0;
        Player p = Bukkit.getPlayer(h.owner);
        double money = r[1] * (p == null ? 1 : plugin.gens().sellMultiplier(p));
        OfflinePlayer op = p != null ? p : Bukkit.getOfflinePlayer(h.owner);
        plugin.eco().depositPlayer(op, money);
        if (p != null) plugin.msg(p, "sold", Map.of("amount", Num.commas(r[0]), "money", Num.fmt(money),
                "multiplier", Num.dec(plugin.gens().sellMultiplier(p))));
        return money;
    }

    private void upgrade(Player p, Hopper h) {
        if (h.upgrades >= maxUpgrades()) { plugin.msg(p, "collector-max"); return; }
        double cost = upgradeCost(h);
        if (!plugin.eco().has(p, cost)) { plugin.msg(p, "not-enough", Map.of("cost", Num.fmt(cost))); return; }
        plugin.eco().withdrawPlayer(p, cost);
        h.upgrades++;
        h.dirty = true;
        plugin.msg(p, "collector-upgraded", Map.of("capacity", Num.commas(capacity(h)), "cost", Num.fmt(cost)));
        p.playSound(p.getLocation(), Sound.BLOCK_ANVIL_USE, 0.5f, 1.4f);
    }

    // ------------------------------------------------------------------ the item

    /** A Collector Hopper item; upgrades are kept on it. */
    public ItemStack item(int upgrades, int amount) {
        Map<String, String> ph = Map.of("upgrades", String.valueOf(upgrades),
                "capacity", Num.commas((cfg() == null ? 2000 : cfg().getLong("base", 2000)) + (long) upgrades * (cfg() == null ? 1000 : cfg().getLong("per-upgrade", 1000))));
        ConfigurationSection is = cfg() == null ? null : cfg().getConfigurationSection("item");
        ItemStack item = new ItemStack(Material.HOPPER, Math.max(1, amount));
        ItemMeta meta = item.getItemMeta();
        meta.itemName(Text.item(Text.replace(is == null ? "&#FFB347&lCollector Hopper" : is.getString("name", "&#FFB347&lCollector Hopper"), ph)));
        if (is != null) {
            meta.lore(Items.lore(Text.replace(is.getStringList("lore"), ph)));
            Items.apply(meta, is, ph);
        }
        meta.setEnchantmentGlintOverride(true);
        meta.getPersistentDataContainer().set(KEY, PersistentDataType.INTEGER, upgrades);
        item.setItemMeta(meta);
        return item;
    }

    /** Upgrades on a Collector Hopper item, or -1 if it isn't one. */
    public static int itemUpgrades(ItemStack item) {
        if (item == null || !item.hasItemMeta()) return -1;
        Integer v = item.getItemMeta().getPersistentDataContainer().get(KEY, PersistentDataType.INTEGER);
        return v == null ? -1 : v;
    }

    public void give(Player p, int upgrades, int amount) {
        for (ItemStack left : p.getInventory().addItem(item(upgrades, amount)).values()) p.getWorld().dropItemNaturally(p.getLocation(), left);
    }

    /** /collector buy: one hopper for collector.cost. */
    public void buy(Player p) {
        double cost = cfg() == null ? 25000 : cfg().getDouble("cost", 25000);
        if (!plugin.eco().has(p, cost)) { plugin.msg(p, "not-enough", Map.of("cost", Num.fmt(cost))); return; }
        plugin.eco().withdrawPlayer(p, cost);
        give(p, 0, 1);
        plugin.msg(p, "collector-bought", Map.of("cost", Num.fmt(cost)));
    }

    public void info(CommandSender s, Player p) {
        plugin.msg(s, "collector-info", Map.of("placed", String.valueOf(placed(p.getUniqueId())), "max", String.valueOf(max()),
                "stored", Num.commas(stored(p.getUniqueId())), "capacity", Num.commas(capacity(p.getUniqueId())),
                "cost", Num.fmt(cfg() == null ? 25000 : cfg().getDouble("cost", 25000))));
    }

    // ------------------------------------------------------------------ menu

    private Map<String, String> ph(Hopper h, Player p) {
        Map<String, String> ph = new HashMap<>();
        ph.put("player", p.getName());
        ph.put("stored", Num.commas(h.stored()));
        ph.put("capacity", Num.commas(capacity(h)));
        ph.put("worth", Num.fmt(worth(h, p)));
        ph.put("upgrades", String.valueOf(h.upgrades));
        ph.put("max_upgrades", String.valueOf(maxUpgrades()));
        ph.put("upgrade_amount", Num.commas(cfg() == null ? 1000 : cfg().getLong("per-upgrade", 1000)));
        ph.put("upgrade_cost", h.upgrades >= maxUpgrades() ? "-" : Num.fmt(upgradeCost(h)));
        ph.put("balance", Num.fmt(plugin.eco().getBalance(p)));
        return ph;
    }

    /** A hopper's menu: the drops inside (highest tier first), sell, upgrade. */
    public void open(Player p, Hopper h) {
        ConfigurationSection sec = cfg() == null ? null : cfg().getConfigurationSection("menu");
        Map<String, String> ph = ph(h, p);
        Menu menu = new Menu(sec, ph);
        if (sec != null) {
            ConfigurationSection sell = sec.getConfigurationSection("sell"), up = sec.getConfigurationSection("upgrade");
            if (sell != null) menu.set(sell.getInt("slot", 40), Items.build(sell, ph), e -> { sell(h); open(p, h); });
            if (up != null) menu.set(up.getInt("slot", 38), Items.build(up, ph), e -> { upgrade(p, h); open(p, h); });
        }
        List<Integer> slots = sec == null ? List.of() : Menu.slots(sec, "content-slots");
        ConfigurationSection is = sec == null ? null : sec.getConfigurationSection("content-item");
        TreeMap<Integer, Long> byTier = new TreeMap<>(Comparator.reverseOrder());
        for (Map.Entry<String, Long> e : h.contents.entrySet()) {
            Tier t = tier(e.getKey());
            if (t != null && e.getValue() > 0) byTier.put(t.id(), e.getValue());
        }
        double mult = plugin.gens().sellMultiplier(p);
        int i = 0;
        for (Map.Entry<Integer, Long> e : byTier.entrySet()) {
            if (i >= slots.size()) break;
            Tier t = plugin.tiers().get(e.getKey());
            ItemStack item = plugin.tiers().drop(t);
            ItemMeta meta = item.getItemMeta();
            Map<String, String> iph = Map.of("amount", Num.commas(e.getValue()), "worth", Num.fmt(t.value() * e.getValue() * mult));
            meta.lore(Items.lore(is == null ? List.of() : Text.replace(is.getStringList("lore"), iph)));
            item.setItemMeta(meta);
            item.setAmount((int) Math.max(1, Math.min(64, e.getValue())));
            menu.set(slots.get(i++), item, null);
        }
        menu.open(p);
    }

    // ------------------------------------------------------------------ events

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent e) {
        int upgrades = itemUpgrades(e.getItemInHand());
        if (upgrades < 0) return;
        Player p = e.getPlayer();
        List<String> worlds = plugin.getConfig().getStringList("worlds");
        if (!worlds.isEmpty() && !worlds.contains(e.getBlock().getWorld().getName())) {
            e.setCancelled(true);
            plugin.msg(p, "wrong-world");
            return;
        }
        if (placed(p.getUniqueId()) >= max()) {
            e.setCancelled(true);
            plugin.msg(p, "collector-limit", Map.of("max", String.valueOf(max())));
            return;
        }
        Block b = e.getBlock();
        Hopper h = new Hopper(b.getWorld().getName(), b.getX(), b.getY(), b.getZ(), p.getUniqueId(), upgrades);
        add(h);
        save(h);
        plugin.msg(p, "collector-placed", Map.of("capacity", Num.commas(capacity(h)),
                "placed", String.valueOf(placed(p.getUniqueId())), "max", String.valueOf(max())));
    }

    /** Owner (or admin) breaks it: what's inside is sold, the hopper (with its upgrades) goes back to them. */
    @EventHandler(priority = EventPriority.LOW)
    public void onBreak(BlockBreakEvent e) {
        Hopper h = at(e.getBlock());
        if (h == null) return;
        e.setCancelled(true);
        Player p = e.getPlayer();
        if (!h.owner.equals(p.getUniqueId()) && !p.hasPermission("genrush.admin")) { plugin.msg(p, "not-yours"); return; }
        pickUp(p, h);
    }

    /** Sells what's inside, removes the hopper and gives it (with its upgrades) to the player. */
    public void pickUp(Player p, Hopper h) {
        sell(h);
        remove(h);
        World w = Bukkit.getWorld(h.world);
        if (w != null) w.getBlockAt(h.x, h.y, h.z).setType(Material.AIR, false);
        give(p, h.upgrades, 1);
        plugin.msg(p, "collector-picked-up");
    }

    /** Right-click: its menu (owner or admin). */
    @EventHandler(priority = EventPriority.HIGH)
    public void onInteract(PlayerInteractEvent e) {
        if (e.getAction() != Action.RIGHT_CLICK_BLOCK || e.getHand() != EquipmentSlot.HAND || e.getClickedBlock() == null) return;
        Hopper h = at(e.getClickedBlock());
        if (h == null) return;
        Player p = e.getPlayer();
        if (p.isSneaking() && e.getItem() != null && e.getItem().getType().isBlock()) return;   // sneak-place against it
        e.setCancelled(true);
        if (!h.owner.equals(p.getUniqueId()) && !p.hasPermission("genrush.admin")) { plugin.msg(p, "not-yours"); return; }
        open(p, h);
    }

    /** Gen drops that reach the hopper are stored; anything else stays where it is. */
    @EventHandler(priority = EventPriority.HIGH)
    public void onPickup(InventoryPickupItemEvent e) {
        Hopper h = at(e.getInventory().getLocation());
        if (h == null) return;
        e.setCancelled(true);
        ItemStack s = e.getItem().getItemStack();
        int tier = Tiers.dropTier(s);
        if (tier < 0) return;
        long space = capacity(h) - h.stored();
        if (space <= 0) return;
        int n = (int) Math.min(space, s.getAmount());
        h.contents.merge(String.valueOf(tier), (long) n, Long::sum);
        h.dirty = true;
        if (n >= s.getAmount()) e.getItem().remove();
        else { s.setAmount(s.getAmount() - n); e.getItem().setItemStack(s); }
    }

    /** Collector hoppers don't pass items on and don't take items from other hoppers / chests. */
    @EventHandler(priority = EventPriority.HIGH)
    public void onMove(InventoryMoveItemEvent e) {
        if (isCollector(e.getDestination()) || isCollector(e.getSource())) e.setCancelled(true);
    }

    private boolean isCollector(Inventory inv) { return inv != null && at(inv.getLocation()) != null; }

    @EventHandler(ignoreCancelled = true)
    public void onEntityExplode(EntityExplodeEvent e) { e.blockList().removeIf(b -> at(b) != null); }

    @EventHandler(ignoreCancelled = true)
    public void onBlockExplode(BlockExplodeEvent e) { e.blockList().removeIf(b -> at(b) != null); }

    @EventHandler(ignoreCancelled = true)
    public void onPistonExtend(BlockPistonExtendEvent e) { if (e.getBlocks().stream().anyMatch(b -> at(b) != null)) e.setCancelled(true); }

    @EventHandler(ignoreCancelled = true)
    public void onPistonRetract(BlockPistonRetractEvent e) { if (e.getBlocks().stream().anyMatch(b -> at(b) != null)) e.setCancelled(true); }
}
