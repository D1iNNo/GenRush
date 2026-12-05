// Draws GenRush's rank badges and logo and writes them as an ItemsAdder content folder (namespace "genrush"):
//   out/genrush/configs/genrush.yml                          registers the namespace
//   out/genrush/resourcepack/assets/genrush/textures/...      badges/<rank>.png, gui/logo.png
//   out/genrush/resourcepack/assets/genrush/font/badges.json  genrush:badges, one character per rank (RANKS order)
//   out/genrush/resourcepack/assets/genrush/font/logo.json    genrush:logo:  = sidebar title,  = tab header
//
// Usage: node badges.js   then copy out/genrush to plugins/ItemsAdder/contents/ and run /iazip.
// Change RANKS (text, colours) and run it again. The characters are listed in out/characters.txt.
const fs = require('fs'), zlib = require('zlib'), path = require('path');

// id: [text, fill colours left to right (a gradient), border colour]. Order = characters , ...
const RANKS = [
  ['owner',   'OWNER',   ['#E52D27', '#FF7A2F'], '#5A0E0B'],
  ['admin',   'ADMIN',   ['#FF4D4D', '#D62F2F'], '#550F0F'],
  ['mod',     'MOD',     ['#3D8BFF', '#2563D9'], '#0E2556'],
  ['helper',  'HELPER',  ['#33DB74', '#1FA956'], '#0B4021'],
  ['builder', 'BUILDER', ['#FFB300', '#FF8F00'], '#5A3300'],
  ['spirit',  'SPIRIT',  ['#7FE3FF', '#4FB8F0'], '#103E57'],
  ['golem',   'GOLEM',   ['#9DB06B', '#6F8A47'], '#26321A'],
  ['wyvern',  'WYVERN',  ['#29D98B', '#11A38F'], '#06402F'],
  ['phoenix', 'PHOENIX', ['#FF5A1F', '#FFC23C'], '#5E1C05'],
  ['dragon',  'DRAGON',  ['#A020FF', '#FF2A5C'], '#38074F'],
];
const FIRST_CHAR = 0xE100;
const LOGO = { text: 'GENSRUSH', colours: ['#FFD43B', '#FF8A1F', '#FF4F1F'], outline: '#2B1204', scale: 3 };

// ---------------------------------------------------------------- 5 px pixel font (rows top to bottom)
const FONT = {
  A: ['.#.', '#.#', '###', '#.#', '#.#'], B: ['##.', '#.#', '##.', '#.#', '##.'], C: ['.##', '#..', '#..', '#..', '.##'],
  D: ['##.', '#.#', '#.#', '#.#', '##.'], E: ['###', '#..', '##.', '#..', '###'], F: ['###', '#..', '##.', '#..', '#..'],
  G: ['.##', '#..', '#.#', '#.#', '.##'], H: ['#.#', '#.#', '###', '#.#', '#.#'], I: ['###', '.#.', '.#.', '.#.', '###'],
  J: ['..#', '..#', '..#', '#.#', '.#.'], K: ['#.#', '#.#', '##.', '#.#', '#.#'], L: ['#..', '#..', '#..', '#..', '###'],
  M: ['#...#', '##.##', '#.#.#', '#...#', '#...#'], N: ['#..#', '##.#', '#.##', '#..#', '#..#'], O: ['.#.', '#.#', '#.#', '#.#', '.#.'],
  P: ['##.', '#.#', '##.', '#..', '#..'], Q: ['.#.', '#.#', '#.#', '##.', '.##'], R: ['##.', '#.#', '##.', '#.#', '#.#'],
  S: ['.##', '#..', '.#.', '..#', '##.'], T: ['###', '.#.', '.#.', '.#.', '.#.'], U: ['#.#', '#.#', '#.#', '#.#', '###'],
  V: ['#.#', '#.#', '#.#', '#.#', '.#.'], W: ['#...#', '#...#', '#.#.#', '##.##', '#...#'], X: ['#.#', '#.#', '.#.', '#.#', '#.#'],
  Y: ['#.#', '#.#', '.#.', '.#.', '.#.'], Z: ['###', '..#', '.#.', '#..', '###'], '+': ['...', '.#.', '###', '.#.', '...'],
  ' ': ['.', '.', '.', '.', '.'],
};
const textWidth = t => [...t].reduce((w, ch, i) => w + FONT[ch][0].length + (i ? 1 : 0), 0);
function drawText(img, t, x0, y0, scale, colour) {
  let x = x0;
  for (const ch of t) {
    const g = FONT[ch];
    for (let r = 0; r < 5; r++) for (let c = 0; c < g[r].length; c++)
      if (g[r][c] === '#') for (let a = 0; a < scale; a++) for (let b = 0; b < scale; b++) img.set(x + c * scale + a, y0 + r * scale + b, colour(x + c * scale + a, y0 + r * scale + b));
    x += (g[0].length + 1) * scale;
  }
}

