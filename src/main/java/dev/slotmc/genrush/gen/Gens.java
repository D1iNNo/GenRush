package dev.slotmc.genrush.gen;

import dev.slotmc.genrush.GenRush;
import dev.slotmc.genrush.gen.Tiers.Tier;
import dev.slotmc.genrush.util.Formula;
import dev.slotmc.genrush.util.Num;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.block.Block;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Item;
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
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Placed generators: placing, picking up and upgrading them, the drop task, gen slots and selling drops.
 * A gen drops onto its own pile (one item entity per gen that grows up to config.yml max-pile), so a
 * wall of gens doesn't flood the world with entities.
 */
public final class Gens implements Listener {
    private final GenRush plugin;
    private final Map<String, Gen> gens = new HashMap<>();
    private final Map<UUID, Set<String>> byOwner = new HashMap<>();
    /** Slots each player bought. */
    private final Map<UUID, Integer> bought = new HashMap<>();
    /** The item entity each gen is currently piling its drops onto. */
    private final Map<String, UUID> piles = new HashMap<>();
    private BukkitTask task;

    public Gens(GenRush plugin) { this.plugin = plugin; }

    public void loadAll() {
        for (Gen g : plugin.db().loadGens()) add(g);
        bought.putAll(plugin.db().loadSlots());
        plugin.getLogger().info("Loaded " + gens.size() + " gens.");
    }

    public void start() { restart(); }

