package dev.slotmc.genrush.zone;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.util.Vector3i;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerBlockChange;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerMultiBlockChange;
import dev.slotmc.genrush.GenRush;
import dev.slotmc.genrush.util.Items;
import dev.slotmc.genrush.util.Menu;
import dev.slotmc.genrush.util.Num;
import dev.slotmc.genrush.util.Text;
import io.github.retrooper.packetevents.util.SpigotConversionUtil;
import io.papermc.paper.event.packet.PlayerChunkLoadEvent;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.Ageable;
import org.bukkit.block.data.BlockData;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockFadeEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.block.MoistureChangeEvent;
import org.bukkit.event.entity.EntityInteractEvent;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.BoundingBox;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.StringJoiner;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;

/**
 * The mine and farm areas (zones.yml). Every player sees the zone's spots as the ore / crop they picked in
 * /mine or /farm, breaks them only for themselves (instantly, items straight to the inventory, sold with /sell)
 * and they grow back for that player. Players inside a zone don't see each other, so it plays like your own.
 * The packet side is {@link ZonePackets}.
 */
public final class Zones implements Listener {
    public static final NamespacedKey RES_KEY = new NamespacedKey("genrush", "res");

    /** What one player sees in one zone. Read by packet threads. */
    static final class View {
        volatile Choice choice;
        /** Spot index → {time broken (ms), stage shown}. */
        final Map<Integer, long[]> broken = new ConcurrentHashMap<>();
        View(Choice c) { this.choice = c; }
    }

    private final GenRush plugin;
    private final Map<String, Zone> zones = new LinkedHashMap<>();
    private final Map<UUID, Map<String, View>> views = new ConcurrentHashMap<>();
    /** Players currently inside a zone (hidden from everyone). */
    private final Set<UUID> inZone = new HashSet<>();
    private final Map<UUID, int[]> rate = new HashMap<>();   // {second, breaks}
    /** Tool mode per player (pickaxe = MINE, hoe = FARM): which of two zones sharing spots they see. Packet threads. */
    private final Map<UUID, Zone.Type> modes = new ConcurrentHashMap<>();
    private YamlConfiguration cfg;
    private BukkitTask task;
    private int ticks;

    public Zones(GenRush plugin) { this.plugin = plugin; }

    // ------------------------------------------------------------------ config

    public void load() {
        File f = new File(plugin.getDataFolder(), "zones.yml");
        if (!f.exists()) plugin.saveResource("zones.yml", false);
        cfg = YamlConfiguration.loadConfiguration(f);
        zones.clear();
        ConfigurationSection sec = cfg.getConfigurationSection("zones");
        if (sec != null) for (String id : sec.getKeys(false)) {
            try {
                Zone z = new Zone(id, sec.getConfigurationSection(id));
                try { z.brokenId = SpigotConversionUtil.fromBukkitBlockData(Bukkit.createBlockData(z.brokenBlock)).getGlobalId(); }
                catch (IllegalArgumentException e) { plugin.getLogger().warning("zones.yml " + id + ": bad broken-block " + z.brokenBlock); }
                loadChoices(z);
                z.load(file(z));
                zones.put(id, z);
            } catch (Exception e) {
                plugin.getLogger().log(Level.WARNING, "zones.yml " + id + ": " + e.getMessage());
            }
        }
        // zones with spots-from use another zone's spots (one field for the mine and the farm)
        for (Zone z : zones.values()) {
            if (z.spotsFrom.isEmpty()) continue;
            Zone src = zones.get(z.spotsFrom);
            if (src == null || src == z) { plugin.getLogger().warning("zones.yml " + z.id + ": spots-from " + z.spotsFrom + " isn't a zone"); continue; }
            z.setPositions(Zone.shift(src.positions(), z.spotsOffsetY));
            z.twins.add(src);
            src.twins.add(z);
        }
        views.clear();
        modes.clear();
        for (Player p : Bukkit.getOnlinePlayers()) {
            modeChanged(p, plugin.tools().data(p).mode, false);
            for (Zone z : zones.values()) sendAll(p, z);
        }
        StringJoiner j = new StringJoiner(", ");
        for (Zone z : zones.values()) j.add(z.id + " (" + z.size() + " spots, " + z.choices.size() + " choices)");
        plugin.getLogger().info("Zones: " + (zones.isEmpty() ? "none" : j.toString()));
    }