// ---------------------------------------------------------------- image + PNG (8-bit RGBA)
const hex = h => [parseInt(h.slice(1, 3), 16), parseInt(h.slice(3, 5), 16), parseInt(h.slice(5, 7), 16), 255];
const mix = (a, b, t) => a.map((v, i) => Math.round(v + (b[i] - v) * t));
const shade = (c, f) => [...c.slice(0, 3).map(v => Math.max(0, Math.min(255, Math.round(v * f)))), c[3]];
function gradient(stops, t) {
  const cs = stops.map(hex);
  if (cs.length === 1) return cs[0];
  const p = Math.max(0, Math.min(1, t)) * (cs.length - 1), i = Math.min(cs.length - 2, Math.floor(p));
  return mix(cs[i], cs[i + 1], p - i);
}
class Img {
  constructor(w, h) { this.w = w; this.h = h; this.px = Buffer.alloc(w * h * 4); }
  set(x, y, c) { if (x < 0 || y < 0 || x >= this.w || y >= this.h) return; this.px.set(c, (y * this.w + x) * 4); }
  get(x, y) { if (x < 0 || y < 0 || x >= this.w || y >= this.h) return [0, 0, 0, 0]; const i = (y * this.w + x) * 4; return [...this.px.subarray(i, i + 4)]; }
}
const CRC = (() => { const t = []; for (let n = 0; n < 256; n++) { let c = n; for (let k = 0; k < 8; k++) c = c & 1 ? 0xedb88320 ^ (c >>> 1) : c >>> 1; t[n] = c >>> 0; } return t; })();
const crc = buf => { let c = 0xffffffff; for (const b of buf) c = CRC[(c ^ b) & 0xff] ^ (c >>> 8); return (c ^ 0xffffffff) >>> 0; };
function png(img) {
  const chunk = (type, data) => {
    const len = Buffer.alloc(4); len.writeUInt32BE(data.length);
    const td = Buffer.concat([Buffer.from(type, 'ascii'), data]), c = Buffer.alloc(4); c.writeUInt32BE(crc(td));
    return Buffer.concat([len, td, c]);
  };
  const ihdr = Buffer.alloc(13); ihdr.writeUInt32BE(img.w, 0); ihdr.writeUInt32BE(img.h, 4); ihdr[8] = 8; ihdr[9] = 6;
  const raw = Buffer.alloc(img.h * (img.w * 4 + 1));
  for (let y = 0; y < img.h; y++) img.px.copy(raw, y * (img.w * 4 + 1) + 1, y * img.w * 4, (y + 1) * img.w * 4);
  return Buffer.concat([Buffer.from([137, 80, 78, 71, 13, 10, 26, 10]), chunk('IHDR', ihdr), chunk('IDAT', zlib.deflateSync(raw)), chunk('IEND', Buffer.alloc(0))]);
}

// ---------------------------------------------------------------- badge: 9 px pill, gradient fill, white text with shadow
function badge([, text, fill, border]) {
  const w = textWidth(text) + 8, h = 9, img = new Img(w, h), b = hex(border);
  for (let y = 0; y < h; y++) for (let x = 0; x < w; x++) {
    const corner = (x === 0 || x === w - 1) && (y === 0 || y === h - 1);
    if (corner) continue;
    const edge = x === 0 || y === 0 || x === w - 1 || y === h - 1;
    if (edge) { img.set(x, y, b); continue; }
    let c = gradient(fill, (x - 1) / (w - 3));
    if (y === 1) c = shade(c, 1.18);           // light top edge
    else if (y >= h - 3) c = shade(c, 0.86);   // darker bottom
    img.set(x, y, c);
  }
  drawText(img, text, 5, 3, 1, (x, y) => shade(gradient(fill, (x - 1) / (w - 3)), 0.45));  // shadow
  drawText(img, text, 4, 2, 1, () => [255, 255, 255, 255]);
  return img;
}

