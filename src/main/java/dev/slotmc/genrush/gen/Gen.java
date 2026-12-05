package dev.slotmc.genrush.gen;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.Block;

import java.util.UUID;

/** A placed generator: its block, owner, tier and how many gens are stacked in it (amount, 1 or more). */
public record Gen(String world, int x, int y, int z, UUID owner, int tier, int amount) {

    public static String key(String world, int x, int y, int z) { return world + ":" + x + ":" + y + ":" + z; }

    public static String key(Block b) { return key(b.getWorld().getName(), b.getX(), b.getY(), b.getZ()); }

    public String key() { return key(world, x, y, z); }

    public Gen withTier(int t) { return new Gen(world, x, y, z, owner, t, amount); }

    public Gen withAmount(int n) { return new Gen(world, x, y, z, owner, tier, n); }

    /** The gen's block, or null if its world isn't loaded. */
    public Block block() {
        World w = Bukkit.getWorld(world);
        return w == null ? null : w.getBlockAt(x, y, z);
    }

    public boolean chunkLoaded() {
        World w = Bukkit.getWorld(world);
        return w != null && w.isChunkLoaded(x >> 4, z >> 4);
    }

    /** Where the drops appear: on top of the block. */
    public Location dropLocation() {
        World w = Bukkit.getWorld(world);
        return w == null ? null : new Location(w, x + 0.5, y + 1.05, z + 0.5);
    }
}