    private File file(Zone z) { return new File(plugin.getDataFolder(), "zones/" + z.id + ".bin"); }

    private void loadChoices(Zone z) {
        ConfigurationSection cs = z.cfg.getConfigurationSection("choices");
        if (cs == null) return;
        List<String> lore = cfg.getStringList("item-lore");
        for (String id : cs.getKeys(false)) {
            ConfigurationSection c = cs.getConfigurationSection(id);
            if (c == null) continue;
            BlockData bd;
            try { bd = Bukkit.createBlockData(c.getString("block", "minecraft:stone")); }
            catch (IllegalArgumentException e) { plugin.getLogger().warning("zones.yml " + z.id + "." + id + ": bad block " + c.getString("block")); continue; }
            int[] stages = new int[0];
            if (z.type == Zone.Type.FARM && bd instanceof Ageable age && age.getMaximumAge() > 0) {
                stages = new int[age.getMaximumAge()];
                for (int a = 0; a < stages.length; a++) {
                    Ageable young = (Ageable) bd.clone();
                    young.setAge(a);
                    stages[a] = SpigotConversionUtil.fromBukkitBlockData(young).getGlobalId();
                }
            }
            String name = c.getString("name", id);
            double value = c.getDouble("value", 1);
            Material itemMat = Items.material(c.getString("item"), bd.getMaterial().isItem() ? bd.getMaterial() : Material.STONE);
            ItemStack item = new ItemStack(itemMat, Math.max(1, c.getInt("amount", 1)));
            ItemMeta meta = item.getItemMeta();
            Map<String, String> ph = Map.of("name", name, "value", Num.fmt(value));
            meta.itemName(Text.item(name));
            meta.lore(Items.lore(Text.replace(lore, ph)));
            meta.getPersistentDataContainer().set(RES_KEY, PersistentDataType.STRING, z.id + ":" + id);
            item.setItemMeta(meta);
            Choice ch = new Choice(z.id, id, name, bd, SpigotConversionUtil.fromBukkitBlockData(bd).getGlobalId(), stages,
                    item, value, c.getInt("prestige", 0), Items.material(c.getString("icon"), itemMat));
            z.choices.add(ch);
            z.byId.put(id, ch);
        }
    }

    public Zone get(String id) { return zones.get(id); }

    public List<Zone> all() { return new ArrayList<>(zones.values()); }

