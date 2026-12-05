package dev.slotmc.genrush.zone;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * A mine or farm area from zones.yml. Its breakable spots ({@link #pos}) are air on the server: every player
 * gets them as fake blocks of the ore / crop they chose, breaks them only for themselves, and they come back
 * for that player after {@link #regenMs}. Spots are found with /gensadmin zone scan (the marker blocks of
 * the build) and kept in plugins/GenRush/zones/&lt;id&gt;.bin.
 */
public final class Zone {
    public enum Type { MINE, FARM }

    public final String id;
    public final Type type;
    public final String worldName;
    public final int minX, minY, minZ, maxX, maxY, maxZ;
    public final Material marker;
    public final long regenMs;
    public final String spawn;
    public final ConfigurationSection cfg;
    public final List<Choice> choices = new ArrayList<>();
    public final Map<String, Choice> byId = new HashMap<>();
    /**
     * spots-from: another zone whose spots this one uses (one field that is both the mine and the farm).
     * Each player then sees the zone that fits their tool's mode there ({@link #twins}: the zones sharing them).
     */
    public final String spotsFrom;
    public final List<Zone> twins = new ArrayList<>();
    /** spots-offset-y: the borrowed spots moved up / down (-1: the ores sit in the farmland, under the crops). */
    public final int spotsOffsetY;
    /** broken-block: what a broken spot shows until it comes back (air, or e.g. farmland under a shared field). */
    public final String brokenBlock;
    /** Client id of {@link #brokenBlock}, set by Zones. */
    public int brokenId;

    /** Packed positions (see {@link #pack}), sorted. */
    private long[] pos = new long[0];
    /** Chunk column key → indexes into pos. */
    private Map<Long, int[]> columns = new HashMap<>();

    public Zone(String id, ConfigurationSection c) {
        this.id = id;
        this.cfg = c;
        this.type = "farm".equalsIgnoreCase(c.getString("type")) ? Type.FARM : Type.MINE;
        this.worldName = c.getString("world", "world");
        List<Integer> a = c.getIntegerList("min"), b = c.getIntegerList("max");
        if (a.size() < 3 || b.size() < 3) throw new IllegalArgumentException("zones.yml " + id + ": min and max need [x, y, z]");
        minX = Math.min(a.get(0), b.get(0)); maxX = Math.max(a.get(0), b.get(0));
        minY = Math.min(a.get(1), b.get(1)); maxY = Math.max(a.get(1), b.get(1));
        minZ = Math.min(a.get(2), b.get(2)); maxZ = Math.max(a.get(2), b.get(2));
        Material m = Material.matchMaterial(c.getString("marker", "SPONGE"));
        this.marker = m == null ? Material.SPONGE : m;
        this.regenMs = Math.max(500, (long) (c.getDouble("regen-seconds", 8) * 1000));
        this.spawn = c.getString("spawn", "");
        this.spotsFrom = c.getString("spots-from", "");
        this.spotsOffsetY = c.getInt("spots-offset-y", 0);
        this.brokenBlock = c.getString("broken-block", "minecraft:air");
    }

    /** Positions moved up / down by dy. */
    public static long[] shift(long[] p, int dy) {
        if (dy == 0) return p;
        long[] out = new long[p.length];
        for (int i = 0; i < p.length; i++) out[i] = pack(x(p[i]), y(p[i]) + dy, z(p[i]));
        return out;
    }

    public World world() { return Bukkit.getWorld(worldName); }

    public boolean contains(int x, int y, int z) {
        return x >= minX && x <= maxX && y >= minY && y <= maxY && z >= minZ && z <= maxZ;
    }

    /** The player is inside the area (players there can't see each other). */
    public boolean inside(Location l) {
        return l.getWorld() != null && l.getWorld().getName().equals(worldName)
                && l.getX() >= minX && l.getX() < maxX + 1 && l.getZ() >= minZ && l.getZ() < maxZ + 1
                && l.getY() >= minY - 2 && l.getY() < maxY + 1;
    }

    public Location spawnLocation() { return parseLocation(spawn); }

    public static Location parseLocation(String s) {
        if (s == null || s.isBlank()) return null;
        String[] p = s.split(",");
        World w = Bukkit.getWorld(p[0].trim());
        if (w == null || p.length < 4) return null;
        try {
            return new Location(w, Double.parseDouble(p[1].trim()), Double.parseDouble(p[2].trim()), Double.parseDouble(p[3].trim()),
                    p.length > 4 ? Float.parseFloat(p[4].trim()) : 0, p.length > 5 ? Float.parseFloat(p[5].trim()) : 0);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    // ------------------------------------------------------------ positions

    public static long pack(int x, int y, int z) {
        return ((long) (x & 0x3FFFFFF) << 38) | ((long) (z & 0x3FFFFFF) << 12) | (y & 0xFFF);
    }
    public static int x(long p) { return (int) (p >> 38); }
    public static int y(long p) { return (int) ((p << 52) >> 52); }
    public static int z(long p) { return (int) ((p << 26) >> 38); }

    public static long column(int cx, int cz) { return ((long) cx << 32) | (cz & 0xFFFFFFFFL); }

    public int size() { return pos.length; }

    public long at(int index) { return pos[index]; }

    /** Index of a spot, or -1 if (x, y, z) isn't a spot of this zone. */
    public int index(int x, int y, int z) {
        if (!contains(x, y, z)) return -1;
        int i = Arrays.binarySearch(pos, pack(x, y, z));
        return i < 0 ? -1 : i;
    }

    public int[] column(long key) { return columns.getOrDefault(key, new int[0]); }

    public Iterable<Long> columnKeys() { return columns.keySet(); }

    public void setPositions(long[] p) {
        long[] s = p.clone();
        Arrays.sort(s);
        pos = s;
        Map<Long, List<Integer>> cols = new HashMap<>();
        for (int i = 0; i < s.length; i++) cols.computeIfAbsent(column(x(s[i]) >> 4, z(s[i]) >> 4), k -> new ArrayList<>()).add(i);
        Map<Long, int[]> out = new HashMap<>();
        for (Map.Entry<Long, List<Integer>> e : cols.entrySet()) out.put(e.getKey(), e.getValue().stream().mapToInt(Integer::intValue).toArray());
        columns = out;
    }

    public long[] positions() { return pos.clone(); }

    public void load(File file) throws IOException {
        if (!file.exists()) { setPositions(new long[0]); return; }
        try (DataInputStream in = new DataInputStream(new java.io.BufferedInputStream(Files.newInputStream(file.toPath())))) {
            int n = in.readInt();
            long[] p = new long[n];
            for (int i = 0; i < n; i++) p[i] = in.readLong();
            setPositions(p);
        }
    }

    public void save(File file) throws IOException {
        file.getParentFile().mkdirs();
        try (DataOutputStream out = new DataOutputStream(new java.io.BufferedOutputStream(Files.newOutputStream(file.toPath())))) {
            out.writeInt(pos.length);
            for (long p : pos) out.writeLong(p);
        }
    }
}
