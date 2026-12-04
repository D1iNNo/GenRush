package dev.slotmc.genrush;

import dev.slotmc.genrush.gen.Gens;
import dev.slotmc.genrush.gen.Tiers;
import dev.slotmc.genrush.util.Menu;
import dev.slotmc.genrush.util.Num;
import dev.slotmc.genrush.util.Text;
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
 * GenRush: generators that drop items, sold for money (Vault). Builds every system, registers listeners
 * and commands, and runs the drop task. Other code reaches systems through {@code GenRush.get().<system>()}.
 */
public final class GenRush extends JavaPlugin {
    private static GenRush instance;

    private Database db;
    private Tiers tiers;
    private Gens gens;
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
        reloadAll();
        gens.loadAll();

        Bukkit.getPluginManager().registerEvents(gens, this);
        Bukkit.getPluginManager().registerEvents(new Menu.Listen(), this);
        Commands cmds = new Commands(this);
        for (String c : new String[]{"gens", "sell", "gensadmin"}) {
            var pc = getCommand(c);
            pc.setExecutor(cmds);
            pc.setTabCompleter(cmds);
        }
        gens.start();
    }

    @Override
    public void onDisable() {
        if (db != null) db.close();
    }

    /** Reloads config.yml and gens.yml. */
    public void reloadAll() {
        reloadConfig();
        gensCfg = YamlConfiguration.loadConfiguration(new File(getDataFolder(), "gens.yml"));
        Num.setSuffixes(getConfig().getStringList("number-suffixes"));
        tiers.load(gensCfg);
        gens.restart();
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
    public Economy eco() { return eco; }
}
