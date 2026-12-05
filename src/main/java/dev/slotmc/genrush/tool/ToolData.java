package dev.slotmc.genrush.tool;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

/** Everything saved about one player's tool, plus their Level (stored as JSON in gens.db tools). The item itself is only a display. */
public final class ToolData {
    /** Tool level (unlocks enchants). */
    public int level = 1;
    public double xp;
    public double tokens;
    /** "pickaxe" or "hoe". */
    public String mode = "pickaxe";
    /** "pickaxe.fortune" → level. */
    public Map<String, Integer> enchants = new HashMap<>();
    public boolean autosell;
    /** /autoprestige: prestige by itself once the Level and money are there. */
    public boolean autoPrestige;
    /** Backpack size upgrades bought. */
    public int upgrades;
    /** "mine:diamond" → amount. */
    public Map<String, Long> backpack = new LinkedHashMap<>();
    /** Keys found by Key Finder enchants: key id (tool.yml keys) → amount. Kept until crates take them. */
    public Map<String, Long> keys = new LinkedHashMap<>();

    /** The player's Level (config.yml level, gates prestige), separate from the tool level. */
    public int playerLevel = 1;
    public double playerXp;

    public transient boolean dirty;
    /** The item's lore shows old numbers (XP, tokens): redrawn every few seconds. */
    public transient boolean loreDirty;

    public int enchant(String mode, String id) { return enchants.getOrDefault(mode + "." + id, 0); }

    public long stored() {
        long n = 0;
        for (long v : backpack.values()) n += v;
        return n;
    }
}
