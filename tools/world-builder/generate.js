// Builds the GenRush world: a floating spawn island in the middle, a bridge east into a mountain with a big cave
// (the mine) and a bridge west to a big farm island. Writes out/genrush_world.schem (paste with
// /gensadmin paste genrush_world -320 48 -128) and out/genrush_world.png (top view, to check the layout).
//
// Marker blocks become the zones' spots with /gensadmin zone scan: SPONGE = mine spots (the cave's flat floor,
// 3 deep, and the lower inner walls), WET_SPONGE = farm spots (one above every farmland, no water needed). Keep the
// coordinates below in step with zones.yml (min / max / spawn) and config.yml spawn.
"use strict";
const fs = require("fs");
const path = require("path");
const zlib = require("zlib");
const { Grid, hash, fbm2, fbm3, pick } = require("./lib");

const SEED = 9137;
const OX = -320, OY = 48, OZ = -128;          // schematic min corner in the world (chunk aligned)
const W = 640, H = 128, L = 256;
const FLOOR = 100;                            // walking level everywhere
const g = new Grid(W, H, L);

const set = (x, y, z, b) => g.set(x - OX, y - OY, z - OZ, b);
const get = (x, y, z) => g.get(x - OX, y - OY, z - OZ);
const isAir = (x, y, z) => g.isAir(x - OX, y - OY, z - OZ);
const rnd = (...n) => hash(SEED, ...n);

const MINE_MARK = "minecraft:sponge", FARM_MARK = "minecraft:wet_sponge";

// ── islands ──────────────────────────────────────────────────────────────
/** Solid column from the underside up to top, grass on top, dirt below, stone further down. */
function column(x, z, top, depth, surface = "grass_block") {
  for (let y = top - depth; y <= top; y++) {
    let b;
    if (y === top) b = surface;
    else if (y >= top - 3) b = "dirt";
    else b = pick([["stone", 6], ["andesite", 2], ["tuff", 1], ["cobblestone", 1]], rnd(x, y, z, 1));
    set(x, y, z, b);
  }
}

/** Underside depth of an island at relative distance e (0 = middle, 1 = edge). */
function underside(x, z, e, maxDepth) {
  const n = fbm2(SEED + 5, x / 18, z / 18);
  return Math.max(2, Math.round(maxDepth * Math.pow(Math.max(0, 1 - e * e), 0.8) * (0.6 + 0.8 * n)));
}

function tree(x, y, z, kind = "oak") {
  const h = 4 + Math.floor(rnd(x, z, 7) * 3);
  const log = kind + "_log[axis=y]", leaves = kind + "_leaves[persistent=true]";
  for (let dy = -2; dy <= 1; dy++) {
    const r = dy >= 0 ? 1 : 2;
    for (let dx = -r; dx <= r; dx++) for (let dz = -r; dz <= r; dz++) {
      if (Math.abs(dx) === r && Math.abs(dz) === r && rnd(x + dx, y + dy, z + dz, 3) < 0.6) continue;
      if (isAir(x + dx, y + h + dy, z + dz)) set(x + dx, y + h + dy, z + dz, leaves);
    }
  }
  for (let i = 0; i < h; i++) set(x, y + i, z, log);
}

function lampPost(x, y, z, fence = "spruce_fence") {
  set(x, y, z, fence); set(x, y + 1, z, fence); set(x, y + 2, z, "lantern[hanging=false]");
}

