package dev.slotmc.genrush.tool;

import com.google.gson.Gson;
import dev.slotmc.genrush.GenRush;
import dev.slotmc.genrush.util.Formula;
import dev.slotmc.genrush.util.Items;
import dev.slotmc.genrush.util.Num;
import dev.slotmc.genrush.util.Text;
import dev.slotmc.genrush.zone.Choice;
import dev.slotmc.genrush.zone.Zone;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Registry;
import org.bukkit.Sound;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitTask;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * The GenRush tool (tool.yml): one item that is a pickaxe (mine) or a hoe (farm), each with its own enchants bought
 * with Tokens. Breaking mine / farm spots gives tool XP (levels unlock enchants, prestige need levels), Tokens, and
 * the items go into the backpack (or are sold at once with /autosell). Progress lives in {@link ToolData}; the item is
 * only a display and can't be dropped, moved into containers or lost on death.
 */
public final class Tools implements Listener {
    public static final NamespacedKey TOOL_KEY = new NamespacedKey("genrush", "tool");
    public static final List<String> MODES = List.of("pickaxe", "hoe");

    private final GenRush plugin;
    private final Gson gson = new Gson();
    private final Map<UUID, ToolData> data = new HashMap<>();
    /** mode → enchants in menu order. */
    private final Map<String, Map<String, Enchant>> enchants = new LinkedHashMap<>();
    private YamlConfiguration cfg;
    private final List<BukkitTask> tasks = new ArrayList<>();

    public Tools(GenRush plugin) { this.plugin = plugin; }

    // ------------------------------------------------------------------ config + data

    public void load() {
        File f = new File(plugin.getDataFolder(), "tool.yml");
        if (!f.exists()) plugin.saveResource("tool.yml", false);
        cfg = YamlConfiguration.loadConfiguration(f);
        enchants.clear();
        for (String mode : MODES) {
            Map<String, Enchant> m = new LinkedHashMap<>();
            ConfigurationSection sec = cfg.getConfigurationSection("enchants." + mode);
            if (sec != null) for (String id : sec.getKeys(false)) {
                try { m.put(id, Enchant.load(mode, id, sec.getConfigurationSection(id))); }
                catch (Exception e) { plugin.getLogger().warning("tool.yml enchants." + mode + "." + id + ": " + e.getMessage()); }
            }
            enchants.put(mode, m);
        }
        for (Player p : Bukkit.getOnlinePlayers()) refresh(p);
    }

    public YamlConfiguration cfg() { return cfg; }

    public void loadAll() {
        for (Map.Entry<UUID, String> e : plugin.db().loadTools().entrySet()) {
            try { data.put(e.getKey(), gson.fromJson(e.getValue(), ToolData.class)); }
            catch (Exception ex) { plugin.getLogger().warning("Bad tool data for " + e.getKey() + ": " + ex.getMessage()); }
        }
    }

    public ToolData data(UUID id) {
        return data.computeIfAbsent(id, k -> {
            ToolData d = new ToolData();
            for (Map<String, Enchant> m : enchants.values())
                for (Enchant en : m.values()) if (en.startLevel() > 0) d.enchants.put(en.key(), en.startLevel());
            d.dirty = true;
            return d;
        });
    }

    public ToolData data(Player p) { return data(p.getUniqueId()); }

    public void save(UUID id) {
        ToolData d = data.get(id);
        if (d == null) return;
        d.dirty = false;
        plugin.db().saveTool(id, gson.toJson(d));
    }

    public void saveDirty() {
        for (Map.Entry<UUID, ToolData> e : data.entrySet()) if (e.getValue().dirty) save(e.getKey());
    }

    public Map<String, Enchant> enchants(String mode) { return enchants.getOrDefault(mode, Map.of()); }

    public Enchant enchant(String mode, String id) { return enchants(mode).get(id); }