    /** (Re)starts the drop task with the current interval. */
    public void restart() {
        if (task != null) task.cancel();
        long every = Math.max(1, plugin.getConfig().getLong("drop-interval-ticks", 100));
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, every, every);
    }

    // ------------------------------------------------------------------ storage

    private void add(Gen g) {
        gens.put(g.key(), g);
        byOwner.computeIfAbsent(g.owner(), k -> new HashSet<>()).add(g.key());
    }

    private void remove(Gen g) {
        gens.remove(g.key());
        piles.remove(g.key());
        Set<String> own = byOwner.get(g.owner());
        if (own != null) { own.remove(g.key()); if (own.isEmpty()) byOwner.remove(g.owner()); }
        plugin.db().deleteGen(g);
    }

    private void update(Gen g) {
        gens.put(g.key(), g);
        plugin.db().saveGen(g);
    }

    public Gen at(Block b) { return gens.get(Gen.key(b)); }

    public int placed(UUID id) { Set<String> s = byOwner.get(id); return s == null ? 0 : s.size(); }

    public List<Gen> of(UUID id) {
        List<Gen> out = new ArrayList<>();
        for (String k : byOwner.getOrDefault(id, Set.of())) { Gen g = gens.get(k); if (g != null) out.add(g); }
        return out;
    }

    // ------------------------------------------------------------------ slots

    public int bought(UUID id) { return bought.getOrDefault(id, 0); }

    /** Gens this player may place: base + the best permission bonus + bought slots. */
    public int slots(Player p) {
        ConfigurationSection s = plugin.getConfig().getConfigurationSection("slots");
        int base = s == null ? 25 : s.getInt("base", 25), bonus = 0;
        ConfigurationSection perms = s == null ? null : s.getConfigurationSection("permissions");
        if (perms != null) for (String k : perms.getKeys(false))
            if (p.hasPermission("genrush.slots." + k)) bonus = Math.max(bonus, perms.getInt(k));
        return base + bonus + bought(p.getUniqueId());
    }

    public int maxBought() { return plugin.getConfig().getInt("slots.max-bought", 100); }

    public int slotStep() { return Math.max(1, plugin.getConfig().getInt("slots.step", 5)); }

    /** Price of the next {@link #slotStep()} slots. */
    public double slotCost(UUID id) {
        return Formula.eval(plugin.getConfig().getString("slots.cost-formula", "25000 * 1.5^{times}"),
                "times", (double) (bought(id) / slotStep()), "bought", (double) bought(id));
    }

    public void buySlots(Player p) {
        UUID id = p.getUniqueId();
        if (bought(id) >= maxBought()) { plugin.msg(p, "slots-max"); return; }
        double cost = slotCost(id);
        if (!plugin.eco().has(p, cost)) { plugin.msg(p, "not-enough", Map.of("cost", Num.fmt(cost))); return; }
        plugin.eco().withdrawPlayer(p, cost);
        int now = Math.min(maxBought(), bought(id) + slotStep());
        bought.put(id, now);
        plugin.db().saveSlots(id, now);
        plugin.msg(p, "slots-bought", Map.of("amount", String.valueOf(slotStep()), "cost", Num.fmt(cost), "slots", String.valueOf(slots(p))));
    }

    public void setBought(UUID id, int amount) {
        bought.put(id, Math.max(0, amount));
        plugin.db().saveSlots(id, Math.max(0, amount));
    }

    // ------------------------------------------------------------------ drops

    private void tick() {
        int maxPile = Math.max(1, plugin.getConfig().getInt("max-pile", 64));
        for (Player p : Bukkit.getOnlinePlayers()) {
            Set<String> own = byOwner.get(p.getUniqueId());
            if (own == null) continue;
            for (String k : own) {
                Gen g = gens.get(k);
                if (g == null || !g.chunkLoaded()) continue;
                Tier t = plugin.tiers().get(g.tier());
                if (t == null) continue;
                drop(g, t, maxPile);
            }
        }
    }

    private void drop(Gen g, Tier t, int maxPile) {
        UUID pileId = piles.get(g.key());
        Entity e = pileId == null ? null : Bukkit.getEntity(pileId);
        Location at = g.dropLocation();
        if (at == null) return;
        // stack onto the last drop while it still lies on the gen; once it flows away (to a Collector Hopper) drop a new one
        if (e instanceof Item pile && pile.isValid() && Tiers.dropTier(pile.getItemStack()) == t.id()
                && pile.getWorld().equals(at.getWorld()) && pile.getLocation().distanceSquared(at) < 1) {
            ItemStack s = pile.getItemStack();
            if (s.getAmount() >= Math.min(maxPile, s.getMaxStackSize())) return;   // pile full: stop until picked up
            s.setAmount(s.getAmount() + 1);
            pile.setItemStack(s);
            return;
        }
        Item item = at.getWorld().dropItem(at, plugin.tiers().drop(t), it -> it.setVelocity(new org.bukkit.util.Vector()));
        item.setCanMobPickup(false);
        piles.put(g.key(), item.getUniqueId());
    }

    /**
     * Sells the backpack, every Collector Hopper of the player and every gen drop and mine / farm item in the inventory.
     * Returns the money paid (0 if there was nothing).
     */
    public double sell(Player p) {
        double[] pack = plugin.tools().takeBackpack(p), col = plugin.collector().takeAll(p.getUniqueId());
        double total = pack[1] + col[1];
        long count = (long) pack[0] + (long) col[0];
        ItemStack[] inv = p.getInventory().getStorageContents();
        for (int i = 0; i < inv.length; i++) {
            double each;
            int tier = Tiers.dropTier(inv[i]);
            if (tier >= 0) {
                Tier t = plugin.tiers().get(tier);
                if (t == null) continue;
                each = t.value();
            } else {
                each = plugin.zones().value(inv[i]);
                if (each < 0) continue;
            }
            total += each * inv[i].getAmount();
            count += inv[i].getAmount();
            inv[i] = null;
        }
        if (count == 0) { plugin.msg(p, "sell-nothing"); return 0; }
        p.getInventory().setStorageContents(inv);
        double mult = sellMultiplier(p);
        total *= mult;
        plugin.eco().depositPlayer(p, total);
        plugin.msg(p, "sold", Map.of("amount", Num.commas(count), "money", Num.fmt(total), "multiplier", Num.dec(mult)));
        return total;
    }

    /** 1 + the best config.yml sell-multipliers bonus the player has a permission for + the prestige bonus. */
    public double sellMultiplier(Player p) {
        ConfigurationSection s = plugin.getConfig().getConfigurationSection("sell-multipliers");
        double best = 0;
        if (s != null) for (String k : s.getKeys(false)) if (p.hasPermission("genrush.sell." + k)) best = Math.max(best, s.getDouble(k));
        return 1 + best + plugin.profiles().sellBonus(p.getUniqueId());
    }

    // ------------------------------------------------------------------ upgrades

    /** Upgrades one gen one tier. Returns false (with a message) if it can't. */
    public boolean upgrade(Player p, Gen g, boolean quiet) {
        Tier t = plugin.tiers().get(g.tier()), n = t == null ? null : plugin.tiers().next(g.tier());
        if (n == null) { if (!quiet) plugin.msg(p, "max-tier"); return false; }
        double cost = t.upgradeCost();
        if (!plugin.eco().has(p, cost)) { if (!quiet) plugin.msg(p, "not-enough", Map.of("cost", Num.fmt(cost))); return false; }
        plugin.eco().withdrawPlayer(p, cost);
        Gen up = g.withTier(n.id());
        update(up);
        piles.remove(g.key());
        Block b = up.block();
        if (b != null) b.setType(n.block(), false);
        if (!quiet) {
            plugin.msg(p, "upgraded", Map.of("name", n.name(), "cost", Num.fmt(cost)));
            p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.6f, 1.6f);
        }
        return true;
    }

    /** Upgrades the player's gens, lowest tier first, until the money runs out. */
    public void upgradeAll(Player p) {
        int done = 0;
        double spent = 0, before = plugin.eco().getBalance(p);
        for (int round = 0; round < plugin.tiers().count(); round++) {
            List<Gen> list = of(p.getUniqueId());
            list.sort(Comparator.comparingInt(Gen::tier));
            boolean any = false;
            for (Gen g : list) {
                if (upgrade(p, gens.get(g.key()), true)) { done++; any = true; }
            }
            if (!any) break;
        }
        spent = before - plugin.eco().getBalance(p);
        if (done == 0) { plugin.msg(p, "upgrade-all-none"); return; }
        plugin.msg(p, "upgraded-all", Map.of("amount", String.valueOf(done), "cost", Num.fmt(spent)));
        p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.6f, 1.6f);
    }

    // ------------------------------------------------------------------ events

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent e) {
        int tier = Tiers.genTier(e.getItemInHand());
        if (tier < 0) return;
        Player p = e.getPlayer();
        Tier t = plugin.tiers().get(tier);
        List<String> worlds = plugin.getConfig().getStringList("worlds");
        if (t == null || (!worlds.isEmpty() && !worlds.contains(e.getBlock().getWorld().getName()))) {
            e.setCancelled(true);
            plugin.msg(p, "wrong-world");
            return;
        }
        if (placed(p.getUniqueId()) >= slots(p)) {
            e.setCancelled(true);
            plugin.msg(p, "no-slots", Map.of("slots", String.valueOf(slots(p))));
            return;
        }
        Block b = e.getBlock();
        Gen g = new Gen(b.getWorld().getName(), b.getX(), b.getY(), b.getZ(), p.getUniqueId(), tier);
        add(g);
        plugin.db().saveGen(g);
        plugin.msg(p, "placed", Map.of("name", t.name(), "placed", String.valueOf(placed(p.getUniqueId())), "slots", String.valueOf(slots(p))));
    }

    /** Only the owner (or an admin) can pick a gen up; it goes back to their inventory as an item. */
    @EventHandler(priority = EventPriority.LOW)
    public void onBreak(BlockBreakEvent e) {
        Gen g = at(e.getBlock());
        if (g == null) return;
        e.setCancelled(true);
        Player p = e.getPlayer();
        if (!g.owner().equals(p.getUniqueId()) && !p.hasPermission("genrush.admin")) { plugin.msg(p, "not-yours"); return; }
        pickUp(p, g);
    }

    public void pickUp(Player p, Gen g) {
        Tier t = plugin.tiers().get(g.tier());
        remove(g);
        Block b = g.block();
        if (b != null) b.setType(Material.AIR, false);
        if (t == null) return;
        for (ItemStack left : p.getInventory().addItem(plugin.tiers().genItem(t, 1)).values())
            p.getWorld().dropItemNaturally(p.getLocation(), left);
        plugin.msg(p, "picked-up", Map.of("name", t.name()));
    }

    /** Sneak + right-click: upgrade. */
    @EventHandler(priority = EventPriority.HIGH)
    public void onInteract(PlayerInteractEvent e) {
        if (e.getAction() != Action.RIGHT_CLICK_BLOCK || e.getHand() != EquipmentSlot.HAND || e.getClickedBlock() == null) return;
        Gen g = at(e.getClickedBlock());
        if (g == null) return;
        Player p = e.getPlayer();
        if (!p.isSneaking()) return;
        e.setCancelled(true);
        if (!g.owner().equals(p.getUniqueId())) { plugin.msg(p, "not-yours"); return; }
        upgrade(p, g, false);
    }

    @EventHandler(ignoreCancelled = true)
    public void onEntityExplode(EntityExplodeEvent e) { e.blockList().removeIf(b -> at(b) != null); }

    @EventHandler(ignoreCancelled = true)
    public void onBlockExplode(BlockExplodeEvent e) { e.blockList().removeIf(b -> at(b) != null); }

    @EventHandler(ignoreCancelled = true)
    public void onPistonExtend(BlockPistonExtendEvent e) { if (e.getBlocks().stream().anyMatch(b -> at(b) != null)) e.setCancelled(true); }

    @EventHandler(ignoreCancelled = true)
    public void onPistonRetract(BlockPistonRetractEvent e) { if (e.getBlocks().stream().anyMatch(b -> at(b) != null)) e.setCancelled(true); }

    @EventHandler(ignoreCancelled = true)
    public void onEntityChange(EntityChangeBlockEvent e) { if (at(e.getBlock()) != null) e.setCancelled(true); }
}