// ── spawn island ─────────────────────────────────────────────────────────
const SPAWN_R = 34;
function spawnIsland() {
  for (let x = -SPAWN_R - 4; x <= SPAWN_R + 4; x++)
    for (let z = -SPAWN_R - 4; z <= SPAWN_R + 4; z++) {
      const r = Math.hypot(x, z) / (SPAWN_R + (fbm2(SEED + 1, x / 9, z / 9) - 0.5) * 6);
      if (r > 1) continue;
      column(x, z, FLOOR, underside(x, z, r, 30));
    }
  // plaza: rings of stone bricks / polished andesite, darker spokes
  for (let x = -16; x <= 16; x++) for (let z = -16; z <= 16; z++) {
    const r = Math.hypot(x, z);
    if (r > 15.5) continue;
    const ring = Math.floor(r) % 4;
    let b = ring === 0 ? "polished_andesite" : ring === 3 ? "chiseled_stone_bricks" : "stone_bricks";
    if (Math.abs(x) <= 1 || Math.abs(z) <= 1) b = "polished_andesite";
    if (r > 14.5) b = "mossy_stone_bricks";
    set(x, FLOOR, z, b);
  }
  // fountain
  for (let x = -5; x <= 5; x++) for (let z = -5; z <= 5; z++) {
    const r = Math.hypot(x, z);
    if (r <= 3.6) { set(x, FLOOR, z, "water"); set(x, FLOOR - 1, z, "stone_bricks"); }
    else if (r <= 4.6) { set(x, FLOOR + 1, z, "stone_bricks"); set(x, FLOOR, z, "stone_bricks"); }
  }
  for (let y = FLOOR; y <= FLOOR + 3; y++) set(0, y, 0, "quartz_pillar[axis=y]");
  set(0, FLOOR + 4, 0, "sea_lantern");
  // paths east (mine), west (farm) and north (later)
  for (let d = 15; d <= SPAWN_R + 3; d++) for (let w = -2; w <= 2; w++) {
    const b = Math.abs(w) === 2 ? "polished_andesite" : "stone_bricks";
    for (const [x, z] of [[d, w], [-d, w], [w, -d]]) if (!isAir(x, FLOOR, z)) set(x, FLOOR, z, b);
  }
  // lamp posts around the plaza
  for (let i = 0; i < 8; i++) {
    const a = i * Math.PI / 4 + Math.PI / 8;
    lampPost(Math.round(Math.cos(a) * 17), FLOOR + 1, Math.round(Math.sin(a) * 17));
  }
  // trees and flowers on the grass
  for (let x = -SPAWN_R; x <= SPAWN_R; x++) for (let z = -SPAWN_R; z <= SPAWN_R; z++) {
    if (get(x, FLOOR, z) !== "minecraft:grass_block" || !isAir(x, FLOOR + 1, z)) continue;
    const r = Math.hypot(x, z);
    if (Math.abs(z) <= 4 || Math.abs(x) <= 4) continue;           // keep the paths open
    if (r > 21 && r < SPAWN_R - 4 && rnd(x, z, 11) < 0.022) { tree(x, FLOOR + 1, z, rnd(x, z, 12) < 0.3 ? "birch" : "oak"); continue; }
    const f = rnd(x, z, 13);
    if (f < 0.18) set(x, FLOOR + 1, z, "short_grass");
    else if (f < 0.215) set(x, FLOOR + 1, z, pick([["poppy", 2], ["dandelion", 2], ["cornflower", 1], ["azure_bluet", 1]], rnd(x, z, 14)));
  }
}

// ── bridges ──────────────────────────────────────────────────────────────
function bridge(x0, x1) {
  for (let x = x0; x <= x1; x++) {
    for (let z = -2; z <= 2; z++) {
      if (!isAir(x, FLOOR, z) && get(x, FLOOR, z) !== "minecraft:spruce_planks") continue;  // on land already
      set(x, FLOOR, z, Math.abs(z) === 2 ? "stripped_spruce_log[axis=x]" : "spruce_planks");
      if (Math.abs(z) === 2) {
        set(x, FLOOR + 1, z, x % 6 === 0 ? "spruce_fence" : "spruce_fence[east=true,west=true]");
        if (x % 6 === 0) set(x, FLOOR + 2, z, "lantern[hanging=false]");
      }
    }
    if (x % 8 === 0) for (let y = FLOOR - 6; y < FLOOR; y++) for (const z of [-2, 2]) if (isAir(x, y, z)) set(x, y, z, "spruce_log[axis=y]");
  }
}

// ── the mine: a mountain with one big cave ───────────────────────────────
const MX = 184, MR = 122, IR = 104;          // mountain centre x, outer and cave half sizes
const superE = (dx, dz, p) => Math.pow(Math.pow(Math.abs(dx), p) + Math.pow(Math.abs(dz), p), 1 / p);

