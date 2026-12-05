// Christmas version of a spawn schematic, by swapping blocks (no new builds):
//   node christmas.js <in.schem> <out.schem>
// Cherry trees turn into snowy spruce with red / gold baubles, pink / purple decor turns red, the wheat field becomes
// an ice rink, plants go, and every top surface gets a layer of snow. Same seed = same result.
const { loadSchem } = require("./nbt");

const [, , input, output] = process.argv;
if (!input || !output) { console.log("Usage: node christmas.js <in.schem> <out.schem>"); process.exit(1); }
const s = loadSchem(input);

// seeded random so a rerun gives the same trees
let seed = 1225;
const rnd = () => ((seed = (seed * 1103515245 + 12345) & 0x7fffffff) / 0x7fffffff);

const SPRUCE = "minecraft:spruce_leaves[distance=7,persistent=true,waterlogged=false]";
const TREE = () => { const r = rnd(); return r < 0.04 ? "minecraft:red_concrete" : r < 0.06 ? "minecraft:gold_block" : r < 0.18 ? "minecraft:snow_block" : SPRUCE; };

// block name (no states) → new block; a function is asked per block, "~x" keeps the states and only renames.
// The wheat field is the farm, so it stays as it is.
const swap = {
  cherry_leaves: TREE, flowering_azalea_leaves: TREE, azalea_leaves: TREE, pink_glazed_terracotta: TREE,
  pink_petals: "minecraft:air", leaf_litter: "minecraft:air", short_grass: "minecraft:air", fern: "minecraft:air",
  bush: "minecraft:air", tall_grass: "minecraft:air", large_fern: "minecraft:air",
  grass_block: "minecraft:grass_block[snowy=true]",
  pink_stained_glass: "minecraft:white_stained_glass", pink_stained_glass_pane: "~white_stained_glass_pane",
  // pink / purple / magenta → red
  purpur_slab: "~red_nether_brick_slab", purpur_stairs: "~red_nether_brick_stairs", purpur_block: "minecraft:red_nether_bricks",
  purpur_pillar: "minecraft:red_nether_bricks",
  purple_concrete: "minecraft:red_concrete", purple_concrete_powder: "minecraft:red_concrete_powder",
  purple_terracotta: "minecraft:red_terracotta", purple_wool: "minecraft:red_wool",
  magenta_wool: "minecraft:red_wool", magenta_terracotta: "minecraft:red_terracotta", magenta_concrete: "minecraft:red_concrete",
  pink_wool: "minecraft:red_wool", pink_concrete: "minecraft:red_concrete", pink_concrete_powder: "minecraft:red_concrete_powder",
  pink_terracotta: "minecraft:red_terracotta",
  // pastel blue → white (snowy)
  light_blue_wool: "minecraft:white_wool", light_blue_concrete: "minecraft:white_concrete",
  light_blue_concrete_powder: "minecraft:white_concrete_powder", light_blue_stained_glass_pane: "~white_stained_glass_pane",
  // cherry wood → spruce
  cherry_planks: "minecraft:spruce_planks", cherry_slab: "~spruce_slab", cherry_stairs: "~spruce_stairs",
  stripped_cherry_wood: "~stripped_spruce_wood",
};

// snow only lies on nature and roofs (the top block of a column): grass, hills, trees, roofs. Paths, the plaza,
// walls, decor and the farm stay clear.
const SNOW_ON = /^(grass_block|green_concrete_powder|moss_block|dirt|coarse_dirt|rooted_dirt|podzol|spruce_leaves|snow_block|red_nether_brick_slab|red_nether_bricks|red_concrete|red_concrete_powder|cyan_terracotta|tuff|stone|andesite|green_wool|green_terracotta|lime_terracotta)$/;

