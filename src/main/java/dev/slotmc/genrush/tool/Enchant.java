package dev.slotmc.genrush.tool;

import dev.slotmc.genrush.util.Formula;
import dev.slotmc.genrush.util.Items;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;

import java.util.List;

/**
 * One enchant of the pickaxe or the hoe (tool.yml enchants.&lt;mode&gt;.&lt;id&gt;). Formulas use {level}.
 *
 * Types:
 *  effect       a potion effect while holding the tool (effect, amplifier-formula)
 *  fortune      every block gives (1 + amount) times the items
 *  token_finder chance per block to find amount tokens
 *  merchant     chance per block to get the money of amount blocks straight away
 *  wisdom       chance per block for amount extra tool XP
 *  area         chance per block to break a shape around it (shape: layer, sphere, square, line; radius-formula)
 *  regrowth     what you break grows back amount % sooner (max 90)
 *  token_boost  every block gives amount % more Tokens
 *  experience   chance per block for amount extra player Level XP (config.yml level)
 *  key_finder   chance per block to find amount keys of key (tool.yml keys). With commands: those run instead
 *               (console, {player} {amount} {key}), for when the crate plugin gives real keys
 *  cashout      chance per block to sell the whole backpack on the spot
 */
public record Enchant(String mode, String id, String name, List<String> description, Material icon, String type,
                      int maxLevel, int unlockLevel, int startLevel, String cost, String chance, String amount,
                      String radius, String shape, String effect, String amplifier, String message,
                      String key, List<String> commands) {

    public static Enchant load(String mode, String id, ConfigurationSection c) {
        return new Enchant(mode, id, c.getString("name", id), c.getStringList("description"),
                Items.material(c.getString("icon"), Material.ENCHANTED_BOOK), c.getString("type", "fortune").toLowerCase(),
                Math.max(1, c.getInt("max-level", 100)), c.getInt("unlock-level", 1), c.getInt("start-level", 0),
                c.getString("cost-formula", "100 * 1.1^{level}"), c.getString("chance-formula", "100"),
                c.getString("amount-formula", "1"), c.getString("radius-formula", "3"), c.getString("shape", "layer").toLowerCase(),
                c.getString("effect", "speed"), c.getString("amplifier-formula", "{level} - 1"), c.getString("message", ""),
                c.getString("key", "common").toLowerCase(), c.getStringList("commands"));
    }

    public String key() { return mode + "." + id; }

    private static double eval(String f, int level) { return Formula.eval(f, "level", (double) level); }

    /** Tokens to go from level to level + 1. */
    public double cost(int level) { return Math.max(0, eval(cost, level)); }

    /** Proc chance in percent per block. */
    public double chance(int level) { return eval(chance, level); }

    public double amount(int level) { return eval(amount, level); }

    public int radius(int level) { return Math.max(1, (int) Math.round(eval(radius, level))); }

    public int amplifier(int level) { return Math.max(0, (int) Math.round(eval(amplifier, level))); }
}
