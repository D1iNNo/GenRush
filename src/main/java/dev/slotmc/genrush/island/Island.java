package dev.slotmc.genrush.island;

import org.bukkit.Location;
import org.bukkit.World;

import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;

/**
 * One player island: a square of {@code size} blocks at grid cell {@link #index} of the islands world. The owner
 * and the members may build there; everyone else can't. Saved in gens.db (table islands).
 */
public final class Island {
    public final int index;
    public UUID owner;
    public final Set<UUID> members = new LinkedHashSet<>();
    /** Home relative to the island centre: x, y, z, yaw, pitch. */
    public double hx, hy, hz;
    public float yaw, pitch;
    public final long created;

    public Island(int index, UUID owner, long created) {
        this.index = index;
        this.owner = owner;
        this.created = created;
    }

    public boolean isMember(UUID id) { return owner.equals(id) || members.contains(id); }

    /** Owner first, then the members. */
    public Set<UUID> everyone() {
        Set<UUID> s = new LinkedHashSet<>();
        s.add(owner);
        s.addAll(members);
        return s;
    }

    public Location home(World w, int cx, int cz) { return new Location(w, cx + hx, hy, cz + hz, yaw, pitch); }

    public void setHome(Location l, int cx, int cz) {
        hx = l.getX() - cx; hy = l.getY(); hz = l.getZ() - cz;
        yaw = l.getYaw(); pitch = l.getPitch();
    }

    /** "x,y,z,yaw,pitch" for the database. */
    public String homeString() { return hx + "," + hy + "," + hz + "," + yaw + "," + pitch; }

    public void homeFrom(String s) {
        if (s == null || s.isBlank()) return;
        String[] p = s.split(",");
        try {
            hx = Double.parseDouble(p[0]); hy = Double.parseDouble(p[1]); hz = Double.parseDouble(p[2]);
            yaw = Float.parseFloat(p[3]); pitch = Float.parseFloat(p[4]);
        } catch (RuntimeException ignored) { }
    }

    /** Members as "uuid;uuid" for the database. */
    public String membersString() {
        StringBuilder b = new StringBuilder();
        for (UUID m : members) { if (b.length() > 0) b.append(';'); b.append(m); }
        return b.toString();
    }

    public void membersFrom(String s) {
        if (s == null || s.isBlank()) return;
        for (String part : s.split(";")) {
            try { members.add(UUID.fromString(part.trim())); } catch (IllegalArgumentException ignored) { }
        }
    }
}
