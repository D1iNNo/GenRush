package dev.slotmc.genrush.gen;

import dev.slotmc.genrush.GenRush;
import dev.slotmc.genrush.gen.Tiers.Tier;
import dev.slotmc.genrush.util.Num;
import dev.slotmc.genrush.util.Text;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.OfflinePlayer;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.TextDisplay;
import org.bukkit.scheduler.BukkitTask;

import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The floating label above every gen (config.yml holograms:): its name, tier, stack size and what it drops.
 * One non-persistent text display per gen while its chunk is loaded; the server removes it with the chunk and it
 * comes back on the next check. The text only changes when the gen does (upgrade, stack, reload).
 * Labels carry a genrush:label tag; a tagged label that isn't the current one of a gen (left from before a restart,
 * or saved with a chunk anyway) is removed on start and whenever its chunk's entities load.
 */
public final class Holograms {

    private final GenRush plugin;
    private final Gens gens;
    /** gen key → its text display, and the text it shows */
    private final Map<String, UUID> shown = new HashMap<>();
    private final Map<String, String> texts = new HashMap<>();
    private final Map<UUID, String> ownerNames = new HashMap<>();
    private BukkitTask task;
    private static final NamespacedKey LABEL = new NamespacedKey("genrush", "label");

    Holograms(GenRush plugin, Gens gens) { this.plugin = plugin; this.gens = gens; }

    private ConfigurationSection cfg() { return plugin.getConfig().getConfigurationSection("holograms"); }

    private boolean enabled() { ConfigurationSection c = cfg(); return c != null && c.getBoolean("enabled", true); }

    /** (Re)starts the check; also redraws every label (after a reload). */
    void restart() {
        if (task != null) task.cancel();
        clear();
        for (World w : Bukkit.getWorlds()) cleanup(w.getEntitiesByClass(TextDisplay.class));
        if (!enabled()) return;
        long every = Math.max(5, cfg().getLong("check-ticks", 20));
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 1, every);
    }

    private void tick() {
        // labels of gens that are gone
        for (Iterator<Map.Entry<String, UUID>> it = shown.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<String, UUID> e = it.next();
            if (gens.byKey(e.getKey()) != null) continue;
            Entity d = Bukkit.getEntity(e.getValue());
            if (d != null) d.remove();
            texts.remove(e.getKey());
            it.remove();
        }
        for (Gen g : gens.all()) {
            if (!g.chunkLoaded()) { shown.remove(g.key()); texts.remove(g.key()); continue; }
            show(g);
        }
    }

    /** Spawns or updates the label of a gen. */
    void show(Gen g) {
        if (!enabled()) return;
        Tier t = plugin.tiers().get(g.tier());
        if (t == null) return;
        String text = text(g, t);
        UUID id = shown.get(g.key());
        Entity e = id == null ? null : Bukkit.getEntity(id);
        if (e instanceof TextDisplay d && d.isValid()) {
            if (!text.equals(texts.get(g.key()))) { d.text(Text.component(text)); texts.put(g.key(), text); }
            return;
        }
        Location at = g.dropLocation();
        if (at == null) return;
        ConfigurationSection c = cfg();
        at.add(0, c.getDouble("height", 0.85), 0);
        TextDisplay d = at.getWorld().spawn(at, TextDisplay.class, x -> {
            x.setPersistent(false);
            x.getPersistentDataContainer().set(LABEL, PersistentDataType.STRING, g.key());
            x.text(Text.component(text));
            x.setBillboard(Display.Billboard.CENTER);
            x.setAlignment(TextDisplay.TextAlignment.CENTER);
            x.setShadowed(c.getBoolean("shadow", true));
            x.setViewRange((float) c.getDouble("view-range", 0.3));
            x.setLineWidth(400);
            if (!c.getBoolean("background", false)) x.setBackgroundColor(Color.fromARGB(0, 0, 0, 0));
        });
        shown.put(g.key(), d.getUniqueId());
        texts.put(g.key(), text);
    }

    /** Removes a gen's label at once (picked up). */
    void remove(String key) {
        UUID id = shown.remove(key);
        texts.remove(key);
        Entity e = id == null ? null : Bukkit.getEntity(id);
        if (e != null) e.remove();
    }

    /** Removes tagged labels that aren't the current label of a gen. */
    void cleanup(java.util.Collection<? extends Entity> entities) {
        java.util.Set<UUID> current = new java.util.HashSet<>(shown.values());
        for (Entity e : entities) {
            if (!(e instanceof TextDisplay) || current.contains(e.getUniqueId())) continue;
            if (e.getPersistentDataContainer().has(LABEL, PersistentDataType.STRING)) e.remove();
        }
    }

    void clear() {
        for (UUID id : shown.values()) { Entity e = Bukkit.getEntity(id); if (e != null) e.remove(); }
        shown.clear();
        texts.clear();
    }

    private String text(Gen g, Tier t) {
        Tier n = plugin.tiers().next(t.id());
        int amount = Math.max(1, g.amount());
        double seconds = Math.max(1, plugin.getConfig().getLong("drop-interval-ticks", 100)) / 20.0;
        Map<String, String> ph = new HashMap<>();
        ph.put("name", t.name());
        ph.put("tier", String.valueOf(t.id()));
        ph.put("amount", String.valueOf(amount));
        ph.put("value", Num.fmt(t.value()));
        ph.put("total", Num.fmt(t.value() * amount));
        ph.put("per-minute", Num.fmt(t.value() * amount * 60 / seconds));
        ph.put("seconds", seconds == Math.floor(seconds) ? String.valueOf((long) seconds) : String.valueOf(seconds));
        ph.put("owner", ownerName(g.owner()));
        ph.put("next", n == null ? "&7Max" : n.name());
        ph.put("cost", n == null ? "-" : Num.fmt(t.upgradeCost() * amount));
        List<String> lines = cfg().getStringList(amount > 1 ? "stacked-lines" : "lines");
        if (lines.isEmpty()) lines = cfg().getStringList("lines");
        return Text.replace(String.join("\n", lines), ph);
    }

    private String ownerName(UUID id) {
        return ownerNames.computeIfAbsent(id, k -> {
            OfflinePlayer p = Bukkit.getOfflinePlayer(k);
            return p.getName() == null ? "?" : p.getName();
        });
    }
}
