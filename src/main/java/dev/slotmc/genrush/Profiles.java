package dev.slotmc.genrush;

import dev.slotmc.genrush.util.Formula;
import dev.slotmc.genrush.util.Menu;
import dev.slotmc.genrush.util.Num;
import org.bukkit.Bukkit;
import org.bukkit.Sound;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.StringJoiner;
import java.util.UUID;

/**
 * Per-player profile: prestige and the ore / crop chosen in each zone (/mine, /farm).
 * Prestige only unlock things (better ores and crops) and add a sell bonus; nothing is reset.
 */
public final class Profiles {
    private final GenRush plugin;
    private final Map<UUID, Integer> prestige = new HashMap<>();
    private final Map<UUID, Map<String, String>> choices = new HashMap<>();

    public Profiles(GenRush plugin) { this.plugin = plugin; }

    public void loadAll() {
        for (Map.Entry<UUID, Object[]> e : plugin.db().loadProfiles().entrySet()) {
            prestige.put(e.getKey(), (Integer) e.getValue()[0]);
            Map<String, String> c = new LinkedHashMap<>();
            String raw = (String) e.getValue()[1];
            if (raw != null) for (String part : raw.split(";")) {
                int eq = part.indexOf('=');
                if (eq > 0) c.put(part.substring(0, eq), part.substring(eq + 1));
            }
            choices.put(e.getKey(), c);
        }
    }

    public int prestige(UUID id) { return prestige.getOrDefault(id, 0); }

    public String choice(UUID id, String zone) { return choices.getOrDefault(id, Map.of()).get(zone); }

    public void setChoice(UUID id, String zone, String choice) {
        choices.computeIfAbsent(id, k -> new LinkedHashMap<>()).put(zone, choice);
        save(id);
    }

    public void setPrestige(UUID id, int n) {
        prestige.put(id, Math.max(0, n));
        save(id);
    }

    private void save(UUID id) {
        StringJoiner j = new StringJoiner(";");
        for (Map.Entry<String, String> e : choices.getOrDefault(id, Map.of()).entrySet()) j.add(e.getKey() + "=" + e.getValue());
        plugin.db().saveProfile(id, prestige(id), j.toString());
    }

    // ------------------------------------------------------------------ prestige

    private ConfigurationSection cfg() { return plugin.getConfig().getConfigurationSection("prestige"); }

    public int maxPrestige() { return cfg() == null ? 100 : cfg().getInt("max", 100); }

    /** Sell bonus from prestige: prestige × prestige.sell-bonus (0.05 = +5% each). */
    public double sellBonus(UUID id) { return prestige(id) * (cfg() == null ? 0.05 : cfg().getDouble("sell-bonus", 0.05)); }

    /** Price of the next prestige. */
    public double cost(UUID id) {
        return Formula.eval(cfg() == null ? "50000 * 3^{prestige}" : cfg().getString("cost-formula", "50000 * 3^{prestige}"),
                "prestige", (double) prestige(id));
    }

    /** Level needed for the next prestige (prestige 1 needs 10, then +5 each by default). */
    public int levelNeeded(UUID id) {
        return (int) Math.round(Formula.eval(cfg() == null ? "10 + 5 * {prestige}" : cfg().getString("level-formula", "10 + 5 * {prestige}"),
                "prestige", (double) prestige(id)));
    }

    public Map<String, String> ph(Player p) {
        UUID id = p.getUniqueId();
        int r = prestige(id);
        Map<String, String> ph = new HashMap<>();
        ph.put("player", p.getName());
        ph.put("prestige", String.valueOf(r));
        ph.put("next", String.valueOf(r + 1));
        ph.put("cost", r >= maxPrestige() ? "&7Max" : Num.fmt(cost(id)));
        ph.put("bonus", Num.dec(sellBonus(id) * 100));
        ph.put("next_bonus", Num.dec((r + 1) * (cfg() == null ? 0.05 : cfg().getDouble("sell-bonus", 0.05)) * 100));
        ph.put("unlocks", plugin.zones().unlocksAt(r + 1));
        ph.put("balance", Num.fmt(plugin.eco().getBalance(p)));
        ph.put("level", String.valueOf(plugin.levels().level(id)));
        ph.put("auto", plugin.tools().data(id).autoPrestige ? plugin.getConfig().getString("prestige.words.on", "&aOn")
                : plugin.getConfig().getString("prestige.words.off", "&cOff"));
        ph.put("level_needed", r >= maxPrestige() ? "-" : String.valueOf(levelNeeded(id)));
        return ph;
    }

    public void openMenu(Player p) {
        new Menu(cfg() == null ? null : cfg().getConfigurationSection("menu"), ph(p)).open(p);
    }

    /** Everything a prestige needs is there (not max, Level, money). */
    public boolean canPrestige(Player p) {
        UUID id = p.getUniqueId();
        return prestige(id) < maxPrestige() && plugin.levels().level(id) >= levelNeeded(id) && plugin.eco().has(p, cost(id));
    }

    public void toggleAuto(Player p) {
        if (!p.hasPermission("genrush.autoprestige")) { plugin.msg(p, "autoprestige-no-permission"); return; }
        var d = plugin.tools().data(p);
        d.autoPrestige = !d.autoPrestige;
        d.dirty = true;
        plugin.msg(p, d.autoPrestige ? "autoprestige-on" : "autoprestige-off");
        if (d.autoPrestige && canPrestige(p)) prestige(p);
    }

    /** /autoprestige: every prestige.auto-check-seconds, players with it on prestige once if they can. */
    public void start() {
        long every = Math.max(1, cfg() == null ? 2 : cfg().getLong("auto-check-seconds", 2)) * 20;
        Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            for (Player p : Bukkit.getOnlinePlayers())
                if (plugin.tools().data(p).autoPrestige && p.hasPermission("genrush.autoprestige") && canPrestige(p)) prestige(p);
        }, every, every);
    }

    public void prestige(Player p) {
        UUID id = p.getUniqueId();
        if (prestige(id) >= maxPrestige()) { plugin.msg(p, "prestige-max"); return; }
        int need = levelNeeded(id);
        if (plugin.levels().level(id) < need) {
            plugin.msg(p, "prestige-level", Map.of("level", String.valueOf(need), "current", String.valueOf(plugin.levels().level(id))));
            return;
        }
        double cost = cost(id);
        if (!plugin.eco().has(p, cost)) { plugin.msg(p, "not-enough", Map.of("cost", Num.fmt(cost))); return; }
        plugin.eco().withdrawPlayer(p, cost);
        setPrestige(id, prestige(id) + 1);
        Map<String, String> ph = ph(p);
        ph.put("prestige", String.valueOf(prestige(id)));
        ph.put("unlocks", plugin.zones().unlocksAt(prestige(id)));
        plugin.msg(p, "prestiged", ph);
        p.playSound(p.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 0.7f, 1.2f);
    }
}
