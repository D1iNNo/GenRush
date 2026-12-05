package dev.slotmc.genrush.island;

import dev.slotmc.genrush.GenRush;
import dev.slotmc.genrush.build.Schematic;
import dev.slotmc.genrush.gen.Collector;
import dev.slotmc.genrush.gen.Gen;
import dev.slotmc.genrush.util.Text;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.World;
import org.bukkit.WorldBorder;
import org.bukkit.WorldCreator;
import org.bukkit.block.Block;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.MemoryConfiguration;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.hanging.HangingBreakByEntityEvent;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerBucketFillEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.generator.ChunkGenerator;
import org.bukkit.scheduler.BukkitTask;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.StringJoiner;
import java.util.UUID;

/**
 * Player islands (config.yml islands:, /island). Each player owns one island in the void world "islands" and can
 * invite members. Islands sit on a grid ({@code spacing} apart, {@code per-row} per row); only the square of
 * {@code size} blocks around the centre is the island, shown with a world border for the player. Owner and members
 * build and place gens there; nobody else can build in that world. A new island is a paste of
 * plugins/GenRush/builds/&lt;schematic&gt;.schem.
 */
public final class Islands implements Listener {
    private record Invite(int index, UUID from, long expires) {}

    private final GenRush plugin;
    private final Map<Integer, Island> byIndex = new HashMap<>();
    private final Map<UUID, Island> byPlayer = new HashMap<>();
    private final Map<UUID, Invite> invites = new HashMap<>();
    /** Player → island whose border they have now. */
    private final Map<UUID, Integer> border = new HashMap<>();
    private final Set<UUID> creating = new HashSet<>();
    private final Map<UUID, Long> deleteConfirm = new HashMap<>();
    private Schematic schematic;
    private BukkitTask task;

    public Islands(GenRush plugin) { this.plugin = plugin; }

    // ------------------------------------------------------------------ config

    private ConfigurationSection cfg() {
        ConfigurationSection c = plugin.getConfig().getConfigurationSection("islands");
        return c != null ? c : new MemoryConfiguration();
    }

    public String worldName() { return cfg().getString("world", "islands"); }
    private int size() { return Math.max(9, cfg().getInt("size", 101)) | 1; }   // odd, so the centre is a block
    private int half() { return size() / 2; }
    private int spacing() { return Math.max(size() + 32, cfg().getInt("spacing", 400)); }
    private int perRow() { return Math.max(1, cfg().getInt("per-row", 100)); }
    private boolean bypass(Player p) { return p.hasPermission("genrush.island.bypass"); }

    public int cx(int index) { return (index % perRow()) * spacing(); }
    public int cz(int index) { return (index / perRow()) * spacing(); }

    private void msg(CommandSender to, String key, Map<String, String> ph) { plugin.msg(to, "island-" + key, ph); }
    private void msg(CommandSender to, String key) { plugin.msg(to, "island-" + key); }

    // ------------------------------------------------------------------ start

    public void loadAll() {
        byIndex.clear();
        byPlayer.clear();
        for (Island is : plugin.db().loadIslands()) {
            byIndex.put(is.index, is);
            for (UUID id : is.everyone()) byPlayer.put(id, is);
        }
    }

    /** config reload: the island build is read again next time one is made. */
    public void reload() { schematic = null; }

