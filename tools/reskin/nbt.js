// Tiny NBT reader / writer that keeps every tag and its type, so a schematic can be changed and written back as is.
const zlib = require("zlib");

function read(buf) {
  let p = 0;
  const u8 = () => buf[p++], i16 = () => (p += 2, buf.readInt16BE(p - 2)), u16 = () => (p += 2, buf.readUInt16BE(p - 2));
  const i32 = () => (p += 4, buf.readInt32BE(p - 4)), i64 = () => (p += 8, buf.readBigInt64BE(p - 8));
  const str = () => { const n = u16(); p += n; return buf.toString("utf8", p - n, p); };
  function payload(t) {
    switch (t) {
      case 1: return buf.readInt8(p++);
      case 2: return i16();
      case 3: return i32();
      case 4: return i64();
      case 5: return (p += 4, buf.readFloatBE(p - 4));
      case 6: return (p += 8, buf.readDoubleBE(p - 8));
      case 7: { const n = i32(); p += n; return Buffer.from(buf.subarray(p - n, p)); }
      case 8: return str();
      case 9: { const et = u8(), n = i32(), v = []; for (let i = 0; i < n; i++) v.push(payload(et)); return { list: et, v }; }
      case 10: { const m = new Map(); for (;;) { const tt = u8(); if (!tt) break; const k = str(); m.set(k, { t: tt, v: payload(tt) }); } return m; }
      case 11: { const n = i32(), v = []; for (let i = 0; i < n; i++) v.push(i32()); return v; }
      case 12: { const n = i32(), v = []; for (let i = 0; i < n; i++) v.push(i64()); return v; }
    }
    throw new Error("bad tag " + t);
  }
  const t = u8(), name = str();
  return { t, name, v: payload(t) };
}

function write(root) {
  const parts = [];
  const b = (n, f) => { const x = Buffer.alloc(n); f(x); parts.push(x); };
  const str = (s) => { const x = Buffer.from(s, "utf8"); b(2, (y) => y.writeUInt16BE(x.length)); parts.push(x); };
  function payload(t, v) {
    switch (t) {
      case 1: return b(1, (x) => x.writeInt8(v));
      case 2: return b(2, (x) => x.writeInt16BE(v));
      case 3: return b(4, (x) => x.writeInt32BE(v));
      case 4: return b(8, (x) => x.writeBigInt64BE(v));
      case 5: return b(4, (x) => x.writeFloatBE(v));
      case 6: return b(8, (x) => x.writeDoubleBE(v));
      case 7: b(4, (x) => x.writeInt32BE(v.length)); return parts.push(v);
      case 8: return str(v);
      case 9: b(1, (x) => x.writeUInt8(v.list)); b(4, (x) => x.writeInt32BE(v.v.length)); return v.v.forEach((e) => payload(v.list, e));
      case 10: for (const [k, e] of v) { b(1, (x) => x.writeUInt8(e.t)); str(k); payload(e.t, e.v); } return b(1, (x) => x.writeUInt8(0));
      case 11: b(4, (x) => x.writeInt32BE(v.length)); return v.forEach((e) => b(4, (x) => x.writeInt32BE(e)));
      case 12: b(4, (x) => x.writeInt32BE(v.length)); return v.forEach((e) => b(8, (x) => x.writeBigInt64BE(e)));
    }
  }
  b(1, (x) => x.writeUInt8(root.t)); str(root.name); payload(root.t, root.v);
  return Buffer.concat(parts);
}

const varints = (data, count) => {
  const out = new Int32Array(count); let p = 0, i = 0;
  while (p < data.length && i < count) { let v = 0, s = 0, c; do { c = data[p++]; v |= (c & 127) << s; s += 7; } while (c & 128); out[i++] = v; }
  return out;
};
const toVarints = (arr) => {
  const out = []; for (let v of arr) { while (v & ~127) { out.push((v & 127) | 128); v >>>= 7; } out.push(v); }
  return Buffer.from(out);
};

/** Loads a Sponge v3 .schem: { root, w, h, l, palette: [names], blocks: Int32Array, save(file) }. */
function loadSchem(file) {
  const fs = require("fs");
  const root = read(zlib.gunzipSync(fs.readFileSync(file)));
  const sch = root.v.has("Schematic") ? root.v.get("Schematic").v : root.v;
  const w = sch.get("Width").v, h = sch.get("Height").v, l = sch.get("Length").v;
  const B = sch.get("Blocks").v, pal = B.get("Palette").v;
  const palette = [];
  for (const [k, e] of pal) palette[e.v] = k;
  const blocks = varints(B.get("Data").v, w * h * l);
  return {
    root, w, h, l, palette, blocks,
    idx: (x, y, z) => x + z * w + y * w * l,
    save(out) {
      const m = new Map();
      this.palette.forEach((k, i) => m.set(k, { t: 3, v: i }));
      B.set("Palette", { t: 10, v: m });
      B.set("Data", { t: 7, v: toVarints(this.blocks) });
      fs.writeFileSync(out, zlib.gzipSync(write(root)));
    },
  };
}

module.exports = { read, write, loadSchem };
