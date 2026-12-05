package dev.slotmc.genrush.store;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import dev.slotmc.genrush.GenRush;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Credits: the store currency, bought on Tebex (each package runs /gensadmin credits give {username} N) and spent
 * in the Credit Shop (/store). Kept in its own gens.db table and saved on every change, so nothing (prestige,
 * resets) touches it. Also holds each player's Credit Shop purchase counts (for products with a limit).
 */
public final class Credits {
    private final GenRush plugin;
    private final Gson gson = new Gson();
    private final Map<UUID, Long> balance = new HashMap<>();
    private final Map<UUID, Map<String, Integer>> purchases = new HashMap<>();

    public Credits(GenRush plugin) { this.plugin = plugin; }

    public void loadAll() {
        balance.clear();
        purchases.clear();
        for (var e : plugin.db().loadCredits().entrySet()) {
            balance.put(e.getKey(), (Long) e.getValue()[0]);
            String json = (String) e.getValue()[1];
            Map<String, Integer> m = json == null || json.isEmpty() ? null : gson.fromJson(json, new TypeToken<LinkedHashMap<String, Integer>>() {}.getType());
            if (m != null) purchases.put(e.getKey(), m);
        }
    }

    public long get(UUID id) { return balance.getOrDefault(id, 0L); }

    public void set(UUID id, long amount) {
        balance.put(id, Math.max(0, amount));
        save(id);
    }

    public void give(UUID id, long amount) { set(id, get(id) + amount); }

    /** Takes the amount if the player has it. */
    public boolean take(UUID id, long amount) {
        if (get(id) < amount) return false;
        set(id, get(id) - amount);
        return true;
    }

    public int bought(UUID id, String product) { return purchases.getOrDefault(id, Map.of()).getOrDefault(product, 0); }

    public void addBought(UUID id, String product) {
        purchases.computeIfAbsent(id, k -> new LinkedHashMap<>()).merge(product, 1, Integer::sum);
        save(id);
    }

    private void save(UUID id) {
        plugin.db().saveCredits(id, get(id), gson.toJson(purchases.getOrDefault(id, Map.of())));
    }
}
