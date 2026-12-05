package dev.slotmc.genrush.build;

import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.data.BlockData;

import java.util.ArrayDeque;
import java.util.Deque;

/**
 * Pastes a schematic over several ticks so a big build never freezes the server (from SlotCore's Paster).
 * Used by /gensadmin paste for the spawn / mine / farm build (tools/world-builder).
 */
public final class Paster {
    private static final class Job {
        final World world;
        final Schematic s;
        final int ox, oy, oz;
        final Runnable onDone;
        final boolean air;
        final int chunksX, chunks;
        /** Chunk-sized column being pasted, and the position inside it (every column is finished before the next). */
        int chunk, lx, ly, lz;
        long placed;
        Job(World world, Schematic s, int ox, int oy, int oz, boolean air, Runnable onDone) {
            this.world = world; this.s = s; this.ox = ox; this.oy = oy; this.oz = oz; this.air = air; this.onDone = onDone;
            this.chunksX = (s.width + 15) / 16;
            this.chunks = chunksX * ((s.length + 15) / 16);
        }
        boolean done() { return chunk >= chunks; }
        int x() { return (chunk % chunksX) * 16 + lx; }
        int z() { return (chunk / chunksX) * 16 + lz; }
        void advance() {
            if (++lx < 16) return;
            lx = 0;
            if (++lz < 16) return;
            lz = 0;
            if (++ly < s.height) return;
            ly = 0;
            chunk++;
        }
    }

    private final Deque<Job> queue = new ArrayDeque<>();
    private int perTick = 60000;

    public void setPerTick(int n) { perTick = Math.max(1000, n); }

    /**
     * Pastes the schematic with its min corner at (ox, oy, oz). With air, its air clears what is there too, so
     * the area ends up exactly like the build (re-pasting a changed build); without, air is skipped.
     */
    public void submit(World w, Schematic s, int ox, int oy, int oz, boolean air, Runnable onDone) {
        queue.add(new Job(w, s, ox, oy, oz, air, onDone));
    }

    public boolean busy() { return !queue.isEmpty(); }

    /** 0..1 of the job being pasted. */
    public double progress() {
        Job j = queue.peek();
        return j == null ? 1 : (double) j.chunk / j.chunks;
    }

    /** Runs every tick. */
    public void tick() {
        int budget = perTick;
        long deadline = System.nanoTime() + 25_000_000L;
        while (budget > 0 && !queue.isEmpty() && System.nanoTime() < deadline) {
            Job j = queue.peek();
            if (j.done()) {
                queue.poll();
                try { if (j.onDone != null) j.onDone.run(); } catch (Exception e) { e.printStackTrace(); }
                continue;
            }
            int n = 0;
            while (!j.done() && n < 4096) {
                int x = j.x(), z = j.z();
                if (x < j.s.width && z < j.s.length) {
                    BlockData bd = j.s.palette[j.s.blocks[j.s.index(x, j.ly, z)]];
                    int wy = j.oy + j.ly;
                    if ((j.air || bd.getMaterial() != Material.AIR) && wy >= j.world.getMinHeight() && wy < j.world.getMaxHeight()) {
                        var block = j.world.getBlockAt(j.ox + x, wy, j.oz + z);
                        if (bd.getMaterial() != Material.AIR || !block.getType().isAir()) {
                            block.setBlockData(bd, false);
                            j.placed++;
                        }
                    }
                }
                j.advance();
                n++;
            }
            budget -= n;
        }
    }
}
