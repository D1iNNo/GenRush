package dev.slotmc.genrush;

import dev.slotmc.genrush.build.Schematic;
import dev.slotmc.genrush.gen.Gens;
import dev.slotmc.genrush.gen.Tiers.Tier;
import dev.slotmc.genrush.util.Menu;
import dev.slotmc.genrush.util.Num;
import dev.slotmc.genrush.tool.ToolData;
import dev.slotmc.genrush.tool.Tools;
import dev.slotmc.genrush.util.Text;
import dev.slotmc.genrush.zone.Zone;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * /gens [buy|slots|upgradeall], /sell, /mine, /farm, /prestige, /spawn and /gensadmin.
 * The /gens menu is config.yml menu: its buttons just run these commands.
 */
public final class Commands implements TabExecutor {
    private final GenRush plugin;

    public Commands(GenRush plugin) { this.plugin = plugin; }

    @Override
    public boolean onCommand(CommandSender s, Command cmd, String label, String[] a) {
        switch (cmd.getName().toLowerCase()) {
            case "sell" -> { if (player(s) instanceof Player p) plugin.gens().sell(p); }
            case "gens" -> gens(s, a);
            case "gensadmin" -> admin(s, a);
            case "mine", "farm" -> zone(s, cmd.getName().toLowerCase(), a);
            case "prestige" -> {
                if (!(player(s) instanceof Player p)) break;
                if (a.length > 0 && a[0].equalsIgnoreCase("confirm")) { plugin.profiles().prestige(p); plugin.profiles().openMenu(p); }
                else plugin.profiles().openMenu(p);
            }
            case "spawn" -> { if (player(s) instanceof Player p) plugin.spawn().teleport(p); }
            case "pickaxe" -> {
                if (!(player(s) instanceof Player p)) break;
                if (a.length > 0 && a[0].equalsIgnoreCase("switch")) {
                    String mode = a.length > 1 && Tools.MODES.contains(a[1].toLowerCase()) ? a[1].toLowerCase() : null;
                    plugin.tools().switchMode(p, mode);
                }
                plugin.toolMenus().open(p);
            }
            case "backpack" -> {
                if (!(player(s) instanceof Player p)) break;
                if (a.length > 0 && a[0].equalsIgnoreCase("upgrade")) plugin.tools().upgradeBackpack(p);
                else plugin.toolMenus().openBackpack(p);
            }
            case "keys" -> {
                if (a.length > 0) {
                    OfflinePlayer op = Bukkit.getOfflinePlayerIfCached(a[0]);
                    if (op == null) { plugin.msg(s, "player-not-found", Map.of("player", a[0])); break; }
                    plugin.tools().showKeys(s, plugin.tools().data(op.getUniqueId()), String.valueOf(op.getName()));
                } else if (player(s) instanceof Player p) plugin.tools().showKeys(p, plugin.tools().data(p), p.getName());
            }
            case "collector" -> {
                if (!(player(s) instanceof Player p)) break;
                if (a.length > 0 && a[0].equalsIgnoreCase("buy")) plugin.collector().buy(p);
                else plugin.collector().info(p, p);
            }
            case "store" -> {
                if (!(player(s) instanceof Player p)) break;
                if (a.length > 0) plugin.store().openCategory(p, a[0].toLowerCase());
                else plugin.store().open(p);
            }
            case "credits" -> {
                if (a.length > 0) {
                    OfflinePlayer op = Bukkit.getOfflinePlayerIfCached(a[0]);
                    if (op == null) { plugin.msg(s, "player-not-found", Map.of("player", a[0])); break; }
                    plugin.msg(s, "credits-other", Map.of("player", String.valueOf(op.getName()), "credits", Num.commas(plugin.credits().get(op.getUniqueId()))));
                } else if (player(s) instanceof Player p) plugin.msg(p, "credits", Map.of("credits", Num.commas(plugin.credits().get(p.getUniqueId()))));
            }
            case "link" -> { if (player(s) instanceof Player p) plugin.discord().link(p); }
            case "island" -> island(s, a);
            case "unlink" -> { if (player(s) instanceof Player p) plugin.discord().unlink(p); }
            case "discord" -> plugin.msg(s, "discord-invite", Map.of("invite", plugin.getConfig().getString("discord.invite", "")));
            case "autoprestige" -> { if (player(s) instanceof Player p) plugin.profiles().toggleAuto(p); }
            case "autosell" -> { if (player(s) instanceof Player p) plugin.tools().toggleAutosell(p); }
            case "tokens" -> {
                if (a.length > 0) {
                    OfflinePlayer op = Bukkit.getOfflinePlayerIfCached(a[0]);
                    if (op == null) { plugin.msg(s, "player-not-found", Map.of("player", a[0])); break; }
                    plugin.tools().msg(s, "tokens-other", Map.of("player", String.valueOf(op.getName()),
                            "tokens", Num.fmt(plugin.tools().data(op.getUniqueId()).tokens)));
                } else if (player(s) instanceof Player p) plugin.tools().msg(p, "tokens", Map.of("tokens", Num.fmt(plugin.tools().data(p).tokens)));
            }
        }
        return true;
    }