function caveEdge(x, z) { return 1 - 0.05 * fbm2(SEED + 21, x / 14, z / 14); }   // wobbly cave wall
const FLOOR_DEPTH = 3;                        // the cave floor is ore this many blocks deep
function caveFloor() { return FLOOR; }        // flat: nothing in the way
function caveCeil(x, z, ei) {
  const n = fbm2(SEED + 23, x / 34, z / 34);
  return Math.round(FLOOR + 9 + (24 + 16 * n) * Math.sqrt(Math.max(0, 1 - Math.pow(ei, 6))));
}

function mine() {
  const rock = (x, y, z) => {
    const n = fbm3(SEED + 30, x / 16, y / 10, z / 16), m = rnd(x, y, z, 31);
    if (y < FLOOR - 6) return m < 0.5 ? "deepslate" : "tuff";
    if (n > 0.66) return "andesite";
    if (n < 0.3) return "tuff";
    if (n > 0.6 && m < 0.3) return "diorite";
    return m < 0.07 ? "cobblestone" : "stone";
  };
  for (let x = MX - MR - 4; x <= MX + MR + 4; x++)
    for (let z = -MR - 4; z <= MR + 4; z++) {
      const dx = (x - MX) / MR, dz = z / MR;
      const e = superE(dx, dz, 3) / (1 + 0.05 * (fbm2(SEED + 20, x / 11, z / 11) - 0.5));
      if (e > 1) continue;
      const ei = superE((x - MX) / IR, z / IR, 4) / caveEdge(x, z);
      const inCave = ei < 1;
      const floor = caveFloor(x, z), ceil = inCave ? caveCeil(x, z, ei) : 0;
      let top = FLOOR + Math.round(66 * Math.pow(Math.max(0, 1 - e * e), 0.75) + 10 * (fbm2(SEED + 24, x / 26, z / 26) - 0.5));
      if (inCave) top = Math.max(top, ceil + 6 + Math.round(4 * fbm2(SEED + 25, x / 12, z / 12)));
      top = Math.max(top, FLOOR);
      const bottom = FLOOR - underside(x, z, e, 34);
      for (let y = bottom; y <= top; y++) {
        if (inCave && y > floor && y < ceil) continue;                               // the cave
        let b = rock(x, y, z);
        if (y === top && top - FLOOR < 40) b = "grass_block";
        else if (y >= top - 3 && top - FLOOR < 40) b = "dirt";
        else if (y === top) b = rnd(x, z, 26) < 0.5 ? "stone" : "andesite";
        if (inCave && y <= floor && y > floor - FLOOR_DEPTH) b = MINE_MARK;       // the ore floor
        set(x, y, z, b);
      }
      // lower inner walls are mine spots: the rock just outside the cave edge, up to 12 above the floor
      if (!inCave && ei < 1.035) for (let y = floor + 1; y <= floor + 12 && y <= top - 2; y++) set(x, y, z, MINE_MARK);
      // a bit of greenery on the gentle slopes
      if (!inCave && top - FLOOR < 30 && get(x, top, z) === "minecraft:grass_block") {
        const f = rnd(x, z, 28);
        if (f < 0.004 && e < 0.95) tree(x, top + 1, z, "spruce");
        else if (f < 0.15) set(x, top + 1, z, "short_grass");
      }
    }

  // light: glowing clusters in the ceiling, and invisible light blocks over the floor (nothing to walk around)
  for (let x = MX - IR; x <= MX + IR; x += 9)
    for (let z = -IR; z <= IR; z += 9) {
      const jx = x + Math.round((rnd(x, z, 50) - 0.5) * 6), jz = z + Math.round((rnd(x, z, 51) - 0.5) * 6);
      const ei = superE((jx - MX) / IR, jz / IR, 4) / caveEdge(jx, jz);
      if (ei > 0.97) continue;
      const ceil = caveCeil(jx, jz, ei), floor = caveFloor(jx, jz);
      const glow = pick([["shroomlight", 3], ["glowstone", 2], ["ochre_froglight", 1], ["pearlescent_froglight", 1]], rnd(x, z, 52));
      for (let dx = 0; dx <= 1; dx++) for (let dz = 0; dz <= 1; dz++) {
        set(jx + dx, ceil, jz + dz, glow);
        if (rnd(jx + dx, jz + dz, 53) < 0.5) set(jx + dx, ceil - 1, jz + dz, glow);
      }
    }
  for (let x = MX - IR; x <= MX + IR; x += 8)
    for (let z = -IR + 4; z <= IR; z += 8) {
      const ei = superE((x - MX) / IR, z / IR, 4) / caveEdge(x, z);
      if (ei < 0.99 && isAir(x, FLOOR + 4, z)) set(x, FLOOR + 4, z, "light[level=15]");
    }

  // entrance tunnel with mineshaft frames, from the bridge into the cave
  for (let x = 56; x <= 100; x++) for (let z = -3; z <= 3; z++) {
    const roof = Math.abs(z) === 3 ? FLOOR + 5 : FLOOR + 6;
    for (let y = FLOOR + 1; y <= roof; y++) set(x, y, z, null);
    set(x, FLOOR, z, Math.abs(z) <= 1 ? "gravel" : "stone");
    if (x % 5 === 0 && x <= 84) {
      for (let y = FLOOR + 1; y <= FLOOR + 5; y++) { set(x, y, -3, "spruce_log[axis=y]"); set(x, y, 3, "spruce_log[axis=y]"); }
      for (let zz = -3; zz <= 3; zz++) set(x, FLOOR + 6, zz, "spruce_planks");
      set(x, FLOOR + 5, 0, "lantern[hanging=true]");
    }
  }
}

