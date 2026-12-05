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
 * wall of gens doesn't flood the world with entities. Gens of one tier stack in one block (right-click your gen
 * with more of them, config.yml stack:): a stack of N drops N at a time onto one pile and counts as N gen slots.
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

    private final Holograms holograms;

    public Gens(GenRush plugin) { this.plugin = plugin; this.holograms = new Holograms(plugin, this); }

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
        holograms.restart();
    }

    /** Removes the gen labels (plugin disable). */
    public void stop() { holograms.clear(); }

    // ------------------------------------------------------------------ storage

    private void add(Gen g) {
        gens.put(g.key(), g);
        byOwner.computeIfAbsent(g.owner(), k -> new HashSet<>()).add(g.key());
    }

    Gen byKey(String key) { return gens.get(key); }

    java.util.Collection<Gen> all() { return gens.values(); }

    private void remove(Gen g) {
        gens.remove(g.key());
        piles.remove(g.key());
        holograms.remove(g.key());
        Set<String> own = byOwner.get(g.owner());
        if (own != null) { own.remove(g.key()); if (own.isEmpty()) byOwner.remove(g.owner()); }
        plugin.db().deleteGen(g);
    }

    private void update(Gen g) {
        gens.put(g.key(), g);
        plugin.db().saveGen(g);
        if (g.chunkLoaded()) holograms.show(g);
    }

    public Gen at(Block b) { return gens.get(Gen.key(b)); }

    /** Gens a player has placed, every gen in a stack counted. */
    public int placed(UUID id) {
        Set<String> s = byOwner.get(id);
        if (s == null) return 0;
        int n = 0;
        for (String k : s) { Gen g = gens.get(k); if (g != null) n += g.amount(); }
        return n;
    }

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

    /** One drop of a gen (a stack drops its amount at once). */
    private void drop(Gen g, Tier t, int maxPile) {
        UUID pileId = piles.get(g.key());
        Entity e = pileId == null ? null : Bukkit.getEntity(pileId);
        Location at = g.dropLocation();
        if (at == null) return;
        int add = Math.max(1, g.amount());
        // stack onto the last drop while it still lies on the gen; once it flows away (to a Collector Hopper) drop a new one
        if (e instanceof Item pile && pile.isValid() && Tiers.dropTier(pile.getItemStack()) == t.id()
                && pile.getWorld().equals(at.getWorld()) && pile.getLocation().distanceSquared(at) < 1) {
            ItemStack s = pile.getItemStack();
            int cap = Math.max(Math.min(maxPile, s.getMaxStackSize()), Math.min(add, s.getMaxStackSize()));
            if (s.getAmount() >= cap) return;   // pile full: stop until picked up
            s.setAmount(Math.min(cap, s.getAmount() + add));
            pile.setItemStack(s);
            return;
        }
        ItemStack d = plugin.tiers().drop(t);
        int per = d.getMaxStackSize();
        // a big stack drops in full item stacks (one entity per 64), the last one is the new pile
        for (int left = add; left > 0; left -= per) {
            ItemStack one = d.clone();
            one.setAmount(Math.min(per, left));
            Item item = at.getWorld().dropItem(at, one, it -> it.setVelocity(new org.bukkit.util.Vector()));
            item.setCanMobPickup(false);
            piles.put(g.key(), item.getUniqueId());
        }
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
        double cost = t.upgradeCost() * Math.max(1, g.amount());   // a stack upgrades every gen in it
        if (!plugin.eco().has(p, cost)) { if (!quiet) plugin.msg(p, "not-enough", Map.of("cost", Num.fmt(cost))); return false; }
        plugin.eco().withdrawPlayer(p, cost);
        Gen up = g.withTier(n.id());
        update(up);
        piles.remove(g.key());
        Block b = up.block();
        if (b != null) b.setType(n.block(), false);
        if (!quiet) {
            plugin.msg(p, "upgraded", Map.of("name", n.name(), "cost", Num.fmt(cost), "amount", String.valueOf(up.amount())));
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
        Gen g = new Gen(b.getWorld().getName(), b.getX(), b.getY(), b.getZ(), p.getUniqueId(), tier, 1);
        add(g);
        plugin.db().saveGen(g);
        holograms.show(g);
        plugin.msg(p, "placed", Map.of("name", t.name(), "placed", String.valueOf(placed(p.getUniqueId())), "slots", String.valueOf(slots(p))));
    }

    /** Gens are never mined: left-click picks them up (see onLeftClick). */
    @EventHandler(priority = EventPriority.LOW)
    public void onBreak(BlockBreakEvent e) {
        if (at(e.getBlock()) != null) e.setCancelled(true);
    }

    private final Map<UUID, Long> lastTake = new HashMap<>();

    /** Left-click your gen: take 1 gen off the stack. Sneak + left-click: take the whole stack. Owner or admin only. */
    @EventHandler(priority = EventPriority.LOW)
    public void onLeftClick(PlayerInteractEvent e) {
        if (e.getAction() != Action.LEFT_CLICK_BLOCK || e.getHand() != EquipmentSlot.HAND || e.getClickedBlock() == null) return;
        Gen g = at(e.getClickedBlock());
        if (g == null) return;
        e.setCancelled(true);
        Player p = e.getPlayer();
        long now = System.currentTimeMillis();
        Long last = lastTake.get(p.getUniqueId());
        if (last != null && now - last < 150) return;   // one click can fire twice
        lastTake.put(p.getUniqueId(), now);
        if (!g.owner().equals(p.getUniqueId()) && !p.hasPermission("genrush.admin")) { plugin.msg(p, "not-yours"); return; }
        if (p.isSneaking() || g.amount() <= 1) { pickUp(p, g); return; }
        Tier t = plugin.tiers().get(g.tier());
        if (t == null) return;
        Gen s = g.withAmount(g.amount() - 1);
        update(s);
        for (ItemStack rest : p.getInventory().addItem(plugin.tiers().genItem(t, 1)).values()) p.getWorld().dropItemNaturally(p.getLocation(), rest);
        plugin.msg(p, "took-one", Map.of("name", t.name(), "amount", String.valueOf(s.amount())));
        p.playSound(p.getLocation(), Sound.ENTITY_ITEM_PICKUP, 0.6f, 1.2f);
    }

    public void pickUp(Player p, Gen g) {
        Tier t = plugin.tiers().get(g.tier());
        remove(g);
        Block b = g.block();
        if (b != null) b.setType(Material.AIR, false);
        if (t == null) return;
        ItemStack one = plugin.tiers().genItem(t, 1);
        for (int left = Math.max(1, g.amount()); left > 0; left -= one.getMaxStackSize()) {
            ItemStack give = one.clone();
            give.setAmount(Math.min(one.getMaxStackSize(), left));
            for (ItemStack rest : p.getInventory().addItem(give).values()) p.getWorld().dropItemNaturally(p.getLocation(), rest);
        }
        plugin.msg(p, "picked-up", Map.of("name", t.name(), "amount", String.valueOf(g.amount())));
    }

    /** Sneak + right-click: upgrade. Right-click with gens of the same tier: stack them in. Empty hand: what it is. */
    @EventHandler(priority = EventPriority.HIGH)
    public void onInteract(PlayerInteractEvent e) {
        if (e.getAction() != Action.RIGHT_CLICK_BLOCK || e.getHand() != EquipmentSlot.HAND || e.getClickedBlock() == null) return;
        Gen g = at(e.getClickedBlock());
        if (g == null) return;
        Player p = e.getPlayer();
        ItemStack hand = p.getInventory().getItemInMainHand();
        if (!p.isSneaking() && Tiers.genTier(hand) >= 0) {
            e.setCancelled(true);   // no placing next to it
            stack(p, g, hand);
            return;
        }
        if (!p.isSneaking()) {
            Tier t = plugin.tiers().get(g.tier());
            if (hand.getType().isAir() && t != null)
                dev.slotmc.genrush.util.Text.actionBar(p, dev.slotmc.genrush.util.Text.replace(plugin.getConfig().getString("messages.stack-info", "&f{amount}x {name}"),
                        Map.of("amount", String.valueOf(g.amount()), "name", t.name())));
            return;
        }
        e.setCancelled(true);
        if (!g.owner().equals(p.getUniqueId())) { plugin.msg(p, "not-yours"); return; }
        upgrade(p, g, false);
    }

    /** Adds the gens in the player's hand to their gen (same tier), as far as stack.max and their free slots allow. */
    private void stack(Player p, Gen g, ItemStack hand) {
        if (!plugin.getConfig().getBoolean("stack.enabled", true)) return;
        if (!g.owner().equals(p.getUniqueId())) { plugin.msg(p, "not-yours"); return; }
        Tier t = plugin.tiers().get(g.tier());
        if (t == null) return;
        if (Tiers.genTier(hand) != g.tier()) { plugin.msg(p, "stack-same-tier", Map.of("name", t.name())); return; }
        int max = Math.max(1, plugin.getConfig().getInt("stack.max", 1000));
        if (g.amount() >= max) { plugin.msg(p, "stack-full", Map.of("max", String.valueOf(max))); return; }
        int free = slots(p) - placed(p.getUniqueId());
        if (free <= 0) { plugin.msg(p, "no-slots", Map.of("slots", String.valueOf(slots(p)))); return; }
        int add = Math.min(hand.getAmount(), Math.min(max - g.amount(), free));
        hand.setAmount(hand.getAmount() - add);
        p.getInventory().setItemInMainHand(hand.getAmount() <= 0 ? null : hand);
        Gen s = g.withAmount(g.amount() + add);
        update(s);
        plugin.msg(p, "stacked", Map.of("added", String.valueOf(add), "amount", String.valueOf(s.amount()), "name", t.name(),
                "placed", String.valueOf(placed(p.getUniqueId())), "slots", String.valueOf(slots(p))));
        p.playSound(p.getLocation(), Sound.BLOCK_STONE_PLACE, 0.8f, 1.2f);
    }

    /** Gen labels saved with a chunk (or left from before a restart) are removed when they load. */
    @EventHandler
    public void onEntitiesLoad(org.bukkit.event.world.EntitiesLoadEvent e) { holograms.cleanup(e.getEntities()); }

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