    public void start() {
        if (task != null) task.cancel();
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 4, 4);
    }

    // ------------------------------------------------------------------ views

    private Choice defaultChoice(Zone z) { return z.choices.isEmpty() ? null : z.choices.get(0); }

    public boolean unlocked(Player p, Choice c) { return plugin.profiles().prestige(p.getUniqueId()) >= c.prestige(); }

    View view(Player p, Zone z) {
        Map<String, View> m = views.computeIfAbsent(p.getUniqueId(), k -> new ConcurrentHashMap<>());
        View v = m.get(z.id);
        if (v == null) {
            Choice c = z.byId.get(plugin.profiles().choice(p.getUniqueId(), z.id));
            if (c == null || !unlocked(p, c)) c = defaultChoice(z);
            v = new View(c);
            m.put(z.id, v);
        }
        return v;
    }

    /** The zone whose spot (x, y, z) is in the world, or null. */
    public Zone zoneAt(String world, int x, int y, int z) {
        for (Zone zone : zones.values())
            if (zone.worldName.equals(world) && zone.contains(x, y, z) && zone.index(x, y, z) >= 0) return zone;
        return null;
    }

    /** Like {@link #zoneAt(String, int, int, int)}, but where zones share spots, the one this player sees. */
    public Zone zoneAt(Player p, String world, int x, int y, int z) {
        for (Zone zone : zones.values())
            if (zone.worldName.equals(world) && zone.contains(x, y, z) && visible(p, zone) && zone.index(x, y, z) >= 0) return zone;
        return null;
    }

    /**
     * Whether the player sees this zone's blocks. A zone of its own always; of zones sharing spots, the one that
     * fits the tool's mode (pickaxe → mine, hoe → farm), or the first one if none fits. Safe on packet threads.
     */
    public boolean visible(Player p, Zone z) {
        if (z.twins.isEmpty()) return true;
        Zone.Type mode = modes.getOrDefault(p.getUniqueId(), Zone.Type.MINE);
        if (z.type == mode) return true;
        for (Zone t : z.twins) if (t.type == mode) return false;
        return z.spotsFrom.isEmpty();
    }

    /** The tool switched to "pickaxe" or "hoe": a shared field now shows the other zone. */
    public void modeChanged(Player p, String mode) { modeChanged(p, mode, true); }

    private void modeChanged(Player p, String mode, boolean send) {
        Zone.Type t = "hoe".equals(mode) ? Zone.Type.FARM : Zone.Type.MINE;
        if (modes.put(p.getUniqueId(), t) == t || !send) return;
        // first the real blocks where the zone that is now hidden had its fake ones, then the zone now shown
        for (Zone z : zones.values()) if (!z.twins.isEmpty() && !visible(p, z)) sendReal(p, z);
        for (Zone z : zones.values()) if (!z.twins.isEmpty() && visible(p, z)) sendAll(p, z);
    }

    /** Sends the server's own blocks at a zone's spots (main thread). */
    private void sendReal(Player p, Zone z) {
        World w = z.world();
        if (w == null || !p.getWorld().equals(w)) return;
        for (long key : z.columnKeys()) {
            int cx = (int) (key >> 32), cz = (int) key;
            if (!w.isChunkLoaded(cx, cz)) continue;
            Map<Integer, List<WrapperPlayServerMultiBlockChange.EncodedBlock>> sections = new HashMap<>();
            for (int i : z.column(key)) {
                long ps = z.at(i);
                int x = Zone.x(ps), y = Zone.y(ps), zz = Zone.z(ps);
                int id = SpigotConversionUtil.fromBukkitBlockData(w.getBlockAt(x, y, zz).getBlockData()).getGlobalId();
                sections.computeIfAbsent(y >> 4, k -> new ArrayList<>()).add(new WrapperPlayServerMultiBlockChange.EncodedBlock(id, x, y, zz));
            }
            for (Map.Entry<Integer, List<WrapperPlayServerMultiBlockChange.EncodedBlock>> e : sections.entrySet())
                PacketEvents.getAPI().getPlayerManager().sendPacketSilently(p, new WrapperPlayServerMultiBlockChange(
                        new Vector3i(cx, e.getKey(), cz), true, e.getValue().toArray(new WrapperPlayServerMultiBlockChange.EncodedBlock[0])));
        }
    }

    /** /mine or /farm on a shared field: switch the tool so the player sees that zone. */
    public void use(Player p, Zone z) {
        if (!z.twins.isEmpty()) plugin.tools().switchMode(p, z.type == Zone.Type.FARM ? "hoe" : "pickaxe");
    }

    /** Client block id the player should see at a spot. */
    int shown(Zone z, View v, int index) {
        if (v.choice == null) return z.brokenId;
        long[] b = v.broken.get(index);
        if (b == null) return v.choice.fullId();
        int[] st = v.choice.stages();
        return st.length == 0 ? z.brokenId : st[(int) Math.min(st.length - 1, b[1])];
    }

    /** Client block id for (x, y, z) for this player, or -1 if it isn't a spot. Safe on packet threads. */
    public int fakeId(Player p, String world, int x, int y, int z) {
        for (Zone zone : zones.values()) {
            if (!zone.worldName.equals(world) || !zone.contains(x, y, z) || !visible(p, zone)) continue;
            int i = zone.index(x, y, z);
            if (i >= 0) return shown(zone, view(p, zone), i);
        }
        return -1;
    }

    // ------------------------------------------------------------------ packets out

    public void sendAll(Player p, Zone z) {
        if (!p.getWorld().getName().equals(z.worldName)) return;
        for (long key : z.columnKeys()) sendColumn(p, z, (int) (key >> 32), (int) key);
    }

    void sendColumn(Player p, Zone z, int cx, int cz) {
        int[] idx = z.column(Zone.column(cx, cz));
        if (idx.length == 0 || !visible(p, z)) return;
        View v = view(p, z);
        Map<Integer, List<WrapperPlayServerMultiBlockChange.EncodedBlock>> sections = new HashMap<>();
        for (int i : idx) {
            long ps = z.at(i);
            int y = Zone.y(ps);
            sections.computeIfAbsent(y >> 4, k -> new ArrayList<>())
                    .add(new WrapperPlayServerMultiBlockChange.EncodedBlock(shown(z, v, i), Zone.x(ps), y, Zone.z(ps)));
        }
        for (Map.Entry<Integer, List<WrapperPlayServerMultiBlockChange.EncodedBlock>> e : sections.entrySet())
            PacketEvents.getAPI().getPlayerManager().sendPacketSilently(p, new WrapperPlayServerMultiBlockChange(
                    new Vector3i(cx, e.getKey(), cz), true, e.getValue().toArray(new WrapperPlayServerMultiBlockChange.EncodedBlock[0])));
    }

    void sendSpot(Player p, Zone z, int index) {
        if (!visible(p, z)) return;
        long ps = z.at(index);
        PacketEvents.getAPI().getPlayerManager().sendPacketSilently(p,
                new WrapperPlayServerBlockChange(new Vector3i(Zone.x(ps), Zone.y(ps), Zone.z(ps)), shown(z, view(p, z), index)));
    }

    // ------------------------------------------------------------------ breaking

    /**
     * A player hit a spot (main thread). If it's standing, in reach and under the break limit, the tool
     * ({@link dev.slotmc.genrush.tool.Tools#mine}) breaks it: backpack, XP, tokens and enchants.
     */
    public void dig(Player p, Zone z, int index) {
        View v = view(p, z);
        Choice c = v.choice;
        if (c == null) return;
        if (v.broken.containsKey(index)) { sendSpot(p, z, index); return; }
        double reach = cfg.getDouble("reach", 6.5);
        if (p.getEyeLocation().distanceSquared(center(p, z, index)) > reach * reach) { sendSpot(p, z, index); return; }
        int sec = (int) (System.currentTimeMillis() / 1000);
        int[] r = rate.computeIfAbsent(p.getUniqueId(), k -> new int[2]);
        if (r[0] != sec) { r[0] = sec; r[1] = 0; }
        if (++r[1] > cfg.getInt("max-breaks-per-second", 20)) { sendSpot(p, z, index); return; }
        if (!plugin.tools().mine(p, z, index, c)) sendSpot(p, z, index);
    }

    public Location center(Player p, Zone z, int index) {
        long ps = z.at(index);
        return new Location(p.getWorld(), Zone.x(ps) + 0.5, Zone.y(ps) + 0.5, Zone.z(ps) + 0.5);
    }

    /** The ore / crop this player sees in a zone. */
    public Choice choice(Player p, Zone z) { return view(p, z).choice; }

    /** The choice behind a "zone:id" key (backpack contents, item tags), or null. */
    public Choice choice(String key) {
        int colon = key.indexOf(':');
        Zone z = colon < 0 ? null : zones.get(key.substring(0, colon));
        return z == null ? null : z.byId.get(key.substring(colon + 1));
    }

    /**
     * Breaks these spots for the player (they must be standing) and sends them in one go.
     * faster (0..0.9) makes them grow back sooner (Regrowth).
     */
    public void breakSpots(Player p, Zone z, List<Integer> spots, double faster) {
        View v = view(p, z);
        long at = System.currentTimeMillis() - (long) (z.regenMs * Math.max(0, Math.min(0.9, faster)));
        for (int i : spots) v.broken.put(i, new long[]{at, 0});
        if (spots.size() == 1) { sendSpot(p, z, spots.get(0)); return; }
        Map<Long, List<WrapperPlayServerMultiBlockChange.EncodedBlock>> sections = new HashMap<>();
        for (int i : spots) {
            long ps = z.at(i);
            int x = Zone.x(ps), y = Zone.y(ps), zz = Zone.z(ps);
            long key = (((long) (x >> 4)) << 42) ^ (((long) (zz >> 4) & 0x3FFFFF) << 20) ^ ((y >> 4) & 0xFFFFF);
            sections.computeIfAbsent(key, k -> new ArrayList<>()).add(new WrapperPlayServerMultiBlockChange.EncodedBlock(shown(z, v, i), x, y, zz));
        }
        for (List<WrapperPlayServerMultiBlockChange.EncodedBlock> list : sections.values()) {
            var first = list.get(0);
            PacketEvents.getAPI().getPlayerManager().sendPacketSilently(p, new WrapperPlayServerMultiBlockChange(
                    new Vector3i(first.getX() >> 4, first.getY() >> 4, first.getZ() >> 4), true,
                    list.toArray(new WrapperPlayServerMultiBlockChange.EncodedBlock[0])));
        }
    }

    /** Break particles and sound at one spot. */
    public void breakEffect(Player p, Zone z, int index, Choice c) {
        Location center = center(p, z, index);
        p.spawnParticle(Particle.BLOCK, center, 14, 0.3, 0.3, 0.3, 0, c.block());
        p.playSound(center, c.block().getSoundGroup().getBreakSound(), 0.8f, 1f);
    }

    /**
     * Standing spots of this player in a shape around the spot {@code index} (it is not included):
     * layer (flat circle, radius r), sphere (r), square (flat, r), line (r blocks along where the player looks).
     */
    public List<Integer> shape(Player p, Zone z, int index, String shape, int r) {
        View v = view(p, z);
        long ps = z.at(index);
        int cx = Zone.x(ps), cy = Zone.y(ps), cz = Zone.z(ps);
        List<Integer> out = new ArrayList<>();
        java.util.function.IntPredicate standing = i -> i >= 0 && i != index && !v.broken.containsKey(i);
        switch (shape) {
            case "line" -> {
                org.bukkit.util.Vector d = p.getEyeLocation().getDirection().normalize();
                double x = cx + 0.5, y = cy + 0.5, zz = cz + 0.5;
                Set<Integer> seen = new HashSet<>();
                for (int s = 0; s < r * 2; s++) {
                    x += d.getX() * 0.5; y += d.getY() * 0.5; zz += d.getZ() * 0.5;
                    int i = z.index((int) Math.floor(x), (int) Math.floor(y), (int) Math.floor(zz));
                    if (standing.test(i) && seen.add(i)) out.add(i);
                }
            }
            case "sphere" -> {
                for (int dx = -r; dx <= r; dx++) for (int dy = -r; dy <= r; dy++) for (int dz = -r; dz <= r; dz++)
                    if (dx * dx + dy * dy + dz * dz <= r * r + r) {
                        int i = z.index(cx + dx, cy + dy, cz + dz);
                        if (standing.test(i)) out.add(i);
                    }
            }
            default -> {   // layer / square
                boolean square = shape.equals("square");
                for (int dx = -r; dx <= r; dx++) for (int dz = -r; dz <= r; dz++)
                    if (square || dx * dx + dz * dz <= r * r + r) {
                        int i = z.index(cx + dx, cy, cz + dz);
                        if (standing.test(i)) out.add(i);
                    }
            }
        }
        return out;
    }

    /** Sell value of one of this item (a zone drop), or -1. */
    public double value(ItemStack item) {
        if (item == null || !item.hasItemMeta()) return -1;
        String key = item.getItemMeta().getPersistentDataContainer().get(RES_KEY, PersistentDataType.STRING);
        if (key == null) return -1;
        int colon = key.indexOf(':');
        Zone z = colon < 0 ? null : zones.get(key.substring(0, colon));
        Choice c = z == null ? null : z.byId.get(key.substring(colon + 1));
        return c == null ? -1 : c.value();
    }

    // ------------------------------------------------------------------ regrow + hiding

    private void tick() {
        long now = System.currentTimeMillis();
        for (Player p : Bukkit.getOnlinePlayers()) {
            Map<String, View> m = views.get(p.getUniqueId());
            if (m == null) continue;
            for (Map.Entry<String, View> e : m.entrySet()) {
                Zone z = zones.get(e.getKey());
                View v = e.getValue();
                if (z == null || v.broken.isEmpty() || v.choice == null) continue;
                boolean here = p.getWorld().getName().equals(z.worldName);
                int stages = v.choice.stages().length;
                for (Map.Entry<Integer, long[]> b : v.broken.entrySet()) {
                    long[] s = b.getValue();
                    long age = now - s[0];
                    if (age >= z.regenMs) {
                        if (here && overlaps(p, z.at(b.getKey()))) continue;   // don't grow it back inside the player
                        v.broken.remove(b.getKey());
                        if (here) sendSpot(p, z, b.getKey());
                    } else if (stages > 0) {
                        long stage = Math.min(stages - 1, age * stages / z.regenMs);
                        if (stage != s[1]) { s[1] = stage; if (here) sendSpot(p, z, b.getKey()); }
                    }
                }
            }
        }
        if (++ticks % 3 == 0) updateHiding();
    }

    private static boolean overlaps(Player p, long ps) {
        BoundingBox box = BoundingBox.of(new org.bukkit.util.Vector(Zone.x(ps), Zone.y(ps), Zone.z(ps)),
                new org.bukkit.util.Vector(Zone.x(ps) + 1, Zone.y(ps) + 1, Zone.z(ps) + 1));
        return p.getBoundingBox().overlaps(box);
    }

    private boolean inAnyZone(Player p) {
        Location l = p.getLocation();
        for (Zone z : zones.values()) if (z.inside(l)) return true;
        return false;
    }

    /** Players inside a zone don't see anyone and nobody sees them. */
    private void updateHiding() {
        if (!cfg.getBoolean("hide-players", true)) return;
        Set<UUID> now = new HashSet<>();
        for (Player p : Bukkit.getOnlinePlayers()) if (inAnyZone(p)) now.add(p.getUniqueId());
        if (now.equals(inZone)) return;
        Set<UUID> changed = new HashSet<>(now);
        for (UUID id : inZone) if (!changed.remove(id)) changed.add(id);
        inZone.clear();
        inZone.addAll(now);
        for (UUID id : changed) {
            Player a = Bukkit.getPlayer(id);
            if (a == null) continue;
            for (Player b : Bukkit.getOnlinePlayers()) {
                if (a == b) continue;
                boolean see = !now.contains(a.getUniqueId()) && !now.contains(b.getUniqueId());
                if (see) { show(a, b); show(b, a); }
                else { hide(a, b); hide(b, a); }
            }
        }
    }

    /** A player who just joined: hide them from / show them players in zones. */
    public void joined(Player p) {
        modeChanged(p, plugin.tools().data(p).mode, false);
        for (UUID id : inZone) {
            Player o = Bukkit.getPlayer(id);
            if (o != null && o != p) { hide(p, o); hide(o, p); }
        }
    }

    /**
     * Viewer → players hidden from them by a zone. Paper's hidePlayer also takes them off the tab list;
     * {@link ZonePackets} cancels that "remove from the player list" for these, so they stay in tab.
     * Filled before hidePlayer (which sends the packet right away) and emptied after showPlayer.
     */
    private final Map<UUID, Set<UUID>> hiddenFor = new ConcurrentHashMap<>();

    private void hide(Player viewer, Player target) {
        hiddenFor.computeIfAbsent(viewer.getUniqueId(), k -> ConcurrentHashMap.newKeySet()).add(target.getUniqueId());
        viewer.hidePlayer(plugin, target);
    }

    private void show(Player viewer, Player target) {
        viewer.showPlayer(plugin, target);
        Set<UUID> s = hiddenFor.get(viewer.getUniqueId());
        if (s != null) s.remove(target.getUniqueId());
    }

    /** The target is only hidden from the viewer by a zone: keep them in the viewer's tab list. Packet threads. */
    public boolean keepInTab(UUID viewer, UUID target) {
        Set<UUID> s = hiddenFor.get(viewer);
        return s != null && s.contains(target);
    }

    // ------------------------------------------------------------------ menus

    public void select(Player p, Zone z, Choice c) {
        if (!unlocked(p, c)) {
            msg(p, "locked", Map.of("name", c.name(), "prestige", String.valueOf(c.prestige())));
            return;
        }
        View v = view(p, z);
        v.choice = c;
        v.broken.clear();
        plugin.profiles().setChoice(p.getUniqueId(), z.id, c.id());
        use(p, z);
        sendAll(p, z);
        msg(p, "selected", Map.of("name", c.name()));
    }

    public void openMenu(Player p, Zone z) {
        ConfigurationSection m = z.cfg.getConfigurationSection("menu");
        View v = view(p, z);
        Map<String, String> ph = new HashMap<>();
        ph.put("player", p.getName());
        ph.put("prestige", String.valueOf(plugin.profiles().prestige(p.getUniqueId())));
        ph.put("selected", v.choice == null ? "-" : v.choice.name());
        Menu menu = new Menu(m, ph);
        List<Integer> slots = m == null ? List.of() : Menu.slots(m, "choice-slots");
        for (int i = 0; i < z.choices.size() && i < slots.size(); i++) {
            Choice c = z.choices.get(i);
            String state = c == v.choice ? "selected" : unlocked(p, c) ? "unlocked" : "locked";
            Map<String, String> cph = Map.of("name", c.name(), "value", Num.fmt(c.value()),
                    "prestige", String.valueOf(c.prestige()), "amount", String.valueOf(c.item().getAmount()));
            ItemStack icon = Items.simple(state.equals("locked") ? Items.material(cfg.getString("locked-icon"), Material.BARRIER) : c.icon(),
                    c.name(), Text.replace(cfg.getStringList("choice-lore." + state), cph));
            if (state.equals("selected")) {
                ItemMeta meta = icon.getItemMeta();
                meta.setEnchantmentGlintOverride(true);
                icon.setItemMeta(meta);
            }
            menu.set(slots.get(i), icon, e -> {
                Player who = (Player) e.getWhoClicked();
                select(who, z, c);
                openMenu(who, z);
            });
        }
        menu.open(p);
    }

    public void teleport(Player p, Zone z) {
        Location l = z.spawnLocation();
        if (l == null) { msg(p, "no-spawn", Map.of()); return; }
        p.teleportAsync(l);
    }

    /** Names of everything unlocked at exactly this prestige, for the prestige menu. */
    public String unlocksAt(int prestige) {
        StringJoiner j = new StringJoiner("&7, ");
        for (Zone z : zones.values()) for (Choice c : z.choices) if (c.prestige() == prestige) j.add(c.name());
        return j.length() == 0 ? cfg.getString("nothing-new", "&7nothing new") : j.toString();
    }

    private void msg(CommandSender to, String key, Map<String, String> ph) {
        String m = cfg.getString("messages." + key);
        if (m == null || m.isEmpty()) return;
        Text.send(to, Text.replace(plugin.getConfig().getString("messages.prefix", "") + m, ph));
    }

    // ------------------------------------------------------------------ admin

    /**
     * Finds the zone's marker blocks, turns them into spots (air on the server) and saves them. Spots found
     * before are kept, so markers placed later just add spots; with reset only the markers found now count
     * (after re-pasting a changed build).
     */
    public void scan(CommandSender s, Zone z, boolean reset) {
        if (!z.spotsFrom.isEmpty()) { Text.send(s, "&c" + z.id + " uses the spots of " + z.spotsFrom + ": scan that one."); return; }
        World w = z.world();
        if (w == null) { Text.send(s, "&cWorld " + z.worldName + " isn't loaded."); return; }
        Set<Long> all = new HashSet<>();
        if (!reset) for (long p : z.positions()) all.add(p);
        int found = 0;
        for (int cx = z.minX >> 4; cx <= z.maxX >> 4; cx++)
            for (int cz = z.minZ >> 4; cz <= z.maxZ >> 4; cz++) {
                var chunk = w.getChunkAt(cx, cz);
                for (int x = Math.max(z.minX, cx << 4); x <= Math.min(z.maxX, (cx << 4) + 15); x++)
                    for (int zz = Math.max(z.minZ, cz << 4); zz <= Math.min(z.maxZ, (cz << 4) + 15); zz++)
                        for (int y = z.minY; y <= z.maxY; y++) {
                            Block b = chunk.getBlock(x & 15, y, zz & 15);
                            if (b.getType() != z.marker) continue;
                            b.setType(Material.AIR, false);
                            if (all.add(Zone.pack(x, y, zz))) found++;
                        }
            }
        z.setPositions(all.stream().mapToLong(Long::longValue).toArray());
        try { z.save(file(z)); } catch (IOException e) { Text.send(s, "&cCould not save: " + e.getMessage()); return; }
        List<Zone> changed = new ArrayList<>(List.of(z));
        for (Zone t : z.twins) if (t.spotsFrom.equals(z.id)) { t.setPositions(Zone.shift(z.positions(), t.spotsOffsetY)); changed.add(t); }
        for (Zone c : changed) {
            for (Map<String, View> m : views.values()) { View v = m.get(c.id); if (v != null) v.broken.clear(); }
            for (Player p : Bukkit.getOnlinePlayers()) sendAll(p, c);
        }
        Text.send(s, "&aZone " + z.id + ": " + found + " new spots, " + z.size() + " in total.");
    }

    // ------------------------------------------------------------------ events

    /** Re-send the fake blocks whenever a client receives a chunk with spots. */
    @EventHandler
    public void onChunk(PlayerChunkLoadEvent e) {
        int cx = e.getChunk().getX(), cz = e.getChunk().getZ();
        String w = e.getWorld().getName();
        for (Zone z : zones.values()) if (z.worldName.equals(w)) sendColumn(e.getPlayer(), z, cx, cz);
    }

    /** Runs before the server tells everyone the player left, so that removal from tab is not cancelled. */
    @EventHandler(priority = EventPriority.LOWEST)
    public void onQuit(PlayerQuitEvent e) {
        UUID id = e.getPlayer().getUniqueId();
        views.remove(id);
        modes.remove(id);
        rate.remove(id);
        inZone.remove(id);
        hiddenFor.remove(id);
        for (Set<UUID> s : hiddenFor.values()) s.remove(id);
    }

    @EventHandler
    public void onWorld(PlayerChangedWorldEvent e) {
        Map<String, View> m = views.get(e.getPlayer().getUniqueId());
        if (m != null) for (View v : m.values()) v.broken.clear();
    }

    private boolean spot(Block b) { return zoneAt(b.getWorld().getName(), b.getX(), b.getY(), b.getZ()) != null; }

    /** Nothing real may be placed in a spot (it is air on the server). */
    @EventHandler(priority = EventPriority.LOWEST)
    public void onPlace(BlockPlaceEvent e) {
        if (spot(e.getBlock())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onBucket(PlayerBucketEmptyEvent e) {
        if (spot(e.getBlock())) e.setCancelled(true);
    }

    /** Farmland in a zone never gets trampled, turns to dirt or dries out. */
    @EventHandler(priority = EventPriority.LOWEST)
    public void onTrample(PlayerInteractEvent e) {
        if (e.getAction() == Action.PHYSICAL && e.getClickedBlock() != null && e.getClickedBlock().getType() == Material.FARMLAND
                && inZoneBounds(e.getClickedBlock())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onMobTrample(EntityInteractEvent e) {
        if (e.getBlock().getType() == Material.FARMLAND && inZoneBounds(e.getBlock())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onFade(BlockFadeEvent e) {
        if (e.getBlock().getType() == Material.FARMLAND && inZoneBounds(e.getBlock())) e.setCancelled(true);
    }

    /** The farm needs no water: its farmland stays wet. */
    @EventHandler(priority = EventPriority.LOWEST)
    public void onDry(MoistureChangeEvent e) {
        if (inZoneBounds(e.getBlock())) e.setCancelled(true);
    }

    private boolean inZoneBounds(Block b) {
        for (Zone z : zones.values())
            if (z.worldName.equals(b.getWorld().getName()) && z.contains(b.getX(), b.getY(), b.getZ())) return true;
        return false;
    }
}