// ── the farm island ──────────────────────────────────────────────────────
const FX = -184, FR = 122;
const F_X0 = -288, F_Z0 = -102, CELL = 12, CELLS = 17;   // fields: 3 wide path + 9x9 field per cell (no water)
function farm() {
  for (let x = FX - FR - 4; x <= FX + FR + 4; x++)
    for (let z = -FR - 4; z <= FR + 4; z++) {
      const e = superE((x - FX) / FR, z / FR, 6) / (1 + 0.04 * (fbm2(SEED + 60, x / 10, z / 10) - 0.5));
      if (e > 1) continue;
      column(x, z, FLOOR, underside(x, z, e, 32));
    }
  const xEnd = F_X0 + CELL * CELLS, zEnd = F_Z0 + CELL * CELLS;   // last path line starts here
  for (let x = F_X0; x <= xEnd + 2; x++)
    for (let z = F_Z0; z <= zEnd + 2; z++) {
      const cx = (x - F_X0) % CELL, cz = (z - F_Z0) % CELL;
      const inField = x < xEnd && z < zEnd && cx >= 3 && cz >= 3;
      if (!inField) { set(x, FLOOR, z, "dirt_path"); continue; }
      set(x, FLOOR, z, "farmland[moisture=7]");
      set(x, FLOOR + 1, z, FARM_MARK);
    }
  // lamp posts on every other path crossing
  for (let i = 0; i <= CELLS; i += 2) for (let j = 0; j <= CELLS; j += 2)
    lampPost(F_X0 + i * CELL + 1, FLOOR + 1, F_Z0 + j * CELL + 1, "oak_fence");
  // fence around the fields, open towards the entrance yard
  const fx0 = F_X0 - 2, fx1 = xEnd + 4, fz0 = F_Z0 - 2, fz1 = zEnd + 4;
  for (let x = fx0; x <= fx1; x++) for (const z of [fz0, fz1]) set(x, FLOOR + 1, z, "oak_fence[east=true,west=true]");
  for (let z = fz0; z <= fz1; z++) for (const x of [fx0, fx1]) {
    if (x === fx1 && Math.abs(z) <= 2) continue;
    set(x, FLOOR + 1, z, "oak_fence[north=true,south=true]");
  }
  for (const [x, z] of [[fx0, fz0], [fx0, fz1], [fx1, fz0], [fx1, fz1]]) set(x, FLOOR + 1, z, "oak_fence");
  // entrance yard: path from the bridge, two barns, hay
  for (let x = fx1; x <= -58; x++) for (let z = -2; z <= 2; z++) set(x, FLOOR, z, "dirt_path");
  barn(-79, 9);
  barn(-79, -27);
  for (const [x, z] of [[-70, 6], [-69, 6], [-70, 7], [-66, -7], [-67, -7], [-66, -8]]) set(x, FLOOR + 1, z, "hay_block[axis=y]");
  set(-70, FLOOR + 2, 6, "hay_block[axis=x]");
  // trees outside the fence
  for (let x = FX - FR; x <= FX + FR; x++) for (let z = -FR; z <= FR; z++) {
    if (x > fx0 - 2 && x < fx1 + 2 && z > fz0 - 2 && z < fz1 + 2) continue;
    if (x > fx1 && Math.abs(z) < 34) continue;     // the yard
    if (get(x, FLOOR, z) !== "minecraft:grass_block" || !isAir(x, FLOOR + 1, z)) continue;
    const f = rnd(x, z, 61);
    if (f < 0.03) tree(x, FLOOR + 1, z, rnd(x, z, 62) < 0.4 ? "birch" : "oak");
    else if (f < 0.25) set(x, FLOOR + 1, z, "short_grass");
  }
}