    public void start() {
        tasks.forEach(BukkitTask::cancel);
        tasks.clear();
        tasks.add(Bukkit.getScheduler().runTaskTimer(plugin, this::effects, 20, 20));
        tasks.add(Bukkit.getScheduler().runTaskTimer(plugin, this::saveDirty, 600, 600));
        long lore = Math.max(1, cfg.getLong("item.lore-update-seconds", 10)) * 20;
        tasks.add(Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            for (Player p : Bukkit.getOnlinePlayers()) {
                ToolData d = data.get(p.getUniqueId());
                if (d != null && d.loreDirty) refresh(p);
            }
        }, lore, lore));
    }

    // ------------------------------------------------------------------ levels, xp, tokens

    public int maxLevel() { return cfg.getInt("levels.max", 500); }

    public double xpNeeded(int level) {
        return Math.max(1, Formula.eval(cfg.getString("levels.xp-formula", "100 * 1.12^({level} - 1)"), "level", (double) level));
    }

    public int level(UUID id) { return data(id).level; }

    public void addXp(Player p, ToolData d, double xp) {
        if (d.level >= maxLevel()) return;
        d.xp += xp;
        d.dirty = true;
        d.loreDirty = true;
        int before = d.level;
        while (d.level < maxLevel() && d.xp >= xpNeeded(d.level)) {
            d.xp -= xpNeeded(d.level);
            d.level++;
        }
        if (d.level >= maxLevel()) d.xp = 0;
        if (d.level != before) {
            msg(p, "level-up", Map.of("level", String.valueOf(d.level)));
            p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.6f, 1.3f);
            refresh(p);
        }
    }

    public void addTokens(ToolData d, double n) {
        d.tokens += n;
        d.dirty = true;
    }

    // ------------------------------------------------------------------ the item

    public static boolean isTool(ItemStack item) {
        return item != null && item.hasItemMeta() && item.getItemMeta().getPersistentDataContainer().has(TOOL_KEY, PersistentDataType.BYTE);
    }

    public Map<String, String> ph(Player p) {
        ToolData d = data(p);
        double need = xpNeeded(d.level);
        boolean max = d.level >= maxLevel();
        Map<String, String> ph = new HashMap<>();
        ph.put("player", p.getName());
        ph.put("level", String.valueOf(d.level));
        ph.put("max_level", String.valueOf(maxLevel()));
        ph.put("xp", Num.fmt(d.xp));
        ph.put("xp_needed", max ? "-" : Num.fmt(need));
        double pct = max ? 100 : Math.min(100, d.xp * 100 / need);
        ph.put("xp_percent", Num.dec(pct));
        ph.put("xp_bar", Num.bar(pct / 100, cfg.getInt("xp-bar.length", 20), cfg.getString("xp-bar.done", "&a"),
                cfg.getString("xp-bar.todo", "&7"), cfg.getString("xp-bar.char", "|")));
        ph.put("tokens", Num.fmt(d.tokens));
        ph.put("mode", modeName(d.mode));
        ph.put("other_mode", modeName(d.mode.equals("hoe") ? "pickaxe" : "hoe"));
        ph.put("autosell", d.autosell ? cfg.getString("words.on", "&aOn") : cfg.getString("words.off", "&cOff"));
        ph.put("stored", Num.commas(d.stored()));
        ph.put("capacity", Num.commas(capacity(d)));
        return ph;
    }

    public String modeName(String mode) { return cfg.getString("modes." + mode + ".name", Text.capitalize(mode)); }

    public ItemStack item(Player p) {
        ToolData d = data(p);
        Map<String, String> ph = ph(p);
        Material mat = Items.material(cfg.getString("modes." + d.mode + ".material"), d.mode.equals("hoe") ? Material.DIAMOND_HOE : Material.DIAMOND_PICKAXE);
        ItemStack item = new ItemStack(mat);
        ItemMeta meta = item.getItemMeta();
        meta.itemName(Text.item(Text.replace(cfg.getString("item.name", "{player}'s {mode}"), ph)));
        List<String> lore = new ArrayList<>();
        for (String line : cfg.getStringList("item.lore")) {
            if (!line.contains("{enchants}")) { lore.add(Text.replace(line, ph)); continue; }
            int before = lore.size();
            for (Enchant en : enchants(d.mode).values()) {
                int lvl = d.enchant(d.mode, en.id());
                if (lvl > 0) lore.add(Text.replace(cfg.getString("item.enchant-line", "  {enchant} &f{level}"),
                        Map.of("enchant", en.name(), "level", String.valueOf(lvl))));
            }
            if (lore.size() == before) lore.add(cfg.getString("item.no-enchants", "  &7None yet"));
        }
        meta.lore(Items.lore(lore));
        meta.setUnbreakable(true);
        meta.addItemFlags(ItemFlag.values());
        if (cfg.getBoolean("item.glow", true)) meta.setEnchantmentGlintOverride(true);
        Items.apply(meta, cfg.getConfigurationSection("modes." + d.mode), ph);
        meta.getPersistentDataContainer().set(TOOL_KEY, PersistentDataType.BYTE, (byte) 1);
        item.setItemMeta(meta);
        return item;
    }

    /** Removes every tool item and puts a fresh one in its slot (the item there moves elsewhere). */
    public void give(Player p) {
        PlayerInventory inv = p.getInventory();
        for (int i = 0; i < inv.getSize(); i++) if (isTool(inv.getItem(i))) inv.setItem(i, null);
        if (isTool(p.getItemOnCursor())) p.setItemOnCursor(null);
        int slot = Math.max(0, Math.min(8, cfg.getInt("slot", 0)));
        ItemStack there = inv.getItem(slot);
        inv.setItem(slot, item(p));
        if (there != null && !there.getType().isAir())
            for (ItemStack left : inv.addItem(there).values()) p.getWorld().dropItemNaturally(p.getLocation(), left);
        data(p).loreDirty = false;
    }

    /** Redraws the tool item (lore, mode) wherever it is in the inventory. */
    public void refresh(Player p) {
        PlayerInventory inv = p.getInventory();
        ItemStack fresh = null;
        for (int i = 0; i < inv.getSize(); i++) {
            if (!isTool(inv.getItem(i))) continue;
            if (fresh == null) fresh = item(p);
            inv.setItem(i, fresh);
        }
        ToolData d = data.get(p.getUniqueId());
        if (d != null) d.loreDirty = false;
    }

    public void switchMode(Player p, String mode) {
        ToolData d = data(p);
        if (mode == null) mode = d.mode.equals("hoe") ? "pickaxe" : "hoe";
        if (d.mode.equals(mode)) return;
        d.mode = mode;
        d.dirty = true;
        refresh(p);
        plugin.zones().modeChanged(p, mode);
        p.playSound(p.getLocation(), Sound.ITEM_ARMOR_EQUIP_DIAMOND, 0.7f, 1.2f);
    }

    // ------------------------------------------------------------------ backpack

    public long capacity(ToolData d) {
        return cfg.getLong("backpack.base", 5000) + (long) d.upgrades * cfg.getLong("backpack.per-upgrade", 2500);
    }

    public double upgradeCost(ToolData d) {
        return Formula.eval(cfg.getString("backpack.upgrade-cost-formula", "1000 * 1.4^{upgrades}"), "upgrades", (double) d.upgrades);
    }

    public boolean autosell(Player p, ToolData d) { return d.autosell && p.hasPermission("genrush.autosell"); }

    /**
     * Puts up to {@code amount} of a choice's item in the backpack (or sells them with autosell).
     * Returns how many were taken (0 = full).
     */
    public long store(Player p, ToolData d, Choice c, long amount) {
        if (amount <= 0) return 0;
        if (autosell(p, d)) {
            plugin.eco().depositPlayer(p, c.value() * amount * plugin.gens().sellMultiplier(p));
            return amount;
        }
        long space = capacity(d) - d.stored();
        long n = Math.min(space, amount);
        if (n <= 0) return 0;
        d.backpack.merge(c.key(), n, Long::sum);
        d.dirty = true;
        return n;
    }

    /** Empties the backpack: {items, money before the sell multiplier}. */
    public double[] takeBackpack(Player p) {
        ToolData d = data(p);
        double items = 0, money = 0;
        for (Map.Entry<String, Long> e : d.backpack.entrySet()) {
            Choice c = plugin.zones().choice(e.getKey());
            if (c == null) continue;
            items += e.getValue();
            money += c.value() * e.getValue();
        }
        d.backpack.clear();
        d.dirty = true;
        return new double[]{items, money};
    }

    public double backpackWorth(Player p) {
        double money = 0;
        for (Map.Entry<String, Long> e : data(p).backpack.entrySet()) {
            Choice c = plugin.zones().choice(e.getKey());
            if (c != null) money += c.value() * e.getValue();
        }
        return money * plugin.gens().sellMultiplier(p);
    }

    public void upgradeBackpack(Player p) {
        ToolData d = data(p);
        if (d.upgrades >= cfg.getInt("backpack.max-upgrades", 50)) { msg(p, "backpack-max", Map.of()); return; }
        double cost = upgradeCost(d);
        if (d.tokens < cost) { msg(p, "not-enough-tokens", Map.of("cost", Num.fmt(cost))); return; }
        d.tokens -= cost;
        d.upgrades++;
        d.dirty = true;
        msg(p, "backpack-upgraded", Map.of("capacity", Num.commas(capacity(d)), "cost", Num.fmt(cost)));
    }

    public void toggleAutosell(Player p) {
        if (!p.hasPermission("genrush.autosell")) { msg(p, "autosell-no-permission", Map.of()); return; }
        ToolData d = data(p);
        d.autosell = !d.autosell;
        d.dirty = true;
        msg(p, d.autosell ? "autosell-on" : "autosell-off", Map.of());
    }

    // ------------------------------------------------------------------ mining

    private static boolean roll(double percent) { return ThreadLocalRandom.current().nextDouble(100) < percent; }

    /**
     * The player hit a standing spot with everything checked but the tool. Returns false if it doesn't break
     * (not holding the tool, backpack full).
     */
    public boolean mine(Player p, Zone z, int index, Choice c) {
        if (!isTool(p.getInventory().getItemInMainHand())) {
            Text.actionBar(p, cfg.getString("messages.need-tool", "&cHold your tool to break this."));
            return false;
        }
        ToolData d = data(p);
        String mode = z.type == Zone.Type.FARM ? "hoe" : "pickaxe";
        if (!d.mode.equals(mode)) switchMode(p, mode);   // hitting the farm with the pickaxe makes it the hoe
        Map<String, Enchant> en = enchants(mode);

        double fortune = 1, faster = 0, tokenBoost = 0;
        for (Enchant e : en.values()) {
            int lvl = d.enchant(mode, e.id());
            if (lvl <= 0) continue;
            switch (e.type()) {
                case "fortune" -> fortune += e.amount(lvl);
                case "regrowth" -> faster += e.amount(lvl) / 100;
                case "token_boost" -> tokenBoost += e.amount(lvl) / 100;
                default -> { }
            }
        }
        faster = Math.min(0.9, faster);
        long perBlock = Math.max(1, Math.round(c.item().getAmount() * fortune));
        long got = store(p, d, c, perBlock);
        if (got <= 0) {
            Text.actionBar(p, cfg.getString("messages.backpack-full", "&cYour backpack is full! &f/sell"));
            return false;
        }
        plugin.zones().breakSpots(p, z, List.of(index), faster);
        plugin.zones().breakEffect(p, z, index, c);
        double xpPer = cfg.getDouble("per-block.xp", 1), tokensPer = cfg.getDouble("per-block.tokens", 1);
        double areaWeight = cfg.getDouble("per-block.area-weight", 0.25);
        double xp = xpPer, tokens = tokensPer;
        long areaBlocks = 0;

        for (Enchant e : en.values()) {
            int lvl = d.enchant(mode, e.id());
            if (lvl <= 0) continue;
            switch (e.type()) {
                case "token_finder" -> {
                    if (!roll(e.chance(lvl))) continue;
                    double n = e.amount(lvl);
                    tokens += n;
                    proc(p, e, Map.of("amount", Num.fmt(n)));
                }
                case "merchant" -> {
                    if (!roll(e.chance(lvl))) continue;
                    double money = c.value() * c.item().getAmount() * e.amount(lvl) * plugin.gens().sellMultiplier(p);
                    plugin.eco().depositPlayer(p, money);
                    proc(p, e, Map.of("amount", Num.fmt(money)));
                }
                case "wisdom" -> {
                    if (!roll(e.chance(lvl))) continue;
                    double n = e.amount(lvl);
                    xp += n;
                    proc(p, e, Map.of("amount", Num.fmt(n)));
                }
                case "area" -> {
                    if (!roll(e.chance(lvl))) continue;
                    List<Integer> spots = plugin.zones().shape(p, z, index, e.shape(), e.radius(lvl));
                    if (!autosell(p, d)) {
                        long fit = (capacity(d) - d.stored()) / perBlock;
                        if (fit < spots.size()) spots = spots.subList(0, (int) Math.max(0, fit));
                    }
                    if (spots.isEmpty()) continue;
                    store(p, d, c, perBlock * spots.size());
                    plugin.zones().breakSpots(p, z, spots, faster);
                    areaBlocks += spots.size();
                    var center = plugin.zones().center(p, z, index);
                    p.spawnParticle(Particle.EXPLOSION, center, 2, 0.5, 0.5, 0.5, 0);
                    p.playSound(center, Sound.ENTITY_GENERIC_EXPLODE, 0.4f, 1.4f);
                    proc(p, e, Map.of("amount", Num.commas(spots.size())));
                }
                case "experience" -> {
                    if (!roll(e.chance(lvl))) continue;
                    double n = e.amount(lvl);
                    plugin.levels().addXp(p, d, n);
                    proc(p, e, Map.of("amount", Num.fmt(n)));
                }
                case "key_finder" -> {
                    if (!roll(e.chance(lvl))) continue;
                    long n = Math.max(1, Math.round(e.amount(lvl)));
                    giveKeys(p, d, e, n);
                }
                case "cashout" -> {
                    if (!roll(e.chance(lvl)) || d.stored() == 0) continue;
                    double money = takeBackpack(p)[1] * plugin.gens().sellMultiplier(p);
                    plugin.eco().depositPlayer(p, money);
                    p.playSound(p.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.7f, 0.8f);
                    proc(p, e, Map.of("amount", Num.fmt(money)));
                }
                default -> { }
            }
        }
        xp += areaBlocks * xpPer * areaWeight;
        tokens += areaBlocks * tokensPer * areaWeight;
        tokens *= 1 + tokenBoost;
        addTokens(d, tokens);
        addXp(p, d, xp);
        plugin.levels().mined(p, d, 1, areaBlocks);
        String bar = cfg.getString("messages.broke", "");
        if (bar != null && !bar.isEmpty())
            Text.actionBar(p, Text.replace(bar, Map.of("name", c.name(), "amount", Num.commas(got),
                    "stored", Num.commas(d.stored()), "capacity", Num.commas(capacity(d)), "tokens", Num.fmt(d.tokens))));
        return true;
    }

    // ------------------------------------------------------------------ keys

    public String keyName(String key) { return cfg.getString("keys." + key + ".name", Text.capitalize(key) + " Key"); }

    /** A Key Finder proc: the enchant's commands if it has any (real keys), else stored on the player (/keys). */
    private void giveKeys(Player p, ToolData d, Enchant e, long n) {
        Map<String, String> ph = Map.of("player", p.getName(), "amount", String.valueOf(n), "key", e.key(), "key_name", keyName(e.key()));
        if (!e.commands().isEmpty()) {
            for (String c : e.commands()) Bukkit.dispatchCommand(Bukkit.getConsoleSender(), Text.replace(c, ph));
        } else {
            d.keys.merge(e.key(), n, Long::sum);
            d.dirty = true;
        }
        p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_CHIME, 0.8f, 1.6f);
        proc(p, e, ph);
    }

    /** /keys: every key type in tool.yml and how many the player has. */
    public void showKeys(org.bukkit.command.CommandSender to, ToolData d, String player) {
        msg(to, "keys-header", Map.of("player", player));
        ConfigurationSection keys = cfg.getConfigurationSection("keys");
        if (keys == null) return;
        for (String k : keys.getKeys(false))
            msg(to, "keys-line", Map.of("key_name", keyName(k), "amount", Num.commas(d.keys.getOrDefault(k, 0L))));
    }

    private void proc(Player p, Enchant e, Map<String, String> ph) {
        if (e.message() == null || e.message().isEmpty()) return;
        Map<String, String> all = new HashMap<>(ph);
        all.put("enchant", e.name());
        Text.send(p, Text.replace(e.message(), all));
    }

    // ------------------------------------------------------------------ buying enchants

    /** Buys up to {@code times} levels (as many as the tokens allow). */
    public void buy(Player p, Enchant e, int times) {
        ToolData d = data(p);
        if (d.level < e.unlockLevel()) { msg(p, "enchant-locked", Map.of("enchant", e.name(), "level", String.valueOf(e.unlockLevel()))); return; }
        int lvl = d.enchant(e.mode(), e.id()), bought = 0;
        double spent = 0;
        while (bought < times && lvl < e.maxLevel()) {
            double cost = e.cost(lvl);
            if (d.tokens < cost) break;
            d.tokens -= cost;
            spent += cost;
            lvl++;
            bought++;
        }
        if (bought == 0) {
            if (lvl >= e.maxLevel()) msg(p, "enchant-max", Map.of("enchant", e.name()));
            else msg(p, "not-enough-tokens", Map.of("cost", Num.fmt(e.cost(lvl))));
            return;
        }
        d.enchants.put(e.key(), lvl);
        d.dirty = true;
        msg(p, "enchant-bought", Map.of("enchant", e.name(), "level", String.valueOf(lvl), "amount", String.valueOf(bought), "cost", Num.fmt(spent)));
        p.playSound(p.getLocation(), Sound.BLOCK_ENCHANTMENT_TABLE_USE, 0.6f, 1.4f);
        refresh(p);
    }

    // ------------------------------------------------------------------ effects

    private void effects() {
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (!isTool(p.getInventory().getItemInMainHand())) continue;
            ToolData d = data(p);
            for (Enchant e : enchants(d.mode).values()) {
                int lvl = d.enchant(d.mode, e.id());
                if (lvl <= 0 || !e.type().equals("effect")) continue;
                PotionEffectType type = Registry.EFFECT.get(NamespacedKey.minecraft(e.effect().toLowerCase()));
                if (type == null) continue;
                int duration = type.equals(PotionEffectType.NIGHT_VISION) ? 400 : 60;   // night vision flickers below 10 s
                p.addPotionEffect(new PotionEffect(type, duration, e.amplifier(lvl), true, false, false));
            }
        }
    }

    // ------------------------------------------------------------------ messages

    public void msg(org.bukkit.command.CommandSender to, String key, Map<String, String> ph) {
        String m = cfg.getString("messages." + key);
        if (m == null || m.isEmpty()) return;
        Text.send(to, Text.replace(plugin.getConfig().getString("messages.prefix", "") + m, ph));
    }

    // ------------------------------------------------------------------ keeping the item

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent e) {
        if (cfg.getBoolean("give-on-join", true)) give(e.getPlayer());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) { save(e.getPlayer().getUniqueId()); }

    @EventHandler
    public void onDeath(PlayerDeathEvent e) { e.getDrops().removeIf(Tools::isTool); }

    @EventHandler
    public void onRespawn(PlayerRespawnEvent e) {
        Player p = e.getPlayer();
        Bukkit.getScheduler().runTask(plugin, () -> { if (p.isOnline()) give(p); });
    }

    @EventHandler(ignoreCancelled = true)
    public void onDrop(PlayerDropItemEvent e) {
        if (isTool(e.getItemDrop().getItemStack())) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onSwap(PlayerSwapHandItemsEvent e) {
        if (isTool(e.getMainHandItem()) || isTool(e.getOffHandItem())) e.setCancelled(true);
    }

    /** The tool stays in the player's own inventory: no chests, no offhand. */
    @EventHandler(ignoreCancelled = true)
    public void onClick(InventoryClickEvent e) {
        boolean own = e.getView().getTopInventory().getType() == InventoryType.CRAFTING;
        ItemStack hotbar = e.getClick() == ClickType.NUMBER_KEY ? e.getWhoClicked().getInventory().getItem(e.getHotbarButton()) : null;
        boolean tool = isTool(e.getCurrentItem()) || isTool(e.getCursor()) || isTool(hotbar);
        if (!tool) return;
        if (!own || e.getClick() == ClickType.SWAP_OFFHAND || e.getSlot() == 40 || e.getClick() == ClickType.DROP || e.getClick() == ClickType.CONTROL_DROP)
            e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onDrag(InventoryDragEvent e) {
        if (isTool(e.getOldCursor()) && e.getView().getTopInventory().getType() != InventoryType.CRAFTING) e.setCancelled(true);
    }

    /** Right-click with the tool: its menu. */
    @EventHandler(priority = EventPriority.LOW)
    public void onUse(PlayerInteractEvent e) {
        if (e.getHand() != EquipmentSlot.HAND || !isTool(e.getItem())) return;
        if (e.getAction() != Action.RIGHT_CLICK_AIR && e.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        e.setCancelled(true);
        plugin.toolMenus().open(e.getPlayer());
    }
}