    /** /mine and /farm: the choice menu, or "tp" to go there. The command name is the zone id in zones.yml. */
    private void zone(CommandSender s, String id, String[] a) {
        if (!(player(s) instanceof Player p)) return;
        Zone z = plugin.zones().get(id);
        if (z == null) { Text.send(p, "&cThere is no " + id + " yet."); return; }
        plugin.zones().use(p, z);   // a field shared by the mine and the farm shows this one
        if (a.length > 0 && a[0].equalsIgnoreCase("tp")) plugin.zones().teleport(p, z);
        else plugin.zones().openMenu(p, z);
    }

    /** /island (/is): home or a new island, sethome, invite, accept, kick, leave, info, delete; admins: tp. */
    private void island(CommandSender s, String[] a) {
        if (!(player(s) instanceof Player p)) return;
        var is = plugin.islands();
        String sub = a.length == 0 ? "menu" : a[0].toLowerCase();
        String arg = a.length > 1 ? a[1] : null;
        switch (sub) {
            case "menu" -> is.openMenu(p);
            case "home", "go", "create" -> is.home(p);
            case "members" -> is.openMembers(p);
            case "quit" -> is.quit(p);
            case "sethome" -> is.setHome(p);
            case "invite" -> { if (arg == null) plugin.msg(p, "island-invite-how"); else is.invite(p, arg); }
            case "accept", "join" -> is.accept(p);
            case "kick", "remove" -> { if (arg == null) plugin.msg(p, "island-usage"); else is.kick(p, arg); }
            case "leave" -> is.leave(p);
            case "info" -> is.info(p, is.of(p.getUniqueId()));
            case "delete" -> is.delete(p, arg != null && arg.equalsIgnoreCase("confirm"));
            case "tp" -> {
                if (p.hasPermission("genrush.admin") && arg != null) is.adminTp(p, arg);
                else plugin.msg(p, "island-usage");
            }
            default -> plugin.msg(p, "island-usage");
        }
    }

    private Player player(CommandSender s) {
        if (s instanceof Player p) return p;
        plugin.msg(s, "players-only");
        return null;
    }

    private void gens(CommandSender s, String[] a) {
        if (!(player(s) instanceof Player p)) return;
        Gens g = plugin.gens();
        String sub = a.length == 0 ? "" : a[0].toLowerCase();
        switch (sub) {
            case "buy" -> buyGen(p, a.length > 1 ? parse(a[1], 1) : 1);
            case "slots" -> g.buySlots(p);
            case "upgradeall" -> g.upgradeAll(p);
            default -> new Menu(plugin.getConfig().getConfigurationSection("menu"), ph(p)).open(p);
        }
    }

    /** Placeholders for the /gens menu and messages. */
    public Map<String, String> ph(Player p) {
        Gens g = plugin.gens();
        Tier first = plugin.tiers().first();
        Map<String, String> ph = new HashMap<>();
        ph.put("player", p.getName());
        ph.put("placed", String.valueOf(g.placed(p.getUniqueId())));
        ph.put("slots", String.valueOf(g.slots(p)));
        ph.put("slot_step", String.valueOf(g.slotStep()));
        ph.put("slot_cost", g.bought(p.getUniqueId()) >= g.maxBought() ? "&7Max" : Num.fmt(g.slotCost(p.getUniqueId())));
        ph.put("gen_cost", Num.fmt(plugin.getConfig().getDouble("shop.gen-cost", 100)));
        ph.put("first_gen", first == null ? "-" : first.name());
        ph.put("multiplier", Num.dec(g.sellMultiplier(p)));
        ph.put("prestige", String.valueOf(plugin.profiles().prestige(p.getUniqueId())));
        ph.put("balance", Num.fmt(plugin.eco().getBalance(p)));
        ph.put("collector", Num.commas(plugin.collector().stored(p.getUniqueId())) + "&7/&f" + Num.commas(plugin.collector().capacity(p.getUniqueId())));
        ph.put("collectors", String.valueOf(plugin.collector().placed(p.getUniqueId())));
        ph.put("collector_max", String.valueOf(plugin.collector().max()));
        ph.put("collector_cost", Num.fmt(plugin.getConfig().getDouble("collector.cost", 25000)));
        return ph;
    }

