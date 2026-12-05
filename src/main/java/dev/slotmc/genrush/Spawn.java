package dev.slotmc.genrush;

import dev.slotmc.genrush.zone.Zone;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.FoodLevelChangeEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.scheduler.BukkitTask;

/**
 * Spawn (config.yml spawn): /spawn, spawn on join and respawn, falling into the void takes you back,
 * and optionally no hunger.
 */
public final class Spawn implements Listener {
    private final GenRush plugin;
    private BukkitTask task;

    public Spawn(GenRush plugin) { this.plugin = plugin; }

    public Location location() {
        Location l = Zone.parseLocation(plugin.getConfig().getString("spawn.location", ""));
        return l != null ? l : Bukkit.getWorlds().get(0).getSpawnLocation();
    }

    public void set(Location l) {
        plugin.getConfig().set("spawn.location", String.format(java.util.Locale.ROOT, "%s,%.1f,%.1f,%.1f,%.0f,%.0f",
                l.getWorld().getName(), l.getX(), l.getY(), l.getZ(), l.getYaw(), l.getPitch()));
        plugin.saveConfig();
    }

    public void teleport(Player p) { p.teleportAsync(location()); }

    public void start() {
        if (task != null) task.cancel();
        task = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            int voidY = plugin.getConfig().getInt("spawn.void-y", 0);
            for (Player p : Bukkit.getOnlinePlayers()) if (p.getLocation().getY() < voidY) teleport(p);
        }, 10, 10);
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        plugin.zones().joined(p);
        if (plugin.getConfig().getBoolean("spawn.on-join", true) || !p.hasPlayedBefore()) teleport(p);
    }

    @EventHandler
    public void onRespawn(PlayerRespawnEvent e) {
        if (!e.isBedSpawn() && !e.isAnchorSpawn()) e.setRespawnLocation(location());
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onVoid(EntityDamageEvent e) {
        if (e.getCause() == EntityDamageEvent.DamageCause.VOID && e.getEntity() instanceof Player p) {
            e.setCancelled(true);
            teleport(p);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onHunger(FoodLevelChangeEvent e) {
        if (plugin.getConfig().getBoolean("spawn.no-hunger", true) && e.getFoodLevel() < e.getEntity().getFoodLevel()) e.setCancelled(true);
    }
}
