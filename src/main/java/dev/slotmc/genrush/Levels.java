package dev.slotmc.genrush;

import dev.slotmc.genrush.tool.ToolData;
import dev.slotmc.genrush.util.Formula;
import org.bukkit.Sound;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;

import java.util.Map;
import java.util.UUID;

/**
 * The player's Level (config.yml level), separate from the tool level: every block mined or farmed gives XP.
 * Shown in chat ([P0] [Level]) and needed to prestige. Saved with the player's tool data (playerLevel / playerXp).
 */
public final class Levels {
    private final GenRush plugin;

    public Levels(GenRush plugin) { this.plugin = plugin; }

    private ConfigurationSection cfg() { return plugin.getConfig().getConfigurationSection("level"); }

    public int max() { return cfg() == null ? 1000 : cfg().getInt("max", 1000); }

    /** XP to go from {@code level} to the next. */
    public double needed(int level) {
        String f = cfg() == null ? "60 * 1.07^({level} - 1)" : cfg().getString("xp-formula", "60 * 1.07^({level} - 1)");
        return Math.max(1, Formula.eval(f, "level", (double) level));
    }

    public int level(UUID id) { return plugin.tools().data(id).playerLevel; }

    public double percent(ToolData d) {
        return d.playerLevel >= max() ? 100 : Math.min(100, d.playerXp * 100 / needed(d.playerLevel));
    }

    /** XP for breaking blocks: {@code blocks} by hand plus {@code area} by area enchants (worth area-weight each). */
    public void mined(Player p, ToolData d, long blocks, long area) {
        double per = cfg() == null ? 1 : cfg().getDouble("xp-per-block", 1);
        double weight = cfg() == null ? 0.25 : cfg().getDouble("area-weight", 0.25);
        addXp(p, d, per * (blocks + area * weight));
    }

    public void addXp(Player p, ToolData d, double xp) {
        if (d.playerLevel >= max() || xp <= 0) return;
        d.playerXp += xp;
        d.dirty = true;
        int before = d.playerLevel;
        while (d.playerLevel < max() && d.playerXp >= needed(d.playerLevel)) {
            d.playerXp -= needed(d.playerLevel);
            d.playerLevel++;
        }
        if (d.playerLevel >= max()) d.playerXp = 0;
        if (d.playerLevel != before) {
            plugin.msg(p, "level-up", Map.of("level", String.valueOf(d.playerLevel)));
            p.playSound(p.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 0.5f, 1.6f);
        }
    }

    public void set(ToolData d, int level) {
        d.playerLevel = Math.max(1, Math.min(max(), level));
        d.playerXp = 0;
        d.dirty = true;
    }
}
