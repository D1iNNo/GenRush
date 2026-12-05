// Builds the starter island for /island: a floating grass island with a stone underside, an oak tree and a few
// flowers, open space in the middle for gens. Writes island.schem (Sponge v3, 25 x 24 x 25):
//   node build.js [out.schem]
// The grass top is schematic y 15 and the centre column x 12, z 12, so config.yml islands.paste-offset is
// [-12, -15, -12] (y 16..23 hold the tree and flowers).
const fs = require("fs");
const path = require("path");
const zlib = require("zlib");
const { write } = require("../reskin/nbt");

const out = process.argv[2] || path.join(__dirname, "island.schem");
const W = 25, H = 24, L = 25, C = 12, TOP = 15, R = 11;

// seeded random, same island every run
let seed = 4242;
const rnd = () => ((seed = (seed * 1103515245 + 12345) & 0x7fffffff) / 0x7fffffff);
// smooth wobble of the edge per direction
const wobble = [...Array(16)].map(() => rnd() * 1.6 - 0.8);
const edge = (dx, dz) => {
  const a = (Math.atan2(dz, dx) / (2 * Math.PI) + 1) * 16;
  const i = Math.floor(a) % 16, f = a - Math.floor(a);
  return R + wobble[i] * (1 - f) + wobble[(i + 1) % 16] * f;
};

const palette = ["minecraft:air"];
const pid = (n) => { let i = palette.indexOf(n); if (i < 0) { i = palette.length; palette.push(n); } return i; };
const blocks = new Int32Array(W * H * L);
const idx = (x, y, z) => x + z * W + y * W * L;
const set = (x, y, z, n) => { if (x >= 0 && x < W && y >= 0 && y < H && z >= 0 && z < L) blocks[idx(x, y, z)] = pid(n); };
const get = (x, y, z) => palette[blocks[idx(x, y, z)]];

// ground: grass, 2 dirt, then a stone cone that gets thinner to the edge
for (let x = 0; x < W; x++) for (let z = 0; z < L; z++) {
  const dx = x - C, dz = z - C, d = Math.hypot(dx, dz), e = edge(dx, dz);
  if (d > e) continue;
  const depth = Math.max(1, Math.round(Math.pow(1 - d / (e + 0.5), 0.75) * TOP + rnd() * 1.5));
  for (let k = 0; k <= depth && TOP - k >= 0; k++) {
    let b;
    if (k === 0) b = "minecraft:grass_block[snowy=false]";
    else if (k <= 2) b = "minecraft:dirt";
    else {
      const r = rnd();
      b = r < 0.05 ? "minecraft:coal_ore" : r < 0.2 ? "minecraft:andesite" : r < 0.3 ? "minecraft:cobblestone" : r < 0.34 ? "minecraft:gravel" : "minecraft:stone";
    }
    set(x, TOP - k, z, b);
  }
}

// an oak tree at the north side (the home looks at it)
const TX = C - 1, TZ = C - 6;
set(TX, TOP, TZ, "minecraft:dirt");
const LEAF = "minecraft:oak_leaves[distance=7,persistent=true,waterlogged=false]";
for (let dy = 3; dy <= 6; dy++) {
  const r = dy <= 4 ? 2 : 1;
  for (let dx = -r; dx <= r; dx++) for (let dz = -r; dz <= r; dz++) {
    if (Math.abs(dx) === r && Math.abs(dz) === r && (dy === 4 || dy === 6 || rnd() < 0.5)) continue;   // round corners
    set(TX + dx, TOP + dy, TZ + dz, LEAF);
  }
}
for (let dy = 1; dy <= 5; dy++) set(TX, TOP + dy, TZ, "minecraft:oak_log[axis=y]");

// flowers and grass tufts, away from the middle (room for gens) and the tree
const deco = ["minecraft:short_grass", "minecraft:short_grass", "minecraft:short_grass", "minecraft:poppy", "minecraft:dandelion", "minecraft:oxeye_daisy"];
for (let i = 0; i < 60; i++) {
  const x = Math.floor(rnd() * W), z = Math.floor(rnd() * L);
  const d = Math.hypot(x - C, z - C);
  if (d < 6 || d > R - 1 || Math.hypot(x - TX, z - TZ) < 3) continue;
  if (get(x, TOP, z).startsWith("minecraft:grass_block") && get(x, TOP + 1, z) === "minecraft:air") set(x, TOP + 1, z, deco[Math.floor(rnd() * deco.length)]);
}

// write a Sponge v3 schematic
const varints = [];
for (let v of blocks) { while (v & ~127) { varints.push((v & 127) | 128); v >>>= 7; } varints.push(v); }
const pal = new Map(palette.map((n, i) => [n, { t: 3, v: i }]));
const sch = new Map([
  ["Version", { t: 3, v: 3 }],
  ["DataVersion", { t: 3, v: 4440 }],
  ["Width", { t: 2, v: W }],
  ["Height", { t: 2, v: H }],
  ["Length", { t: 2, v: L }],
  ["Offset", { t: 11, v: [-C, -TOP, -C] }],
  ["Blocks", { t: 10, v: new Map([
    ["Palette", { t: 10, v: pal }],
    ["Data", { t: 7, v: Buffer.from(varints) }],
    ["BlockEntities", { t: 9, v: { list: 10, v: [] } }],
  ]) }],
]);
fs.writeFileSync(out, zlib.gzipSync(write({ t: 10, name: "", v: new Map([["Schematic", { t: 10, v: sch }]]) })));
const solid = blocks.reduce((n, b) => n + (b ? 1 : 0), 0);
console.log(`${W}x${H}x${L}, ${solid} blocks, ${palette.length} block types → ${out}`);
