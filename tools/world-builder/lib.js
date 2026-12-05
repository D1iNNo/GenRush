// Shared helpers (copied from SlotCore tools/mine-builder): a voxel grid with a block palette, seeded noise,
// and a Sponge schematic (v3) writer that SlotCore and WorldEdit can read.
"use strict";
const zlib = require("zlib");

/** A W x H x L box of blocks. Blocks are full block-state strings, e.g. "minecraft:ladder[facing=east]". */
class Grid {
  constructor(w, h, l) {
    this.w = w; this.h = h; this.l = l;
    this.data = new Uint16Array(w * h * l);   // 0 = air
    this.names = ["minecraft:air"];
    this.ids = new Map([["minecraft:air", 0]]);
  }
  id(name) {
    if (!name.includes(":")) name = "minecraft:" + name;
    let id = this.ids.get(name);
    if (id === undefined) { id = this.names.length; this.names.push(name); this.ids.set(name, id); }
    return id;
  }
  inside(x, y, z) { return x >= 0 && y >= 0 && z >= 0 && x < this.w && y < this.h && z < this.l; }
  idx(x, y, z) { return x + z * this.w + y * this.w * this.l; }
  set(x, y, z, name) { if (this.inside(x, y, z)) this.data[this.idx(x, y, z)] = name === null ? 0 : this.id(name); }
  setId(x, y, z, id) { if (this.inside(x, y, z)) this.data[this.idx(x, y, z)] = id; }
  get(x, y, z) { return this.inside(x, y, z) ? this.names[this.data[this.idx(x, y, z)]] : "minecraft:air"; }
  isAir(x, y, z) { return !this.inside(x, y, z) || this.data[this.idx(x, y, z)] === 0; }
  fill(x0, y0, z0, x1, y1, z1, name) {
    const id = name === null ? 0 : this.id(name);
    for (let y = Math.max(0, y0); y <= Math.min(this.h - 1, y1); y++)
      for (let z = Math.max(0, z0); z <= Math.min(this.l - 1, z1); z++)
        for (let x = Math.max(0, x0); x <= Math.min(this.w - 1, x1); x++) this.data[this.idx(x, y, z)] = id;
  }
  /** Only replaces air. */
  place(x, y, z, name) { if (this.isAir(x, y, z)) this.set(x, y, z, name); }
}

// ── seeded noise ─────────────────────────────────────────────────────────
function hash(seed, ...n) {
  let h = seed | 0;
  for (const v of n) { h = Math.imul(h ^ (v | 0), 0x27d4eb2d); h ^= h >>> 15; h = Math.imul(h, 0x165667b1); h ^= h >>> 13; }
  return (h >>> 0) / 4294967296;                   // 0..1
}
const fade = (t) => t * t * (3 - 2 * t);
const lerp = (a, b, t) => a + (b - a) * t;

function noise2(seed, x, y) {
  const xi = Math.floor(x), yi = Math.floor(y), xf = fade(x - xi), yf = fade(y - yi);
  return lerp(lerp(hash(seed, xi, yi), hash(seed, xi + 1, yi), xf), lerp(hash(seed, xi, yi + 1), hash(seed, xi + 1, yi + 1), xf), yf);
}
function noise3(seed, x, y, z) {
  const xi = Math.floor(x), yi = Math.floor(y), zi = Math.floor(z), xf = fade(x - xi), yf = fade(y - yi), zf = fade(z - zi);
  const c = (dx, dy, dz) => hash(seed, xi + dx, yi + dy, zi + dz);
  return lerp(
    lerp(lerp(c(0, 0, 0), c(1, 0, 0), xf), lerp(c(0, 1, 0), c(1, 1, 0), xf), yf),
    lerp(lerp(c(0, 0, 1), c(1, 0, 1), xf), lerp(c(0, 1, 1), c(1, 1, 1), xf), yf), zf);
}
/** Fractal noise, 0..1. */
function fbm2(seed, x, y, octaves = 4) {
  let sum = 0, amp = 1, norm = 0, f = 1;
  for (let o = 0; o < octaves; o++) { sum += noise2(seed + o * 101, x * f, y * f) * amp; norm += amp; amp *= 0.5; f *= 2; }
  return sum / norm;
}
function fbm3(seed, x, y, z, octaves = 3) {
  let sum = 0, amp = 1, norm = 0, f = 1;
  for (let o = 0; o < octaves; o++) { sum += noise3(seed + o * 101, x * f, y * f, z * f) * amp; norm += amp; amp *= 0.5; f *= 2; }
  return sum / norm;
}

