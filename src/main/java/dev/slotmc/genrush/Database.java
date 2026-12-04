package dev.slotmc.genrush;

import dev.slotmc.genrush.gen.Gen;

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
 * SQLite storage (plugins/GenRush/gens.db): every placed gen and the slots each player bought.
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
                st.execute("CREATE TABLE IF NOT EXISTS players (uuid TEXT PRIMARY KEY, slots INT)");
            }
        } catch (SQLException e) {
            throw new IllegalStateException("Could not open gens.db", e);
        }
    }

    public List<Gen> loadGens() {
        List<Gen> out = new ArrayList<>();
        try (Statement st = con.createStatement(); ResultSet rs = st.executeQuery("SELECT world, x, y, z, owner, tier FROM gens")) {
            while (rs.next()) out.add(new Gen(rs.getString(1), rs.getInt(2), rs.getInt(3), rs.getInt(4), UUID.fromString(rs.getString(5)), rs.getInt(6)));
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
        String w = g.world(); int x = g.x(), y = g.y(), z = g.z(), tier = g.tier(); String owner = g.owner().toString();
        run("INSERT OR REPLACE INTO gens VALUES (?, ?, ?, ?, ?, ?)", ps -> {
            ps.setString(1, w); ps.setInt(2, x); ps.setInt(3, y); ps.setInt(4, z); ps.setString(5, owner); ps.setInt(6, tier);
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
