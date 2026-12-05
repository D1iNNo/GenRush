// Cuts a box out of a schematic, to repaste only that part:
//   node cut.js <in.schem> <out.schem> <x1> <y1> <z1> <x2> <y2> <z2>     (schematic coordinates, inclusive)
// Paste it at (paste corner of the big one) + (x1, y1, z1). Block entities are dropped.
const { loadSchem } = require("./nbt");

const [, , input, output, ...c] = process.argv;
if (c.length < 6) { console.log("Usage: node cut.js <in.schem> <out.schem> x1 y1 z1 x2 y2 z2"); process.exit(1); }
const [x1, y1, z1, x2, y2, z2] = c.map(Number);
const s = loadSchem(input);
const w = x2 - x1 + 1, h = y2 - y1 + 1, l = z2 - z1 + 1;
const out = new Int32Array(w * h * l);
for (let y = 0; y < h; y++) for (let z = 0; z < l; z++) for (let x = 0; x < w; x++)
  out[x + z * w + y * w * l] = s.blocks[s.idx(x1 + x, y1 + y, z1 + z)];

const sch = s.root.v.has("Schematic") ? s.root.v.get("Schematic").v : s.root.v;
sch.get("Width").v = w; sch.get("Height").v = h; sch.get("Length").v = l;
if (sch.has("Offset")) sch.get("Offset").v = [0, 0, 0];
const blocks = sch.get("Blocks").v;
if (blocks.has("BlockEntities")) blocks.set("BlockEntities", { t: 9, v: { list: 10, v: [] } });
sch.delete("Entities");
sch.delete("Biomes");
s.w = w; s.h = h; s.l = l; s.blocks = out;
s.save(output);
console.log(`cut ${w}x${h}x${l} → ${output}`);
