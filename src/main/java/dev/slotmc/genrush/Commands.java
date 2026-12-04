package dev.slotmc.genrush;

import dev.slotmc.genrush.gen.Gens;
import dev.slotmc.genrush.gen.Tiers.Tier;
import dev.slotmc.genrush.util.Menu;
import dev.slotmc.genrush.util.Num;
import dev.slotmc.genrush.util.Text;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * /gens [buy|slots|upgradeall], /sell and /gensadmin give|setslots|reload.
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
        }
        return true;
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
        ph.put("balance", Num.fmt(plugin.eco().getBalance(p)));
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
            case "reload" -> { plugin.reloadAll(); Text.send(s, "&aGenRush reloaded (" + plugin.tiers().count() + " tiers)."); }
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
            default -> Text.send(s, "&b/gensadmin give <player> <tier> [amount]&7, &b/gensadmin setslots <player> <amount>&7, &b/gensadmin reload");
        }
    }

    private static int parse(String s, int def) {
        try { return Integer.parseInt(s); } catch (NumberFormatException e) { return def; }
    }

    @Override
    public List<String> onTabComplete(CommandSender s, Command cmd, String label, String[] a) {
        List<String> out = new ArrayList<>();
        String name = cmd.getName().toLowerCase();
        if (name.equals("gens") && a.length == 1) out.addAll(List.of("buy", "slots", "upgradeall"));
        if (name.equals("gensadmin")) {
            if (a.length == 1) out.addAll(List.of("give", "setslots", "reload"));
            else if (a.length == 2) return null;
            else if (a.length == 3 && a[0].equalsIgnoreCase("give")) for (Tier t : plugin.tiers().all()) out.add(String.valueOf(t.id()));
        }
        String last = a.length == 0 ? "" : a[a.length - 1].toLowerCase();
        out.removeIf(x -> !x.toLowerCase().startsWith(last));
        return out;
    }
}