/** A small red barn, 13 long (x) and 9 wide (z), door facing east. (x, z) = north-west corner. */
function barn(x0, z0) {
  const x1 = x0 + 12, z1 = z0 + 8, y0 = FLOOR + 1, wall = 4;
  for (let x = x0; x <= x1; x++) for (let z = z0; z <= z1; z++) {
    set(x, FLOOR, z, "spruce_planks");
    const edge = x === x0 || x === x1 || z === z0 || z === z1;
    if (!edge) continue;
    const corner = (x === x0 || x === x1) && (z === z0 || z === z1);
    for (let y = y0; y < y0 + wall; y++) set(x, y, z, corner ? "stripped_spruce_log[axis=y]" : y === y0 + wall - 1 ? "white_terracotta" : "red_terracotta");
  }
  for (let y = y0; y < y0 + 3; y++) for (let z = z0 + 3; z <= z0 + 5; z++) set(x1, y, z, null);   // door
  for (let k = 0; k <= 4; k++) {                                                                    // gable roof
    const y = y0 + wall + k;
    for (let x = x0 - 1; x <= x1 + 1; x++) {
      if (k < 4) { set(x, y, z0 + k, "dark_oak_stairs[facing=south,half=bottom,shape=straight]"); set(x, y, z1 - k, "dark_oak_stairs[facing=north,half=bottom,shape=straight]"); }
      else set(x, y, z0 + 4, "dark_oak_slab[type=bottom]");
      for (let z = z0 + k + 1; z < z1 - k; z++) if (x === x0 || x === x1) set(x, y, z, "red_terracotta");
    }
  }
  set(x0 + 6, y0 + 2, z0 + 4, "lantern[hanging=false]");
  set(x0 + 6, y0 + 1, z0 + 4, "hay_block[axis=y]");
  set(x0 + 6, y0, z0 + 4, "hay_block[axis=y]");
}

// ── build ────────────────────────────────────────────────────────────────
console.time("generate");
farm();
mine();
spawnIsland();
bridge(26, 66);
bridge(-66, -26);
console.timeEnd("generate");

let mineSpots = 0, farmSpots = 0;
const mId = g.ids.get(MINE_MARK), fId = g.ids.get(FARM_MARK);
for (const v of g.data) { if (v === mId) mineSpots++; else if (v === fId) farmSpots++; }

const out = path.join(__dirname, "out");
fs.mkdirSync(out, { recursive: true });
fs.writeFileSync(path.join(out, "genrush_world.schem"), writeSchemFast(g));
fs.writeFileSync(path.join(out, "genrush_world.png"), render());
fs.writeFileSync(path.join(out, "genrush_cave_slice.png"), render(FLOOR + 4 - OY));   // what is at head height
console.log(`size ${W}x${H}x${L}, paste at ${OX} ${OY} ${OZ}`);
console.log(`mine spots ${mineSpots}, farm spots ${farmSpots}, palette ${g.names.length}`);

