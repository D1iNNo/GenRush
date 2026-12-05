package dev.slotmc.genrush;

import dev.slotmc.genrush.gen.Gen;
import dev.slotmc.genrush.island.Island;

import java.io.File;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;

/**
 * SQLite storage (plugins/GenRush/gens.db): every placed gen, the slots each player bought and each player's
 * Collector Hopper, each player's profile (prestige, in the column still named "rebirths"; chosen mine ore and farm crop) and tool (level, tokens, enchants, backpack, as JSON).
 * Everything is loaded on start; writes run in order on the single GenRush-DB thread.
 */
public final class Database {
    private final GenRush plugin;
    private final ExecutorService writer = Executors.newSingleThreadExecutor(r -> new Thread(r, "GenRush-DB"));
    private Connection con;

    public Database(GenRush plugin) {
        this.plugin = plugin;
        try {
            plugin.getDataFolder().mkdirs();
            con = DriverManager.getConnection("jdbc:sqlite:" + new File(plugin.getDataFolder(), "gens.db").getAbsolutePath());
            try (Statement st = con.createStatement()) {
                st.execute("PRAGMA journal_mode=WAL");
                st.execute("CREATE TABLE IF NOT EXISTS gens (world TEXT, x INT, y INT, z INT, owner TEXT, tier INT, PRIMARY KEY (world, x, y, z))");
                try { st.execute("ALTER TABLE gens ADD COLUMN amount INT DEFAULT 1"); } catch (SQLException ignored) { }   // gen stacks
                st.execute("CREATE TABLE IF NOT EXISTS players (uuid TEXT PRIMARY KEY, slots INT)");
                st.execute("CREATE TABLE IF NOT EXISTS profiles (uuid TEXT PRIMARY KEY, rebirths INT, choices TEXT)");
                st.execute("CREATE TABLE IF NOT EXISTS tools (uuid TEXT PRIMARY KEY, data TEXT)");
                st.execute("CREATE TABLE IF NOT EXISTS credits (uuid TEXT PRIMARY KEY, amount INTEGER, purchases TEXT)");
                st.execute("CREATE TABLE IF NOT EXISTS collectors (world TEXT, x INT, y INT, z INT, owner TEXT, upgrades INT, contents TEXT, PRIMARY KEY (world, x, y, z))");
                st.execute("CREATE TABLE IF NOT EXISTS islands (idx INT PRIMARY KEY, owner TEXT, members TEXT, home TEXT, created INTEGER)");
            }
        } catch (SQLException e) {
            throw new IllegalStateException("Could not open gens.db", e);
        }
    }

    public List<Gen> loadGens() {
        List<Gen> out = new ArrayList<>();
        try (Statement st = con.createStatement(); ResultSet rs = st.executeQuery("SELECT world, x, y, z, owner, tier, amount FROM gens")) {
            while (rs.next()) out.add(new Gen(rs.getString(1), rs.getInt(2), rs.getInt(3), rs.getInt(4), UUID.fromString(rs.getString(5)), rs.getInt(6), Math.max(1, rs.getInt(7))));
        } catch (SQLException e) {
            plugin.getLogger().log(Level.SEVERE, "Could not load gens", e);
        }
        return out;
    }

    public Map<UUID, Integer> loadSlots() {
        Map<UUID, Integer> out = new HashMap<>();
        try (Statement st = con.createStatement(); ResultSet rs = st.executeQuery("SELECT uuid, slots FROM players")) {
            while (rs.next()) out.put(UUID.fromString(rs.getString(1)), rs.getInt(2));
        } catch (SQLException e) {
            plugin.getLogger().log(Level.SEVERE, "Could not load slots", e);
        }
        return out;
    }

    public void saveGen(Gen g) {
        String w = g.world(); int x = g.x(), y = g.y(), z = g.z(), tier = g.tier(), amount = g.amount(); String owner = g.owner().toString();
        run("INSERT OR REPLACE INTO gens (world, x, y, z, owner, tier, amount) VALUES (?, ?, ?, ?, ?, ?, ?)", ps -> {
            ps.setString(1, w); ps.setInt(2, x); ps.setInt(3, y); ps.setInt(4, z); ps.setString(5, owner); ps.setInt(6, tier); ps.setInt(7, amount);
        });
    }

    public void deleteGen(Gen g) {
        String w = g.world(); int x = g.x(), y = g.y(), z = g.z();
        run("DELETE FROM gens WHERE world = ? AND x = ? AND y = ? AND z = ?", ps -> {
            ps.setString(1, w); ps.setInt(2, x); ps.setInt(3, y); ps.setInt(4, z);
        });
    }

    public void saveSlots(UUID id, int slots) {
        run("INSERT OR REPLACE INTO players VALUES (?, ?)", ps -> { ps.setString(1, id.toString()); ps.setInt(2, slots); });
    }

    /** uuid → {rebirths, choices} where choices is "mine=diamond;farm=wheat". */
    public Map<UUID, Object[]> loadProfiles() {
        Map<UUID, Object[]> out = new HashMap<>();
        try (Statement st = con.createStatement(); ResultSet rs = st.executeQuery("SELECT uuid, rebirths, choices FROM profiles")) {
            while (rs.next()) out.put(UUID.fromString(rs.getString(1)), new Object[]{rs.getInt(2), rs.getString(3)});
        } catch (SQLException e) {
            plugin.getLogger().log(Level.SEVERE, "Could not load profiles", e);
        }
        return out;
    }

