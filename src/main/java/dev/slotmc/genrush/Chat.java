package dev.slotmc.genrush;

import dev.slotmc.genrush.util.Text;
import io.papermc.paper.event.player.AsyncChatEvent;
import me.clip.placeholderapi.PlaceholderAPI;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextReplacementConfig;
import net.kyori.adventure.text.format.NamedTextColor;
import net.milkbowl.vault.permission.Permission;
import org.bukkit.Bukkit;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.plugin.RegisteredServiceProvider;

import java.util.HashMap;
import java.util.Map;

/**
 * Chat format (config.yml chat): the rank badge (an image from the ItemsAdder pack, font genrush:badges, picked by the
 * player's LuckPerms primary group), the prestige and Level tags, the name in the rank colour and the message.
 * PlaceholderAPI placeholders work in the format when PlaceholderAPI is installed.
 */
public final class Chat implements Listener {
    private static final String BADGE = "\u0000B", MESSAGE = "\u0000M";
    private final GenRush plugin;
    private Permission perms;

    public Chat(GenRush plugin) { this.plugin = plugin; }

    private ConfigurationSection cfg() { return plugin.getConfig().getConfigurationSection("chat"); }

    /** The player's LuckPerms primary group (through Vault), lowercase; "default" without a permission plugin. */
    public String group(Player p) {
        if (perms == null) {
            RegisteredServiceProvider<Permission> rsp = Bukkit.getServicesManager().getRegistration(Permission.class);
            if (rsp != null) perms = rsp.getProvider();
        }
        try {
            String g = perms == null ? null : perms.getPrimaryGroup(p);
            return g == null ? "default" : g.toLowerCase();
        } catch (Exception e) {
            return "default";
        }
    }

    /** chat.ranks.&lt;group&gt;, falling back to chat.ranks.default. */
    public ConfigurationSection rank(Player p) {
        ConfigurationSection ranks = cfg() == null ? null : cfg().getConfigurationSection("ranks");
        if (ranks == null) return null;
        ConfigurationSection r = ranks.getConfigurationSection(group(p));
        return r != null ? r : ranks.getConfigurationSection("default");
    }

    /** The badge character of the player's rank ("" for none). */
    public String badge(Player p) {
        ConfigurationSection r = rank(p);
        return r == null ? "" : r.getString("badge", "");
    }

    public String nameColour(Player p) {
        ConfigurationSection r = rank(p);
        return r == null ? "&7" : r.getString("color", "&7");
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onChat(AsyncChatEvent e) {
        ConfigurationSection c = cfg();
        if (c == null || !c.getBoolean("enabled", true)) return;
        Player p = e.getPlayer();
        int prestige = plugin.profiles().prestige(p.getUniqueId());
        Map<String, String> ph = new HashMap<>();
        ph.put("player", p.getName());
        ph.put("name", nameColour(p) + p.getName());
        ph.put("prestige", String.valueOf(prestige));
        ph.put("level", String.valueOf(plugin.levels().level(p.getUniqueId())));
        String format = c.getString("format", "&8[&#C77DFFP{prestige}&8] [&#4FC3F7{level}&8] {badge}{name} &8» &f{message}")
                .replace("{badge}", BADGE).replace("{message}", MESSAGE);
        format = Text.replace(format, ph);
        if (Bukkit.getPluginManager().isPluginEnabled("PlaceholderAPI")) format = PlaceholderAPI.setPlaceholders(p, format);

        String badge = badge(p);
        Component badgeC = badge.isEmpty() ? Component.empty()
                : Component.text(badge, NamedTextColor.WHITE).font(Key.key(c.getString("badge-font", "genrush:badges")))
                        .append(Component.text(" ").font(Key.key("minecraft:default")));
        Component full = Text.component(format)
                .replaceText(TextReplacementConfig.builder().matchLiteral(BADGE).replacement(badgeC).build());
        e.renderer((source, displayName, message, viewer) ->
                full.replaceText(TextReplacementConfig.builder().matchLiteral(MESSAGE).replacement(message).build()));
    }
}