// the "EASTER!" sign over the farm: 7 pennants (5 wide) at x 231, letters at x 230, read left → right as z goes up
const SIGN = { flagX: 231, letterX: 230, z0: 163, flags: 7, y0: 28, y1: 38 };
const FONT = {
  M: ["#.#", "###", "###", "#.#", "#.#"], E: ["###", "#..", "##.", "#..", "###"], R: ["##.", "#.#", "##.", "#.#", "#.#"],
  Y: ["#.#", "#.#", ".#.", ".#.", ".#."], X: ["#.#", "#.#", ".#.", "#.#", "#.#"], A: [".#.", "#.#", "###", "#.#", "#.#"],
  S: [".##", "#..", ".#.", "..#", "##."],
};
const TEXT = "MERRY XMAS", TEXT_Z = 165, TEXT_TOP = 37; // 3 wide letters, 1 apart, 3 for a space

const ids = new Map(s.palette.map((k, i) => [k, i]));
const id = (name) => {
  if (!ids.has(name)) { ids.set(name, s.palette.length); s.palette.push(name); }
  return ids.get(name);
};
const base = (k) => k.replace(/^minecraft:/, "").replace(/\[.*/, "");
const states = (k) => (k.includes("[") ? k.slice(k.indexOf("[")) : "");

// 0. the sign: flags red / green with dark oak edges, old letters out, MERRY XMAS in white
const FLAG = /^(red_sandstone|acacia_planks|prismarine_bricks|prismarine|cherry_planks|stripped_cherry_wood|bamboo_planks|yellow_terracotta|waxed_weathered_cut_copper|lime_terracotta|mangrove_planks|red_terracotta|light_blue_concrete_powder)$|_stairs$/;
for (let y = SIGN.y0; y <= SIGN.y1; y++) {
  for (let z = SIGN.z0; z < SIGN.z0 + SIGN.flags * 6; z++) {
    const f = Math.floor((z - SIGN.z0) / 6), col = (z - SIGN.z0) % 6;
    const at = s.idx(SIGN.flagX, y, z), k = s.palette[s.blocks[at]];
    if (col < 5 && FLAG.test(base(k))) {
      const edge = col === 0 || col === 4;
      s.blocks[at] = id(base(k).endsWith("_stairs") ? "minecraft:dark_oak_stairs" + states(k)
        : edge ? "minecraft:dark_oak_planks" : f % 2 ? "minecraft:green_concrete" : "minecraft:red_concrete");
    }
    const lt = s.idx(SIGN.letterX, y, z);
    if (base(s.palette[s.blocks[lt]]).startsWith("smooth_quartz")) s.blocks[lt] = id("minecraft:air");
  }
}
let cz = TEXT_Z;
for (const ch of TEXT) {
  if (ch === " ") { cz += 3; continue; }
  FONT[ch].forEach((row, r) => [...row].forEach((p, c) => {
    if (p === "#") s.blocks[s.idx(SIGN.letterX, TEXT_TOP - r, cz + c)] = id("minecraft:white_concrete");
  }));
  cz += 4;
}

// 1. swap blocks
let swapped = 0;
const fixed = new Map(); // palette index → new index (for swaps that don't need random)
for (let i = 0; i < s.blocks.length; i++) {
  const k = s.palette[s.blocks[i]];
  const to = swap[base(k)];
  if (!to) continue;
  let n;
  if (typeof to === "function") n = id(to());
  else if (fixed.has(s.blocks[i])) n = fixed.get(s.blocks[i]);
  else {
    let name = to.startsWith("~") ? "minecraft:" + to.slice(1) + states(k) : to;
    // spruce slabs / stairs etc. share the cherry states; red nether brick slab / stairs share the purpur ones
    n = id(name);
    fixed.set(s.blocks[i], n);
  }
  s.blocks[i] = n;
  swapped++;
}

// 2. snow layer on top of nature and roofs
const snow = id("minecraft:snow[layers=1]");
let snowed = 0;
for (let x = 0; x < s.w; x++) for (let z = 0; z < s.l; z++) {
  for (let y = s.h - 2; y >= 0; y--) {
    const k = s.palette[s.blocks[s.idx(x, y, z)]];
    if (k === "minecraft:air" || k === "minecraft:barrier" || k.startsWith("minecraft:light[")) continue;
    if (!SNOW_ON.test(base(k)) || /type=bottom/.test(k)) break;
    s.blocks[s.idx(x, y + 1, z)] = snow;
    snowed++;
    break;
  }
}

s.save(output);
console.log(`swapped ${swapped} blocks, snow on ${snowed} columns → ${output}`);
