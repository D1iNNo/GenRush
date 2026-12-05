package dev.slotmc.genrush;

import dev.slotmc.genrush.tool.ToolData;
import dev.slotmc.genrush.tool.Tools;
import dev.slotmc.genrush.util.Num;
import dev.slotmc.genrush.zone.Choice;
import dev.slotmc.genrush.zone.Zone;
import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;

/**
 * PlaceholderAPI: %genrush_&lt;name&gt;% (for TAB's scoreboard and tab list). Numbers are formatted with suffixes
 * (1.5k); add _raw for the plain number (%genrush_tokens_raw%).
 *
 *   balance, tokens, level, xp, xp_needed, xp_percent (the player's Level), tool_level, tool_xp_percent, prestige, multiplier, stored, capacity, backpack (stored/capacity),
 *   gens (placed), slots, mine (ore name), farm (crop name), badge (rank badge character), group,
 *   keys (all keys), keys_<key> (one key type from tool.yml keys), collector (stored/capacity of all their Collector Hoppers), collector_stored, collectors (placed)
 */
public final class Placeholders extends PlaceholderExpansion {
    private final GenRush plugin;

    public Placeholders(GenRush plugin) { this.plugin = plugin; }

    @Override public String getIdentifier() { return "genrush"; }
    @Override public String getAuthor() { return "GensRush"; }
    @Override public String getVersion() { return plugin.getPluginMeta().getVersion(); }
    @Override public boolean persist() { return true; }

    @Override
    public String onRequest(OfflinePlayer op, String params) {
        if (op == null) return "";
        boolean raw = params.endsWith("_raw");
        String key = raw ? params.substring(0, params.length() - 4) : params;
        Tools tools = plugin.tools();
        ToolData d = tools.data(op.getUniqueId());
        Player p = op.getPlayer();
        if (key.toLowerCase().startsWith("keys_")) return num(d.keys.getOrDefault(key.substring(5).toLowerCase(), 0L), raw);
        return switch (key.toLowerCase()) {
            case "balance" -> num(plugin.eco().getBalance(op), raw);
            case "tokens" -> num(d.tokens, raw);
            case "credits" -> num(plugin.credits().get(op.getUniqueId()), raw);
            case "level" -> String.valueOf(d.playerLevel);
            case "xp" -> num(d.playerXp, raw);
            case "xp_needed" -> d.playerLevel >= plugin.levels().max() ? "-" : num(plugin.levels().needed(d.playerLevel), raw);
            case "xp_percent" -> Num.dec(plugin.levels().percent(d));
            case "tool_level" -> String.valueOf(d.level);
            case "tool_xp_percent" -> d.level >= tools.maxLevel() ? "100" : Num.dec(Math.min(100, d.xp * 100 / tools.xpNeeded(d.level)));
            case "prestige" -> String.valueOf(plugin.profiles().prestige(op.getUniqueId()));
            case "multiplier" -> p == null ? "1" : Num.dec(plugin.gens().sellMultiplier(p));
            case "stored" -> num(d.stored(), raw);
            case "capacity" -> num(tools.capacity(d), raw);
            case "backpack" -> num(d.stored(), raw) + "/" + num(tools.capacity(d), raw);
            case "gens" -> String.valueOf(plugin.gens().placed(op.getUniqueId()));
            case "slots" -> p == null ? "0" : String.valueOf(plugin.gens().slots(p));
            case "mine", "farm" -> {
                Zone z = plugin.zones().get(key.toLowerCase());
                Choice c = z == null || p == null ? null : plugin.zones().choice(p, z);
                yield c == null ? "-" : c.name();
            }
            case "collector" -> num(plugin.collector().stored(op.getUniqueId()), raw) + "/" + num(plugin.collector().capacity(op.getUniqueId()), raw);
            case "collector_stored" -> num(plugin.collector().stored(op.getUniqueId()), raw);
            case "collectors" -> String.valueOf(plugin.collector().placed(op.getUniqueId()));
            case "keys" -> num(d.keys.values().stream().mapToLong(Long::longValue).sum(), raw);
            case "badge" -> p == null ? "" : plugin.chat().badge(p);
            case "group" -> p == null ? "default" : plugin.chat().group(p);
            default -> null;
        };
    }

    private static String num(double v, boolean raw) { return raw ? String.valueOf((long) Math.floor(v)) : Num.fmt(v); }
}
