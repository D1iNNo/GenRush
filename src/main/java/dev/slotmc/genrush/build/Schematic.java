package dev.slotmc.genrush.build;

import org.bukkit.Bukkit;
import org.bukkit.block.data.BlockData;

import java.io.DataInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.BufferedInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPInputStream;

/**
 * Minimal reader for Sponge schematics (.schem, versions 2 and 3) as saved by
 * WorldEdit / FastAsyncWorldEdit 1.13+. No WorldEdit needed on the server.
 * Block entities (sign text, chest contents) are not pasted.
 */
public class Schematic {
    public final int width, height, length;  // x, y, z
    public final BlockData[] palette;
    public final int[] blocks;               // palette index per block, index = x + z*width + y*width*length

    private Schematic(int w, int h, int l, BlockData[] palette, int[] blocks) {
        this.width = w; this.height = h; this.length = l; this.palette = palette; this.blocks = blocks;
    }

    public int index(int x, int y, int z) { return x + z * width + y * width * length; }

    /** All air: pasted with air on, it clears a box (deleting an island). */
    public static Schematic empty(int w, int h, int l) {
        return new Schematic(w, h, l, new BlockData[]{Bukkit.createBlockData("minecraft:air")}, new int[w * h * l]);
    }

    /** Raw parsed data, no Bukkit needed (used by load and by tests). */
    public record Raw(int width, int height, int length, String[] palette, int[] blocks) {}

    public static Schematic load(File file) throws IOException {
        Raw raw = readRaw(file);
        BlockData air = Bukkit.createBlockData("minecraft:air");
        BlockData[] palette = new BlockData[raw.palette.length];
        for (int i = 0; i < palette.length; i++) {
            String id = raw.palette[i];
            if (id == null) { palette[i] = air; continue; }
            try { palette[i] = Bukkit.createBlockData(id); } catch (IllegalArgumentException ex) {
                palette[i] = air;
                Bukkit.getLogger().warning("[GenRush] " + file.getName() + ": unknown block " + id + " (pasted as air)");
            }
        }
        return new Schematic(raw.width, raw.height, raw.length, palette, raw.blocks);
    }

    @SuppressWarnings("unchecked")
    public static Raw readRaw(File file) throws IOException {
        Map<String, Object> root;
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(new GZIPInputStream(new FileInputStream(file))))) {
            int type = in.readByte();
            if (type != 10) throw new IOException("Not an NBT compound");
            in.readUTF();
            root = (Map<String, Object>) readPayload(in, 10, 0);
        }
        Map<String, Object> sch = root.containsKey("Schematic") ? (Map<String, Object>) root.get("Schematic") : root;
        int version = num(sch.get("Version"), 2);
        int w = num(sch.get("Width"), 0), h = num(sch.get("Height"), 0), l = num(sch.get("Length"), 0);
        if (w <= 0 || h <= 0 || l <= 0) throw new IOException("Schematic has no size");
        Map<String, Object> pal;
        byte[] data;
        if (version >= 3) {
            Map<String, Object> b = (Map<String, Object>) sch.get("Blocks");
            if (b == null) throw new IOException("Schematic has no Blocks");
            pal = (Map<String, Object>) b.get("Palette");
            data = (byte[]) b.get("Data");
        } else {
            pal = (Map<String, Object>) sch.get("Palette");
            data = (byte[]) sch.get("BlockData");
        }
        if (pal == null || data == null) throw new IOException("Unsupported schematic format (only Sponge .schem v2/v3, e.g. from WorldEdit 7)");
        int max = 0;
        for (Object o : pal.values()) max = Math.max(max, num(o, 0));
        String[] palette = new String[max + 1];
        for (Map.Entry<String, Object> e : pal.entrySet()) palette[num(e.getValue(), 0)] = e.getKey();
        int[] blocks = new int[w * h * l];
        int i = 0, idx = 0;
        while (i < data.length && idx < blocks.length) {
            int value = 0, shift = 0, b;
            do {
                b = data[i++];
                value |= (b & 0x7F) << shift;
                shift += 7;
            } while ((b & 0x80) != 0 && i < data.length);
            if (value >= palette.length) value = 0;
            blocks[idx++] = value;
        }
        return new Raw(w, h, l, palette, blocks);
    }

    private static int num(Object o, int def) { return o instanceof Number n ? n.intValue() : def; }

    private static Object readPayload(DataInputStream in, int type, int depth) throws IOException {
        if (depth > 64) throw new IOException("NBT too deep");
        switch (type) {
            case 1: return in.readByte();
            case 2: return in.readShort();
            case 3: return in.readInt();
            case 4: return in.readLong();
            case 5: return in.readFloat();
            case 6: return in.readDouble();
            case 7: { byte[] b = new byte[in.readInt()]; in.readFully(b); return b; }
            case 8: { int len = in.readUnsignedShort(); byte[] b = new byte[len]; in.readFully(b); return new String(b, StandardCharsets.UTF_8); }
            case 9: {
                int t = in.readByte(); int len = in.readInt();
                List<Object> list = new ArrayList<>();
                for (int i = 0; i < len; i++) list.add(readPayload(in, t, depth + 1));
                return list;
            }
            case 10: {
                Map<String, Object> m = new HashMap<>();
                while (true) {
                    int t = in.readByte();
                    if (t == 0) break;
                    String name = in.readUTF();
                    m.put(name, readPayload(in, t, depth + 1));
                }
                return m;
            }
            case 11: { int len = in.readInt(); int[] a = new int[len]; for (int i = 0; i < len; i++) a[i] = in.readInt(); return a; }
            case 12: { int len = in.readInt(); long[] a = new long[len]; for (int i = 0; i < len; i++) a[i] = in.readLong(); return a; }
            default: throw new IOException("Bad NBT tag " + type);
        }
    }
}