    public void start() {
        world();
        if (task != null) task.cancel();
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 20, 10);
    }

    /** The islands world, made (empty, no terrain) the first time. */
    public World world() {
        World w = Bukkit.getWorld(worldName());
        if (w != null) return w;
        w = new WorldCreator(worldName()).generator(new Void()).generateStructures(false).createWorld();
        if (w != null) plugin.getLogger().info("Islands world " + worldName() + " loaded.");
        return w;
    }

    /** Nothing but air. */
    private static final class Void extends ChunkGenerator {
        @Override public boolean shouldGenerateNoise() { return false; }
        @Override public boolean shouldGenerateSurface() { return false; }
        @Override public boolean shouldGenerateCaves() { return false; }
        @Override public boolean shouldGenerateDecorations() { return false; }
        @Override public boolean shouldGenerateMobs() { return false; }
        @Override public boolean shouldGenerateStructures() { return false; }
        @Override public Location getFixedSpawnLocation(World world, Random random) { return new Location(world, 0.5, 101, 0.5); }
    }

    // ------------------------------------------------------------------ lookups

    public Island of(UUID id) { return byPlayer.get(id); }

    /** The island whose square (x, z) is in, or null. */
    public Island at(String world, int x, int z) {
        if (!worldName().equals(world)) return null;
        int sp = spacing();
        int col = Math.floorDiv(x + sp / 2, sp), row = Math.floorDiv(z + sp / 2, sp);
        if (col < 0 || col >= perRow() || row < 0) return null;
        Island is = byIndex.get(row * perRow() + col);
        if (is == null || creating.contains(is.owner) && !byPlayer.containsKey(is.owner)) return null;
        int h = half();
        return Math.abs(x - cx(is.index)) <= h && Math.abs(z - cz(is.index)) <= h ? is : null;
    }

    public Island at(Location l) {
        return l.getWorld() == null ? null : at(l.getWorld().getName(), l.getBlockX(), l.getBlockZ());
    }

    /** May the player change this block? Outside the islands world: not our business. */
    public boolean canBuild(Player p, Block b) {
        if (!b.getWorld().getName().equals(worldName()) || bypass(p)) return true;
        Island is = at(b.getWorld().getName(), b.getX(), b.getZ());
        return is != null && is.isMember(p.getUniqueId());
    }

    private boolean onIsland(Island is, String world, int x, int z) { return at(world, x, z) == is; }

    private List<Gen> gensOn(Island is, UUID owner) {
        List<Gen> out = new ArrayList<>();
        for (Gen g : plugin.gens().of(owner)) if (onIsland(is, g.world(), g.x(), g.z())) out.add(g);
        return out;
    }

    private List<Collector.Hopper> collectorsOn(Island is, UUID owner) {
        List<Collector.Hopper> out = new ArrayList<>();
        for (Collector.Hopper h : plugin.collector().of(owner)) if (onIsland(is, h.world, h.x, h.z)) out.add(h);
        return out;
    }

    /** Gives a player's gens and collectors on this island back to them (they must be online). */
    private void returnItems(Player p, Island is) {
        for (Gen g : gensOn(is, p.getUniqueId())) plugin.gens().pickUp(p, g);
        for (Collector.Hopper h : collectorsOn(is, p.getUniqueId())) plugin.collector().pickUp(p, h);
    }

    // ------------------------------------------------------------------ actions

    /** /island: home, or a new island if they have none. */
    public void home(Player p) {
        Island is = byPlayer.get(p.getUniqueId());
        if (is == null) { create(p); return; }
        World w = world();
        if (w == null) { msg(p, "no-world"); return; }
        p.setFallDistance(0);
        p.teleportAsync(is.home(w, cx(is.index), cz(is.index)));
        msg(p, "home");
    }

    private Schematic schematic() {
        if (schematic != null) return schematic;
        File f = new File(plugin.getDataFolder(), "builds/" + cfg().getString("schematic", "island") + ".schem");
        if (!f.exists()) return null;
        try { schematic = Schematic.load(f); } catch (Exception e) { plugin.getLogger().warning("Island build " + f.getName() + ": " + e.getMessage()); }
        return schematic;
    }

    public void create(Player p) {
        UUID id = p.getUniqueId();
        if (byPlayer.containsKey(id)) { home(p); return; }
        if (creating.contains(id)) { msg(p, "creating"); return; }
        World w = world();
        if (w == null) { msg(p, "no-world"); return; }
        int index = 0;
        while (byIndex.containsKey(index)) index++;
        Island is = new Island(index, id, System.currentTimeMillis());
        List<Double> home = cfg().getDoubleList("home");
        is.hx = home.size() > 0 ? home.get(0) : 0.5;
        is.hy = cfg().getInt("y", 100) + (home.size() > 1 ? home.get(1) : 1);
        is.hz = home.size() > 2 ? home.get(2) : 0.5;
        is.yaw = home.size() > 3 ? home.get(3).floatValue() : 0;
        is.pitch = home.size() > 4 ? home.get(4).floatValue() : 0;
        byIndex.put(index, is);   // reserved while it's being built
        creating.add(id);
        msg(p, "creating");
        int x = cx(index), y = cfg().getInt("y", 100), z = cz(index);
        Runnable done = () -> {
            creating.remove(id);
            byPlayer.put(id, is);
            plugin.db().saveIsland(is);
            Player online = Bukkit.getPlayer(id);
            if (online != null) {
                online.setFallDistance(0);
                online.teleportAsync(is.home(w, x, z));
                msg(online, "created");
            }
        };
        Schematic s = schematic();
        if (s == null) {
            // no build: a small grass platform
            for (int dx = -3; dx <= 3; dx++) for (int dz = -3; dz <= 3; dz++) w.getBlockAt(x + dx, y, z + dz).setType(Material.GRASS_BLOCK, false);
            done.run();
            return;
        }
        List<Integer> off = cfg().getIntegerList("paste-offset");
        int ox = off.size() > 0 ? off.get(0) : -s.width / 2, oy = off.size() > 1 ? off.get(1) : -s.height + 1, oz = off.size() > 2 ? off.get(2) : -s.length / 2;
        plugin.paster().submit(w, s, x + ox, y + oy, z + oz, false, done);
    }

    public void setHome(Player p) {
        Island is = byPlayer.get(p.getUniqueId());
        if (is == null) { msg(p, "none"); return; }
        if (at(p.getLocation()) != is) { msg(p, "not-on-island"); return; }
        is.setHome(p.getLocation(), cx(is.index), cz(is.index));
        plugin.db().saveIsland(is);
        msg(p, "home-set");
    }

    public void invite(Player p, String name) {
        Island is = byPlayer.get(p.getUniqueId());
        if (is == null) { msg(p, "none"); return; }
        if (!is.owner.equals(p.getUniqueId())) { msg(p, "owner-only"); return; }
        Player t = Bukkit.getPlayerExact(name);
        if (t == null || t == p) { msg(p, "not-online", Map.of("player", name)); return; }
        if (byPlayer.containsKey(t.getUniqueId())) { msg(p, "has-island", Map.of("player", t.getName())); return; }
        if (is.members.size() >= cfg().getInt("max-members", 4)) { msg(p, "full", Map.of("max", String.valueOf(cfg().getInt("max-members", 4)))); return; }
        invites.put(t.getUniqueId(), new Invite(is.index, p.getUniqueId(), System.currentTimeMillis() + cfg().getInt("invite-seconds", 120) * 1000L));
        msg(p, "invite-sent", Map.of("player", t.getName()));
        msg(t, "invited", Map.of("player", p.getName(), "seconds", String.valueOf(cfg().getInt("invite-seconds", 120))));
    }

    public void accept(Player p) {
        Invite inv = invites.remove(p.getUniqueId());
        if (inv == null || inv.expires() < System.currentTimeMillis()) { msg(p, "no-invite"); return; }
        if (byPlayer.containsKey(p.getUniqueId())) { msg(p, "already"); return; }
        Island is = byIndex.get(inv.index());
        if (is == null || !byPlayer.containsKey(is.owner)) { msg(p, "no-invite"); return; }
        if (is.members.size() >= cfg().getInt("max-members", 4)) { msg(p, "full", Map.of("max", String.valueOf(cfg().getInt("max-members", 4)))); return; }
        is.members.add(p.getUniqueId());
        byPlayer.put(p.getUniqueId(), is);
        plugin.db().saveIsland(is);
        for (UUID m : is.everyone()) {
            Player o = Bukkit.getPlayer(m);
            if (o != null && o != p) msg(o, "joined", Map.of("player", p.getName()));
        }
        msg(p, "accepted", Map.of("player", name(is.owner)));
        home(p);
    }

    public void kick(Player p, String name) {
        Island is = byPlayer.get(p.getUniqueId());
        if (is == null) { msg(p, "none"); return; }
        if (!is.owner.equals(p.getUniqueId())) { msg(p, "owner-only"); return; }
        UUID target = null;
        for (UUID m : is.members) if (name.equalsIgnoreCase(name(m))) target = m;
        if (target == null) { msg(p, "not-member", Map.of("player", name)); return; }
        Player t = Bukkit.getPlayer(target);
        if (t == null && (!gensOn(is, target).isEmpty() || !collectorsOn(is, target).isEmpty())) {
            msg(p, "kick-has-gens", Map.of("player", name(target)));
            return;
        }
        if (t != null) returnItems(t, is);
        is.members.remove(target);
        byPlayer.remove(target);
        plugin.db().saveIsland(is);
        msg(p, "kicked", Map.of("player", name(target)));
        if (t != null) {
            msg(t, "you-were-kicked", Map.of("player", p.getName()));
            if (at(t.getLocation()) == is) plugin.spawn().teleport(t);
        }
    }

    public void leave(Player p) {
        Island is = byPlayer.get(p.getUniqueId());
        if (is == null) { msg(p, "none"); return; }
        if (is.owner.equals(p.getUniqueId())) { msg(p, "owner-cant-leave"); return; }
        returnItems(p, is);
        is.members.remove(p.getUniqueId());
        byPlayer.remove(p.getUniqueId());
        plugin.db().saveIsland(is);
        msg(p, "left");
        for (UUID m : is.everyone()) {
            Player o = Bukkit.getPlayer(m);
            if (o != null) msg(o, "member-left", Map.of("player", p.getName()));
        }
        if (at(p.getLocation()) == is) plugin.spawn().teleport(p);
    }

    public void delete(Player p, boolean confirm) {
        Island is = byPlayer.get(p.getUniqueId());
        if (is == null) { msg(p, "none"); return; }
        if (!is.owner.equals(p.getUniqueId())) { msg(p, "owner-only"); return; }
        for (UUID m : is.everyone()) {
            if (!gensOn(is, m).isEmpty() || !collectorsOn(is, m).isEmpty()) { msg(p, "delete-has-gens"); return; }
        }
        Long asked = deleteConfirm.get(p.getUniqueId());
        if (!confirm || asked == null || System.currentTimeMillis() - asked > 20000) {
            deleteConfirm.put(p.getUniqueId(), System.currentTimeMillis());
            msg(p, "delete-confirm");
            return;
        }
        deleteConfirm.remove(p.getUniqueId());
        World w = world();
        for (UUID m : is.everyone()) {
            byPlayer.remove(m);
            Player o = Bukkit.getPlayer(m);
            if (o == null) continue;
            if (w != null && at(o.getLocation()) == is) plugin.spawn().teleport(o);
            if (o != p) msg(o, "deleted-member", Map.of("player", p.getName()));
        }
        plugin.db().deleteIsland(is.index);
        msg(p, "deleted");
        if (w == null) { byIndex.remove(is.index); return; }
        // clear the whole square, then free the spot for a new island
        int h = half(), height = w.getMaxHeight() - w.getMinHeight();
        creating.add(is.owner);
        plugin.paster().submit(w, Schematic.empty(size(), height, size()), cx(is.index) - h, w.getMinHeight(), cz(is.index) - h, true, () -> {
            byIndex.remove(is.index);
            if (!byPlayer.containsKey(is.owner)) creating.remove(is.owner);
        });
    }

    public void info(CommandSender s, Island is) {
        if (is == null) { msg(s, "none"); return; }
        StringJoiner members = new StringJoiner("&7, &f");
        for (UUID m : is.members) members.add(name(m));
        msg(s, "info", Map.of("owner", name(is.owner), "members", is.members.isEmpty() ? "-" : members.toString(),
                "count", String.valueOf(is.members.size()), "max", String.valueOf(cfg().getInt("max-members", 4)),
                "number", String.valueOf(is.index + 1)));
    }

    // ------------------------------------------------------------------ menus (config.yml islands.menu / members-menu)

    private Map<String, String> ph(Player p, Island is) {
        Map<String, String> ph = new HashMap<>();
        boolean owner = is.owner.equals(p.getUniqueId());
        StringJoiner members = new StringJoiner("&7, &f");
        for (UUID m : is.members) members.add(name(m));
        int gens = 0, collectors = 0;
        for (UUID m : is.everyone()) { gens += gensOn(is, m).size(); collectors += collectorsOn(is, m).size(); }
        ph.put("player", p.getName());
        ph.put("owner", name(is.owner));
        ph.put("members", is.members.isEmpty() ? "-" : members.toString());
        ph.put("count", String.valueOf(is.members.size()));
        ph.put("max", String.valueOf(cfg().getInt("max-members", 4)));
        ph.put("number", String.valueOf(is.index + 1));
        ph.put("size", String.valueOf(size()));
        ph.put("gens", String.valueOf(gens));
        ph.put("collectors", String.valueOf(collectors));
        ph.put("role", owner ? cfg().getString("roles.owner", "Owner") : cfg().getString("roles.member", "Member"));
        ph.put("quit_name", cfg().getString(owner ? "quit.owner-name" : "quit.member-name", owner ? "Delete Island" : "Leave Island"));
        ph.put("quit_text", cfg().getString(owner ? "quit.owner-text" : "quit.member-text", ""));
        return ph;
    }

    /** /island once you have one: the island menu. */
    public void openMenu(Player p) {
        Island is = byPlayer.get(p.getUniqueId());
        if (is == null) { create(p); return; }
        new dev.slotmc.genrush.util.Menu(cfg().getConfigurationSection("menu"), ph(p, is)).open(p);
    }

    /** Heads of the owner and members; the owner shift-right-clicks a member to remove them. */
    public void openMembers(Player p) {
        Island is = byPlayer.get(p.getUniqueId());
        if (is == null) { msg(p, "none"); return; }
        ConfigurationSection sec = cfg().getConfigurationSection("members-menu");
        Map<String, String> ph = ph(p, is);
        var menu = new dev.slotmc.genrush.util.Menu(sec, ph);
        List<Integer> slots = sec == null ? List.of() : dev.slotmc.genrush.util.Menu.slots(sec, "member-slots");
        boolean owner = is.owner.equals(p.getUniqueId());
        int i = 0;
        for (UUID m : is.everyone()) {
            if (i >= slots.size()) break;
            boolean isOwner = m.equals(is.owner);
            Map<String, String> mph = new HashMap<>(ph);
            mph.put("name", name(m));
            mph.put("role", isOwner ? cfg().getString("roles.owner", "Owner") : cfg().getString("roles.member", "Member"));
            mph.put("online", Bukkit.getPlayer(m) != null ? cfg().getString("status.online", "&aOnline") : cfg().getString("status.offline", "&7Offline"));
            List<String> lore = new ArrayList<>(sec == null ? List.of() : sec.getStringList("member-lore"));
            if (owner && !isOwner && sec != null) lore.addAll(sec.getStringList("member-kick-lore"));
            org.bukkit.inventory.ItemStack head = dev.slotmc.genrush.util.Items.simple(Material.PLAYER_HEAD,
                    Text.replace(sec == null ? "&f{name}" : sec.getString("member-name", "&f{name}"), mph), Text.replace(lore, mph));
            if (head.getItemMeta() instanceof org.bukkit.inventory.meta.SkullMeta sm) {
                sm.setOwningPlayer(Bukkit.getOfflinePlayer(m));
                head.setItemMeta(sm);
            }
            String target = name(m);
            menu.set(slots.get(i++), head, e -> {
                Player who = (Player) e.getWhoClicked();
                if (!owner || isOwner || !e.isShiftClick() || !e.isRightClick()) return;
                kick(who, target);
                openMembers(who);
            });
        }
        menu.open(p);
    }

    /** The menu's leave / delete button: members leave, the owner deletes (asks to confirm). */
    public void quit(Player p) {
        Island is = byPlayer.get(p.getUniqueId());
        if (is == null) { msg(p, "none"); return; }
        if (is.owner.equals(p.getUniqueId())) delete(p, false); else leave(p);
    }

    /** /island tp &lt;player&gt; (admins): their island's home. */
    public void adminTp(Player p, String name) {
        OfflinePlayer o = Bukkit.getOfflinePlayerIfCached(name);
        Island is = o == null ? null : byPlayer.get(o.getUniqueId());
        World w = world();
        if (is == null || w == null) { msg(p, "not-found", Map.of("player", name)); return; }
        p.teleportAsync(is.home(w, cx(is.index), cz(is.index)));
    }

    private static String name(UUID id) {
        String n = Bukkit.getOfflinePlayer(id).getName();
        return n == null ? id.toString().substring(0, 8) : n;
    }

    /** Names for tab completion: members of the player's island. */
    public List<String> memberNames(Player p) {
        Island is = byPlayer.get(p.getUniqueId());
        List<String> out = new ArrayList<>();
        if (is != null) for (UUID m : is.members) out.add(name(m));
        return out;
    }

    // ------------------------------------------------------------------ border, void, strays

    private void tick() {
        String wn = worldName();
        int voidY = cfg().getInt("void-y", 40);
        for (Player p : Bukkit.getOnlinePlayers()) {
            UUID id = p.getUniqueId();
            if (!p.getWorld().getName().equals(wn)) {
                if (border.remove(id) != null) p.setWorldBorder(null);
                continue;
            }
            Location l = p.getLocation();
            Island mine = byPlayer.get(id);
            if (l.getY() < voidY) {
                if (mine != null) home(p); else plugin.spawn().teleport(p);
                continue;
            }
            Island here = at(l);
            if (!bypass(p) && (here == null || !here.isMember(id))) {
                // off every island, or on someone else's (kicked, left): home or spawn
                if (mine != null) home(p); else plugin.spawn().teleport(p);
                continue;
            }
            if (here == null) continue;
            Integer had = border.get(id);
            if (had == null || had != here.index) {
                WorldBorder wb = Bukkit.createWorldBorder();
                wb.setCenter(cx(here.index) + 0.5, cz(here.index) + 0.5);
                wb.setSize(size());
                wb.setWarningDistance(0);
                p.setWorldBorder(wb);
                border.put(id, here.index);
            }
        }
        invites.values().removeIf(i -> i.expires() < System.currentTimeMillis());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        border.remove(e.getPlayer().getUniqueId());
        deleteConfirm.remove(e.getPlayer().getUniqueId());
    }

    // ------------------------------------------------------------------ protection (islands world only)

    private boolean deny(Player p, Block b) {
        if (b == null || canBuild(p, b)) return false;
        Text.actionBar(p, plugin.getConfig().getString("messages.island-not-yours", "&cThis isn't your island."));
        return true;
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent e) { if (deny(e.getPlayer(), e.getBlock())) e.setCancelled(true); }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) { if (deny(e.getPlayer(), e.getBlock())) e.setCancelled(true); }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onBucket(PlayerBucketEmptyEvent e) { if (deny(e.getPlayer(), e.getBlock())) e.setCancelled(true); }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onBucket(PlayerBucketFillEvent e) { if (deny(e.getPlayer(), e.getBlock())) e.setCancelled(true); }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onInteract(PlayerInteractEvent e) {
        if (e.getAction() != Action.RIGHT_CLICK_BLOCK && e.getAction() != Action.PHYSICAL) return;
        if (deny(e.getPlayer(), e.getClickedBlock())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onInteractEntity(PlayerInteractEntityEvent e) {
        if (deny(e.getPlayer(), e.getRightClicked().getLocation().getBlock())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onDamage(EntityDamageByEntityEvent e) {
        if (e.getDamager() instanceof Player p && !(e.getEntity() instanceof Player) && deny(p, e.getEntity().getLocation().getBlock())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onHanging(HangingBreakByEntityEvent e) {
        Entity r = e.getRemover();
        if (r instanceof Player p && deny(p, e.getEntity().getLocation().getBlock())) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onSpawn(CreatureSpawnEvent e) {
        if (e.getLocation().getWorld().getName().equals(worldName()) && e.getSpawnReason() == CreatureSpawnEvent.SpawnReason.NATURAL) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onExplode(EntityExplodeEvent e) { if (e.getLocation().getWorld().getName().equals(worldName())) e.blockList().clear(); }

    @EventHandler(ignoreCancelled = true)
    public void onExplode(BlockExplodeEvent e) { if (e.getBlock().getWorld().getName().equals(worldName())) e.blockList().clear(); }
}