/** Picks from [[block, weight], ...] with a 0..1 value. */
function pick(list, r) {
  const total = list.reduce((s, e) => s + e[1], 0);
  let t = r * total;
  for (const [b, w] of list) { if ((t -= w) < 0) return b; }
  return list[list.length - 1][0];
}

// ── Sponge schematic v3 writer ───────────────────────────────────────────
function writeSchem(grid, { offset = [0, 0, 0], dataVersion = 4189 } = {}) {
  const parts = [];
  const raw = (buf) => parts.push(buf);
  const u8 = (v) => raw(Buffer.from([v & 0xff]));
  const i16 = (v) => { const b = Buffer.alloc(2); b.writeInt16BE(v); raw(b); };
  const i32 = (v) => { const b = Buffer.alloc(4); b.writeInt32BE(v); raw(b); };
  const str = (s) => { const d = Buffer.from(s, "utf8"); const b = Buffer.alloc(2); b.writeUInt16BE(d.length); raw(b); raw(d); };
  const tag = (type, name) => { u8(type); str(name); };

  const bytes = [];
  for (const v0 of grid.data) { let v = v0; while (v & ~0x7f) { bytes.push((v & 0x7f) | 0x80); v >>>= 7; } bytes.push(v); }

  tag(10, "");                       // root
  tag(10, "Schematic");
  tag(3, "Version"); i32(3);
  tag(3, "DataVersion"); i32(dataVersion);
  tag(2, "Width"); i16(grid.w);
  tag(2, "Height"); i16(grid.h);
  tag(2, "Length"); i16(grid.l);
  tag(11, "Offset"); i32(3); offset.forEach(i32);
  tag(10, "Blocks");
  tag(10, "Palette");
  grid.names.forEach((n, i) => { tag(3, n); i32(i); });
  u8(0);                             // end Palette
  tag(7, "Data"); i32(bytes.length); raw(Buffer.from(bytes));
  tag(9, "BlockEntities"); u8(10); i32(0);
  u8(0);                             // end Blocks
  u8(0);                             // end Schematic
  u8(0);                             // end root
  return zlib.gzipSync(Buffer.concat(parts));
}

// ── Sponge schematic reader ──────────────────────────────────────────────
function readNbt(buf) {
  let i = 0;
  const str = () => { const n = buf.readUInt16BE(i); i += 2; const s = buf.toString("utf8", i, i + n); i += n; return s; };
  function p(t) {
    switch (t) {
      case 1: return buf.readInt8(i++);
      case 2: { const v = buf.readInt16BE(i); i += 2; return v; }
      case 3: { const v = buf.readInt32BE(i); i += 4; return v; }
      case 4: i += 8; return 0; case 5: i += 4; return 0; case 6: i += 8; return 0;
      case 7: { const n = buf.readInt32BE(i); i += 4; const v = buf.subarray(i, i + n); i += n; return v; }
      case 8: return str();
      case 9: { const et = buf[i++]; const n = buf.readInt32BE(i); i += 4; const a = []; for (let k = 0; k < n; k++) a.push(p(et)); return a; }
      case 10: { const o = {}; for (;;) { const tt = buf[i++]; if (!tt) break; const k = str(); o[k] = p(tt); } return o; }
      case 11: { const n = buf.readInt32BE(i); i += 4; const a = []; for (let k = 0; k < n; k++) { a.push(buf.readInt32BE(i)); i += 4; } return a; }
      case 12: { const n = buf.readInt32BE(i); i += 4 + n * 8; return []; }
    }
  }
  i++; str(); return p(10);
}

/** Reads a .schem: size, block names without "minecraft:" (states kept), and palette ids per block. */
function readSchem(file) {
  const s = readNbt(zlib.gunzipSync(require("fs").readFileSync(file), { finishFlush: zlib.constants.Z_SYNC_FLUSH })).Schematic;
  const W = s.Width, H = s.Height, L = s.Length;
  const names = []; for (const [k, v] of Object.entries(s.Blocks.Palette)) names[v] = k.replace("minecraft:", "");
  const blk = new Uint16Array(W * H * L);
  const d = s.Blocks.Data;
  for (let i = 0, idx = 0; i < d.length; idx++) { let v = 0, sh = 0, c; do { c = d[i++]; v |= (c & 0x7f) << sh; sh += 7; } while (c & 0x80); blk[idx] = v; }
  return { W, H, L, names, blk };
}

module.exports = { Grid, hash, noise2, noise3, fbm2, fbm3, pick, writeSchem, readSchem, lerp };