    private void buyGen(Player p, int amount) {
        Tier first = plugin.tiers().first();
        if (first == null) return;
        amount = Math.max(1, Math.min(64, amount));
        double cost = plugin.getConfig().getDouble("shop.gen-cost", 100) * amount;
        if (!plugin.eco().has(p, cost)) { plugin.msg(p, "not-enough", Map.of("cost", Num.fmt(cost))); return; }
        plugin.eco().withdrawPlayer(p, cost);
        give(p, first, amount);
        plugin.msg(p, "bought-gen", Map.of("amount", String.valueOf(amount), "name", first.name(), "cost", Num.fmt(cost)));
    }

    private void give(Player p, Tier t, int amount) {
        for (ItemStack left : p.getInventory().addItem(plugin.tiers().genItem(t, amount)).values())
            p.getWorld().dropItemNaturally(p.getLocation(), left);
    }

    private void admin(CommandSender s, String[] a) {
        String sub = a.length == 0 ? "" : a[0].toLowerCase();
        switch (sub) {
            case "reload" -> { plugin.reloadAll(); Text.send(s, "&aGensRush reloaded (" + plugin.tiers().count() + " tiers)."); }
            case "give" -> {
                if (a.length < 3) { Text.send(s, "&cUsage: /gensadmin give <player> <tier> [amount]"); return; }
                Player p = Bukkit.getPlayerExact(a[1]);
                if (p == null) { plugin.msg(s, "player-not-found", Map.of("player", a[1])); return; }
                Tier t = plugin.tiers().get(parse(a[2], -1));
                if (t == null) { Text.send(s, "&cUnknown tier " + a[2] + " (1-" + plugin.tiers().count() + ")."); return; }
                int n = a.length > 3 ? Math.max(1, parse(a[3], 1)) : 1;
                give(p, t, n);
                Text.done(s, "&aGave " + p.getName() + " " + n + "x " + t.name() + "&a.");
            }
            case "setslots" -> {
                if (a.length < 3) { Text.send(s, "&cUsage: /gensadmin setslots <player> <bought slots>"); return; }
                OfflinePlayer op = Bukkit.getOfflinePlayerIfCached(a[1]);
                if (op == null) { plugin.msg(s, "player-not-found", Map.of("player", a[1])); return; }
                plugin.gens().setBought(op.getUniqueId(), parse(a[2], 0));
                Text.done(s, "&a" + op.getName() + " now has " + parse(a[2], 0) + " bought slots.");
            }
            case "prestige" -> {
                if (a.length < 3) { Text.send(s, "&cUsage: /gensadmin prestige <player> <amount>"); return; }
                OfflinePlayer op = Bukkit.getOfflinePlayerIfCached(a[1]);
                if (op == null) { plugin.msg(s, "player-not-found", Map.of("player", a[1])); return; }
                plugin.profiles().setPrestige(op.getUniqueId(), parse(a[2], 0));
                Text.done(s, "&a" + op.getName() + " now has " + parse(a[2], 0) + " prestige.");
            }
            case "setspawn" -> {
                if (!(player(s) instanceof Player p)) return;
                plugin.spawn().set(p.getLocation());
                Text.send(s, "&aSpawn set here.");
            }
            case "zone" -> {
                Zone z = a.length > 2 ? plugin.zones().get(a[2]) : null;
                if (a.length < 3 || z == null || !a[1].equalsIgnoreCase("scan")) {
                    Text.send(s, "&cUsage: /gensadmin zone scan <" + String.join("|", zoneIds()) + "> [reset]");
                    return;
                }
                plugin.zones().scan(s, z, a.length > 3 && a[3].equalsIgnoreCase("reset"));
            }
            case "paste" -> paste(s, a);
            case "tokens", "level", "toollevel" -> {
                if (a.length < 3) { Text.send(s, "&cUsage: /gensadmin " + sub + " <player> <amount>" + (sub.equals("tokens") ? " &7(+n / -n adds)" : "")); return; }
                OfflinePlayer op = Bukkit.getOfflinePlayerIfCached(a[1]);
                if (op == null) { plugin.msg(s, "player-not-found", Map.of("player", a[1])); return; }
                ToolData d = plugin.tools().data(op.getUniqueId());
                double n = Num.parse(a[2]);
                if (sub.equals("tokens")) d.tokens = Math.max(0, a[2].startsWith("+") || a[2].startsWith("-") ? d.tokens + n : n);
                else if (sub.equals("level")) plugin.levels().set(d, (int) n);
                else { d.level = (int) Math.max(1, Math.min(plugin.tools().maxLevel(), n)); d.xp = 0; }
                d.dirty = true;
                if (op.getPlayer() != null) plugin.tools().refresh(op.getPlayer());
                Text.done(s, "&a" + op.getName() + " now has " + (sub.equals("tokens") ? Num.fmt(d.tokens) + " Tokens." : sub.equals("level") ? "level " + d.playerLevel + "." : "tool level " + d.level + "."));
            }
            case "credits" -> {
                // Tebex runs: gensadmin credits give {username} <amount>. Works for anyone who has joined before.
                if (a.length < 4 || !List.of("give", "take", "set").contains(a[1].toLowerCase())) {
                    Text.send(s, "&cUsage: /gensadmin credits <give|take|set> <player> <amount>");
                    return;
                }
                OfflinePlayer op = Bukkit.getPlayerExact(a[2]);
                if (op == null) op = Bukkit.getOfflinePlayerIfCached(a[2]);
                if (op == null) { plugin.msg(s, "player-not-found", Map.of("player", a[2])); return; }
                long n = (long) Math.max(0, Num.parse(a[3]));
                var c = plugin.credits();
                switch (a[1].toLowerCase()) {
                    case "give" -> c.give(op.getUniqueId(), n);
                    case "take" -> c.set(op.getUniqueId(), c.get(op.getUniqueId()) - n);
                    default -> c.set(op.getUniqueId(), n);
                }
                plugin.getLogger().info("Credits: " + a[1].toLowerCase() + " " + n + " " + op.getName() + " (by " + s.getName() + "), now " + c.get(op.getUniqueId()));
                if (a[1].equalsIgnoreCase("give") && op.getPlayer() != null)
                    plugin.msg(op.getPlayer(), "credits-received", Map.of("amount", Num.commas(n), "credits", Num.commas(c.get(op.getUniqueId()))));
                Text.done(s, "&a" + op.getName() + " now has " + Num.commas(c.get(op.getUniqueId())) + " Credits.");
            }
            case "collector" -> {
                if (a.length < 2) { Text.send(s, "&cUsage: /gensadmin collector <player> [amount] [upgrades]"); return; }
                Player p = Bukkit.getPlayerExact(a[1]);
                if (p == null) { plugin.msg(s, "player-not-found", Map.of("player", a[1])); return; }
                int n = a.length > 2 ? Math.max(1, parse(a[2], 1)) : 1, up = a.length > 3 ? Math.max(0, parse(a[3], 0)) : 0;
                plugin.collector().give(p, up, n);
                Text.done(s, "&aGave " + p.getName() + " " + n + "x Collector Hopper (" + up + " upgrades).");
            }
            case "tool" -> {
                Player p = a.length > 1 ? Bukkit.getPlayerExact(a[1]) : s instanceof Player self ? self : null;
                if (p == null) { plugin.msg(s, "player-not-found", Map.of("player", a.length > 1 ? a[1] : "?")); return; }
                plugin.tools().give(p);
                Text.done(s, "&aGave " + p.getName() + " their tool.");
            }
            default -> Text.send(s, "&b/gensadmin give <player> <tier> [amount]&7, &bsetslots <player> <amount>&7, &bprestige <player> <amount>&7, "
                    + "&btokens <player> <amount>&7, &blevel <player> <level>&7, &btoollevel <player> <level>&7, &btool [player]&7, &bcollector <player> [amount] [upgrades]&7, &bcredits <give|take|set> <player> <amount>&7, "
                    + "&bsetspawn&7, &bzone scan <zone> [reset]&7, &bpaste <file> <x> <y> <z> [world] [air]&7, &breload");
        }
    }