/** lib.writeSchem builds a JS array of bytes, too slow for 21M blocks: same format, preallocated buffer. */
function writeSchemFast(grid) {
  const data = Buffer.alloc(grid.data.length * 2);
  let n = 0;
  for (const v0 of grid.data) { let v = v0; while (v & ~0x7f) { data[n++] = (v & 0x7f) | 0x80; v >>>= 7; } data[n++] = v; }
  const parts = [];
  const u8 = v => parts.push(Buffer.from([v & 0xff]));
  const i16 = v => { const b = Buffer.alloc(2); b.writeInt16BE(v); parts.push(b); };
  const i32 = v => { const b = Buffer.alloc(4); b.writeInt32BE(v); parts.push(b); };
  const str = s => { const d = Buffer.from(s, "utf8"); const b = Buffer.alloc(2); b.writeUInt16BE(d.length); parts.push(b, d); };
  const tag = (t, name) => { u8(t); str(name); };
  tag(10, ""); tag(10, "Schematic");
  tag(3, "Version"); i32(3);
  tag(3, "DataVersion"); i32(4671);
  tag(2, "Width"); i16(grid.w); tag(2, "Height"); i16(grid.h); tag(2, "Length"); i16(grid.l);
  tag(11, "Offset"); i32(3); i32(0); i32(0); i32(0);
  tag(10, "Blocks");
  tag(10, "Palette"); grid.names.forEach((nm, i) => { tag(3, nm); i32(i); }); u8(0);
  tag(7, "Data"); i32(n); parts.push(data.subarray(0, n));
  tag(9, "BlockEntities"); u8(10); i32(0);
  u8(0); u8(0); u8(0);
  return zlib.gzipSync(Buffer.concat(parts));
}

/** Top view (1 px per block), coloured by the highest block (or, with sliceY, the block at that grid y). */
function render(sliceY) {
  const col = name => {
    const n = name.replace("minecraft:", "").replace(/\[.*/, "");
    const c = { grass_block: [92, 160, 60], water: [50, 110, 220], farmland: [120, 80, 45], dirt_path: [170, 140, 90],
      sponge: [220, 210, 80], wet_sponge: [170, 160, 60], stone_bricks: [140, 140, 140], polished_andesite: [165, 165, 160],
      spruce_planks: [115, 85, 50], red_terracotta: [150, 60, 45], dark_oak_stairs: [70, 50, 30], dark_oak_slab: [70, 50, 30],
      short_grass: [100, 170, 65], oak_leaves: [60, 130, 40], birch_leaves: [110, 150, 70], spruce_leaves: [40, 90, 50] }[n];
    if (c) return c;
    if (n.includes("leaves")) return [60, 120, 50];
    if (n.includes("stone") || n.includes("andesite") || n.includes("tuff") || n.includes("diorite")) return [125, 125, 125];
    return [150, 130, 110];
  };
  const raw = Buffer.alloc((W * 3 + 1) * L);
  for (let z = 0; z < L; z++) {
    raw[z * (W * 3 + 1)] = 0;
    for (let x = 0; x < W; x++) {
      let c = [16, 18, 24];
      for (let y = sliceY === undefined ? H - 1 : sliceY; y >= (sliceY === undefined ? 0 : sliceY); y--) {
        const v = g.data[g.idx(x, y, z)];
        if (v !== 0) { const base = col(g.names[v]); const s = 0.55 + 0.45 * (y / H); c = base.map(k => Math.min(255, Math.round(k * s * 1.2))); break; }
      }
      raw.set(c, z * (W * 3 + 1) + 1 + x * 3);
    }
  }
  const chunk = (type, body) => {
    const len = Buffer.alloc(4); len.writeUInt32BE(body.length);
    const tb = Buffer.concat([Buffer.from(type), body]);
    const crc = Buffer.alloc(4); crc.writeUInt32BE(crc32(tb));
    return Buffer.concat([len, tb, crc]);
  };
  const ihdr = Buffer.alloc(13); ihdr.writeUInt32BE(W, 0); ihdr.writeUInt32BE(L, 4); ihdr[8] = 8; ihdr[9] = 2;
  return Buffer.concat([Buffer.from([137, 80, 78, 71, 13, 10, 26, 10]), chunk("IHDR", ihdr), chunk("IDAT", zlib.deflateSync(raw)), chunk("IEND", Buffer.alloc(0))]);
}

function crc32(buf) {
  let c, crc = 0xffffffff;
  for (let n = 0; n < buf.length; n++) {
    c = (crc ^ buf[n]) & 0xff;
    for (let k = 0; k < 8; k++) c = c & 1 ? 0xedb88320 ^ (c >>> 1) : c >>> 1;
    crc = (crc >>> 8) ^ c;
  }
  return (crc ^ 0xffffffff) >>> 0;
}