// ---------------------------------------------------------------- logo: big gradient letters, outline, drop shadow
function logo() {
  const s = LOGO.scale, tw = textWidth(LOGO.text) * s, th = 5 * s, w = tw + 4, h = th + 5;
  const img = new Img(w, h), letters = new Img(w, h);
  drawText(letters, LOGO.text, 2, 2, s, (x, y) => {
    const c = gradient(LOGO.colours, (y - 2) / (th - 1));
    return (y - 2) % s === 0 && (y - 2) / s < 1 ? shade(c, 1.12) : c;   // lighter top row
  });
  const on = (x, y) => letters.get(x, y)[3] > 0, o = hex(LOGO.outline);
  for (let y = 0; y < h; y++) for (let x = 0; x < w; x++) {
    if (on(x, y)) { img.set(x, y, letters.get(x, y)); continue; }
    let near = false;
    for (let dy = -1; dy <= 1 && !near; dy++) for (let dx = -1; dx <= 1; dx++) if (on(x + dx, y + dy)) { near = true; break; }
    if (near) img.set(x, y, o);
    else if (on(x - 1, y - 2) || on(x, y - 2)) img.set(x, y, [0, 0, 0, 110]);   // shadow under the outline
  }
  return img;
}

// ---------------------------------------------------------------- write the ItemsAdder folder
const out = path.join(__dirname, 'out', 'genrush'), assets = path.join(out, 'resourcepack', 'assets', 'genrush');
fs.rmSync(path.join(__dirname, 'out'), { recursive: true, force: true });
for (const d of ['configs', 'resourcepack/assets/genrush/textures/badges', 'resourcepack/assets/genrush/textures/gui', 'resourcepack/assets/genrush/font'])
  fs.mkdirSync(path.join(out, d), { recursive: true });
fs.writeFileSync(path.join(out, 'configs', 'genrush.yml'),
  '# GenRush pack files (tools/badges): rank badges (font genrush:badges) and the logo (font genrush:logo).\ninfo:\n  namespace: genrush\n');

const providers = [], lines = [];
RANKS.forEach((r, i) => {
  fs.writeFileSync(path.join(assets, 'textures', 'badges', r[0] + '.png'), png(badge(r)));
  const ch = String.fromCharCode(FIRST_CHAR + i);
  providers.push({ type: 'bitmap', file: `genrush:badges/${r[0]}.png`, ascent: 8, height: 9, chars: [ch] });
  lines.push(`${r[0]}: \\u${(FIRST_CHAR + i).toString(16).toUpperCase()}`);
});
fs.writeFileSync(path.join(assets, 'font', 'badges.json'), JSON.stringify({ providers }, null, 2));

const lg = logo();
fs.writeFileSync(path.join(assets, 'textures', 'gui', 'logo.png'), png(lg));
fs.writeFileSync(path.join(assets, 'font', 'logo.json'), JSON.stringify({ providers: [
  { type: 'bitmap', file: 'genrush:gui/logo.png', ascent: lg.h - 1, height: lg.h, chars: [''] },       // sidebar title (drawn upwards, off the first line)
  { type: 'bitmap', file: 'genrush:gui/logo.png', ascent: 4, height: lg.h * 2, chars: [''] },    // tab header (2x)
] }, null, 2));
lines.push('logo (sidebar): \\uE000', 'logo (tab, 2x): \\uE001');
fs.writeFileSync(path.join(__dirname, 'out', 'characters.txt'), lines.join('\n') + '\n');

// preview: every badge and the logo on a dark background, scaled 4x
const pw = Math.max(lg.w, ...RANKS.map(r => textWidth(r[1]) + 8)) + 4, ph = lg.h + 4 + RANKS.length * 11, prev = new Img(pw * 4, ph * 4);
const blit = (img, ox, oy) => { for (let y = 0; y < img.h; y++) for (let x = 0; x < img.w; x++) { const c = img.get(x, y); if (c[3]) for (let a = 0; a < 16; a++) prev.set((ox + x) * 4 + (a & 3), (oy + y) * 4 + (a >> 2), c[3] === 255 ? c : mix([40, 40, 48, 255], [...c.slice(0, 3), 255], c[3] / 255)); } };
for (let i = 0; i < prev.w * prev.h; i++) prev.px.set([40, 40, 48, 255], i * 4);
blit(lg, 2, 2);
RANKS.forEach((r, i) => blit(badge(r), 2, lg.h + 4 + i * 11));
fs.writeFileSync(path.join(__dirname, 'out', 'preview.png'), png(prev));
console.log('Wrote ' + RANKS.length + ' badges and the logo to ' + out);