    /**
     * /gensadmin paste &lt;file in plugins/GenRush/builds&gt; &lt;x&gt; &lt;y&gt; &lt;z&gt; [world] [air]: pastes a .schem, min corner at
     * x y z. "air" also clears blocks where the build has air (re-pasting a changed build).
     */
    private void paste(CommandSender s, String[] a) {
        if (a.length == 2 && a[1].equalsIgnoreCase("status")) {
            Text.send(s, plugin.paster().busy() ? "&7Pasting: " + Math.round(plugin.paster().progress() * 100) + "%" : "&7Nothing is being pasted.");
            return;
        }
        if (a.length < 5) { Text.send(s, "&cUsage: /gensadmin paste <file> <x> <y> <z> [world] [air]&7, &c/gensadmin paste status"); return; }
        if (plugin.paster().busy()) { Text.send(s, "&cStill pasting (" + Math.round(plugin.paster().progress() * 100) + "%)."); return; }
        File f = new File(plugin.getDataFolder(), "builds/" + a[1] + (a[1].endsWith(".schem") ? "" : ".schem"));
        World w = a.length > 5 ? Bukkit.getWorld(a[5]) : s instanceof Player p ? p.getWorld() : Bukkit.getWorlds().get(0);
        boolean air = a.length > 6 && a[6].equalsIgnoreCase("air");
        if (w == null) { Text.send(s, "&cUnknown world."); return; }
        Schematic sch;
        try { sch = Schematic.load(f); } catch (Exception e) { Text.send(s, "&cCould not read " + f.getName() + ": " + e.getMessage()); return; }
        int x = parse(a[2], 0), y = parse(a[3], 0), z = parse(a[4], 0);
        Text.send(s, "&7Pasting " + f.getName() + " (" + sch.width + "x" + sch.height + "x" + sch.length + ") at " + x + " " + y + " " + z + "...");
        long start = System.currentTimeMillis();
        plugin.paster().submit(w, sch, x, y, z, air, () -> {
            String done = "Pasted " + f.getName() + " in " + (System.currentTimeMillis() - start) / 1000 + "s.";
            plugin.getLogger().info(done);
            if (s instanceof Player) Text.send(s, "&a" + done);
        });
    }

