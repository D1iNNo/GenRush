package dev.slotmc.genrush;

import com.github.retrooper.packetevents.PacketEvents;
import dev.slotmc.genrush.build.Paster;
import dev.slotmc.genrush.gen.Collector;
import dev.slotmc.genrush.discord.DiscordBridge;
import dev.slotmc.genrush.island.Islands;
import dev.slotmc.genrush.store.Credits;
import dev.slotmc.genrush.store.Store;
import dev.slotmc.genrush.gen.Gens;
import dev.slotmc.genrush.gen.Tiers;
import dev.slotmc.genrush.tool.ToolMenus;
import dev.slotmc.genrush.tool.Tools;
import dev.slotmc.genrush.util.Menu;
import dev.slotmc.genrush.util.Num;
import dev.slotmc.genrush.util.Text;
import dev.slotmc.genrush.zone.ZonePackets;
import dev.slotmc.genrush.zone.Zones;
import net.milkbowl.vault.economy.Economy;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.RegisteredServiceProvider;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.util.Map;

/**
 * GenRush: generators that drop items, sold for money (Vault), plus the packet-based mine and farm (zones)
 * and prestige. Builds every system, registers listeners and commands, and runs the tasks.
 * Other code reaches systems through {@code GenRush.get().<system>()}.
 */
public final class GenRush extends JavaPlugin {
    private static GenRush instance;

    private Database db;
    private Tiers tiers;
    private Gens gens;
    private Profiles profiles;
    private Zones zones;
    private Spawn spawn;
    private Chat chat;
    private Levels levels;
    private Collector collector;
    private Credits credits;
    private Store store;
    private DiscordBridge discord;
    private Islands islands;
    private Tools tools;
    private ToolMenus toolMenus;
    private final Paster paster = new Paster();
    private ZonePackets packets;
    private Economy eco;
    private FileConfiguration gensCfg;

    public static GenRush get() { return instance; }

    @Override
    public void onEnable() {
        instance = this;
        saveDefaultConfig();
        if (!new File(getDataFolder(), "gens.yml").exists()) saveResource("gens.yml", false);

        RegisteredServiceProvider<Economy> rsp = Bukkit.getServicesManager().getRegistration(Economy.class);
        if (rsp == null) {
            getLogger().severe("No Vault economy found (install Vault and an economy plugin such as EssentialsX). Disabling.");
            Bukkit.getPluginManager().disablePlugin(this);
            return;
        }
        eco = rsp.getProvider();

        db = new Database(this);
        tiers = new Tiers();
        gens = new Gens(this);
        profiles = new Profiles(this);
        zones = new Zones(this);
        spawn = new Spawn(this);
        tools = new Tools(this);
        chat = new Chat(this);
        levels = new Levels(this);
        collector = new Collector(this);
        credits = new Credits(this);
        store = new Store(this);
        discord = new DiscordBridge(this);
        islands = new Islands(this);
        toolMenus = new ToolMenus(this);
        reloadAll();
        gens.loadAll();
        profiles.loadAll();
        tools.loadAll();
        collector.loadAll();
        credits.loadAll();
        islands.loadAll();

        Bukkit.getPluginManager().registerEvents(gens, this);
        Bukkit.getPluginManager().registerEvents(zones, this);
        Bukkit.getPluginManager().registerEvents(spawn, this);
        Bukkit.getPluginManager().registerEvents(tools, this);
        Bukkit.getPluginManager().registerEvents(chat, this);
        Bukkit.getPluginManager().registerEvents(collector, this);
        Bukkit.getPluginManager().registerEvents(discord, this);
        Bukkit.getPluginManager().registerEvents(islands, this);
        if (Bukkit.getPluginManager().isPluginEnabled("PlaceholderAPI")) new Placeholders(this).register();
        Bukkit.getPluginManager().registerEvents(new Menu.Listen(), this);
        packets = new ZonePackets(this);
        PacketEvents.getAPI().getEventManager().registerListener(packets);
        Commands cmds = new Commands(this);
        for (String c : new String[]{"gens", "sell", "gensadmin", "mine", "farm", "prestige", "spawn", "pickaxe", "backpack", "autosell", "tokens", "keys", "autoprestige", "collector", "store", "credits", "link", "unlink", "discord", "island"}) {
            var pc = getCommand(c);
            pc.setExecutor(cmds);
            pc.setTabCompleter(cmds);
        }
        gens.start();
        discord.start();
        islands.start();
        zones.start();
        spawn.start();
        profiles.start();
        tools.start();
        for (var p : Bukkit.getOnlinePlayers()) tools.give(p);
        Bukkit.getScheduler().runTaskTimer(this, paster::tick, 1, 1);
    }

    @Override
    public void onDisable() {
        if (discord != null) discord.stop();
        if (gens != null) gens.stop();
        if (packets != null) PacketEvents.getAPI().getEventManager().unregisterListener(packets);
        if (tools != null) tools.saveDirty();
        if (collector != null) collector.saveDirty();
        if (db != null) db.close();
    }

    /** Reloads config.yml, gens.yml, zones.yml, tool.yml and store.yml, and reconnects to the Discord bot. */
    public void reloadAll() {
        reloadConfig();
        gensCfg = YamlConfiguration.loadConfiguration(new File(getDataFolder(), "gens.yml"));
        Num.setSuffixes(getConfig().getStringList("number-suffixes"));
        tiers.load(gensCfg);
        gens.restart();
        zones.load();
        tools.load();
        store.load();
        if (discord != null) discord.restart();
        if (islands != null) islands.reload();
        paster.setPerTick(getConfig().getInt("paste-blocks-per-tick", 60000));
    }

    /** Sends config.yml messages.&lt;key&gt; with the prefix and placeholders. */
    public void msg(CommandSender to, String key, Map<String, String> ph) {
        String m = getConfig().getString("messages." + key);
        if (m == null || m.isEmpty()) return;
        Text.send(to, Text.replace(getConfig().getString("messages.prefix", "") + m, ph));
    }

    public void msg(CommandSender to, String key) { msg(to, key, Map.of()); }

    public Database db() { return db; }
    public Tiers tiers() { return tiers; }
    public Gens gens() { return gens; }
    public Profiles profiles() { return profiles; }
    public Zones zones() { return zones; }
    public Spawn spawn() { return spawn; }
    public Tools tools() { return tools; }
    public Chat chat() { return chat; }
    public Levels levels() { return levels; }
    public Collector collector() { return collector; }
    public Credits credits() { return credits; }
    public Store store() { return store; }
    public DiscordBridge discord() { return discord; }
    public Islands islands() { return islands; }
    public ToolMenus toolMenus() { return toolMenus; }
    public Paster paster() { return paster; }
    public Economy eco() { return eco; }
}