    public void saveProfile(UUID id, int rebirths, String choices) {
        run("INSERT OR REPLACE INTO profiles VALUES (?, ?, ?)", ps -> {
            ps.setString(1, id.toString()); ps.setInt(2, rebirths); ps.setString(3, choices);
        });
    }

    /** uuid → the tool data as JSON (level, XP, tokens, enchants, backpack). */
    public Map<UUID, String> loadTools() {
        Map<UUID, String> out = new HashMap<>();
        try (Statement st = con.createStatement(); ResultSet rs = st.executeQuery("SELECT uuid, data FROM tools")) {
            while (rs.next()) out.put(UUID.fromString(rs.getString(1)), rs.getString(2));
        } catch (SQLException e) {
            plugin.getLogger().log(Level.SEVERE, "Could not load tools", e);
        }
        return out;
    }

    public void saveTool(UUID id, String json) {
        run("INSERT OR REPLACE INTO tools VALUES (?, ?)", ps -> { ps.setString(1, id.toString()); ps.setString(2, json); });
    }

    /** uuid → {Long credits, String purchases JSON} (store/Credits). */
    public Map<UUID, Object[]> loadCredits() {
        Map<UUID, Object[]> out = new HashMap<>();
        try (Statement st = con.createStatement(); ResultSet rs = st.executeQuery("SELECT uuid, amount, purchases FROM credits")) {
            while (rs.next()) out.put(UUID.fromString(rs.getString(1)), new Object[]{rs.getLong(2), rs.getString(3)});
        } catch (SQLException e) {
            plugin.getLogger().log(Level.SEVERE, "Could not load credits", e);
        }
        return out;
    }

    public void saveCredits(UUID id, long amount, String purchases) {
        run("INSERT OR REPLACE INTO credits VALUES (?, ?, ?)", ps -> { ps.setString(1, id.toString()); ps.setLong(2, amount); ps.setString(3, purchases); });
    }

    /** Placed Collector Hoppers: {world, x, y, z, owner, upgrades, contents JSON}. */
    public List<Object[]> loadCollectors() {
        List<Object[]> out = new ArrayList<>();
        try (Statement st = con.createStatement(); ResultSet rs = st.executeQuery("SELECT world, x, y, z, owner, upgrades, contents FROM collectors")) {
            while (rs.next()) out.add(new Object[]{rs.getString(1), rs.getInt(2), rs.getInt(3), rs.getInt(4),
                    UUID.fromString(rs.getString(5)), rs.getInt(6), rs.getString(7)});
        } catch (SQLException e) {
            plugin.getLogger().log(Level.SEVERE, "Could not load collectors", e);
        }
        return out;
    }

    public void saveCollector(String w, int x, int y, int z, UUID owner, int upgrades, String contents) {
        String o = owner.toString();
        run("INSERT OR REPLACE INTO collectors VALUES (?, ?, ?, ?, ?, ?, ?)", ps -> {
            ps.setString(1, w); ps.setInt(2, x); ps.setInt(3, y); ps.setInt(4, z); ps.setString(5, o); ps.setInt(6, upgrades); ps.setString(7, contents);
        });
    }

    public void deleteCollector(String w, int x, int y, int z) {
        run("DELETE FROM collectors WHERE world = ? AND x = ? AND y = ? AND z = ?", ps -> {
            ps.setString(1, w); ps.setInt(2, x); ps.setInt(3, y); ps.setInt(4, z);
        });
    }

    public List<Island> loadIslands() {
        List<Island> out = new ArrayList<>();
        try (Statement st = con.createStatement(); ResultSet rs = st.executeQuery("SELECT idx, owner, members, home, created FROM islands")) {
            while (rs.next()) {
                Island is = new Island(rs.getInt(1), UUID.fromString(rs.getString(2)), rs.getLong(5));
                is.membersFrom(rs.getString(3));
                is.homeFrom(rs.getString(4));
                out.add(is);
            }
        } catch (SQLException e) {
            plugin.getLogger().log(Level.SEVERE, "Could not load islands", e);
        }
        return out;
    }

    public void saveIsland(Island is) {
        int idx = is.index; String owner = is.owner.toString(), members = is.membersString(), home = is.homeString(); long created = is.created;
        run("INSERT OR REPLACE INTO islands VALUES (?, ?, ?, ?, ?)", ps -> {
            ps.setInt(1, idx); ps.setString(2, owner); ps.setString(3, members); ps.setString(4, home); ps.setLong(5, created);
        });
    }

    public void deleteIsland(int idx) {
        run("DELETE FROM islands WHERE idx = ?", ps -> ps.setInt(1, idx));
    }

    private interface Binder { void bind(PreparedStatement ps) throws SQLException; }

    private void run(String sql, Binder b) {
        writer.execute(() -> {
            try (PreparedStatement ps = con.prepareStatement(sql)) {
                b.bind(ps);
                ps.executeUpdate();
            } catch (SQLException e) {
                plugin.getLogger().log(Level.SEVERE, "Database write failed: " + sql, e);
            }
        });
    }

    public void close() {
        writer.shutdown();
        try { writer.awaitTermination(10, TimeUnit.SECONDS); } catch (InterruptedException ignored) { }
        try { if (con != null) con.close(); } catch (SQLException ignored) { }
    }
}