    private List<String> zoneIds() {
        List<String> ids = new ArrayList<>();
        for (Zone z : plugin.zones().all()) ids.add(z.id);
        return ids;
    }

    private static int parse(String s, int def) {
        try { return Integer.parseInt(s); } catch (NumberFormatException e) { return def; }
    }

    @Override
    public List<String> onTabComplete(CommandSender s, Command cmd, String label, String[] a) {
        List<String> out = new ArrayList<>();
        String name = cmd.getName().toLowerCase();
        if (name.equals("gens") && a.length == 1) out.addAll(List.of("buy", "slots", "upgradeall"));
        if ((name.equals("mine") || name.equals("farm")) && a.length == 1) out.add("tp");
        if (name.equals("pickaxe") && a.length == 1) out.add("switch");
        if (name.equals("pickaxe") && a.length == 2 && a[0].equalsIgnoreCase("switch")) out.addAll(Tools.MODES);
        if (name.equals("backpack") && a.length == 1) out.add("upgrade");
        if (name.equals("collector") && a.length == 1) out.add("buy");
        if (name.equals("store") && a.length == 1) out.addAll(plugin.store().categories());
        if (name.equals("sell") && a.length == 1) out.add("all");
        if (name.equals("island")) {
            if (a.length == 1) out.addAll(List.of("home", "members", "sethome", "invite", "accept", "kick", "leave", "info", "delete"));
            else if (a.length == 2 && a[0].equalsIgnoreCase("invite")) return null;
            else if (a.length == 2 && a[0].equalsIgnoreCase("kick") && s instanceof Player p) out.addAll(plugin.islands().memberNames(p));
        }
        if ((name.equals("tokens") || name.equals("keys")) && a.length == 1) return null;
        if (name.equals("gensadmin")) {
            if (a.length == 1) out.addAll(List.of("give", "setslots", "prestige", "tokens", "level", "toollevel", "tool", "collector", "credits", "setspawn", "zone", "paste", "reload"));
            else if (a.length == 2 && a[0].equalsIgnoreCase("zone")) out.add("scan");
            else if (a.length == 3 && a[0].equalsIgnoreCase("zone")) out.addAll(zoneIds());
            else if (a.length == 2 && a[0].equalsIgnoreCase("paste")) {
                String[] files = new File(plugin.getDataFolder(), "builds").list((d, n) -> n.endsWith(".schem"));
                if (files != null) for (String f : files) out.add(f.substring(0, f.length() - 6));
            }
            else if (a.length == 2) return null;
            else if (a.length == 3 && a[0].equalsIgnoreCase("give")) for (Tier t : plugin.tiers().all()) out.add(String.valueOf(t.id()));
        }
        String last = a.length == 0 ? "" : a[a.length - 1].toLowerCase();
        out.removeIf(x -> !x.toLowerCase().startsWith(last));
        return out;
    }
}
