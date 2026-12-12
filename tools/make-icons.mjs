// Draws the app icon (three prompt lines under a camera dot) as PNGs.
// Run: node tools/make-icons.mjs   (no dependencies)
import { deflateSync } from 'node:zlib';
import { writeFileSync, mkdirSync } from 'node:fs';

const BG = [11, 11, 12];
const crcTable = new Uint32Array(256).map((_, n) => { let c = n; for (let k = 0; k < 8; k++) c = c & 1 ? 0xedb88320 ^ (c >>> 1) : c >>> 1; return c >>> 0; });
const crc = (buf) => { let c = 0xffffffff; for (const b of buf) c = crcTable[(c ^ b) & 0xff] ^ (c >>> 8); return (c ^ 0xffffffff) >>> 0; };
function chunk(type, data) {
  const len = Buffer.alloc(4); len.writeUInt32BE(data.length);
  const td = Buffer.concat([Buffer.from(type), data]);
  const c = Buffer.alloc(4); c.writeUInt32BE(crc(td));
  return Buffer.concat([len, td, c]);
}
function png(size, rgba) {
  const raw = Buffer.alloc((size * 4 + 1) * size);
  for (let y = 0; y < size; y++) { raw[y * (size * 4 + 1)] = 0; rgba.copy(raw, y * (size * 4 + 1) + 1, y * size * 4, (y + 1) * size * 4); }
  const ihdr = Buffer.alloc(13); ihdr.writeUInt32BE(size, 0); ihdr.writeUInt32BE(size, 4); ihdr[8] = 8; ihdr[9] = 6;
  return Buffer.concat([Buffer.from([137, 80, 78, 71, 13, 10, 26, 10]), chunk('IHDR', ihdr), chunk('IDAT', deflateSync(raw, { level: 9 })), chunk('IEND', Buffer.alloc(0))]);
}

// shapes in a 0..1 square; `safe` shrinks everything for maskable icons
function shapes(safe) {
  const k = safe ? 0.78 : 1, o = (1 - k) / 2;
  const R = (x, y, w, h, r, col) => ({ kind: 'rect', x: o + x * k, y: o + y * k, w: w * k, h: h * k, r: r * k, col });
  return [
    { kind: 'circle', cx: 0.5, cy: o + 0.2 * k, r: 0.045 * k, col: [255, 212, 0, 255] },
    R(0.2, 0.36, 0.48, 0.085, 0.0425, [255, 255, 255, 90]),
    R(0.2, 0.5, 0.6, 0.085, 0.0425, [255, 212, 0, 255]),
    R(0.2, 0.64, 0.42, 0.085, 0.0425, [255, 255, 255, 235]),
  ];
}
function inside(s, x, y) {
  if (s.kind === 'circle') return (x - s.cx) ** 2 + (y - s.cy) ** 2 <= s.r ** 2;
  const cx = Math.max(s.x + s.r, Math.min(x, s.x + s.w - s.r));
  const cy = Math.max(s.y + s.r, Math.min(y, s.y + s.h - s.r));
  return (x - cx) ** 2 + (y - cy) ** 2 <= s.r ** 2;
}
function draw(size, safe) {
  const out = Buffer.alloc(size * size * 4);
  const list = shapes(safe), ss = 4;
  for (let y = 0; y < size; y++) for (let x = 0; x < size; x++) {
    let r = 0, g = 0, b = 0;
    for (let sy = 0; sy < ss; sy++) for (let sx = 0; sx < ss; sx++) {
      const u = (x + (sx + 0.5) / ss) / size, v = (y + (sy + 0.5) / ss) / size;
      let c = [...BG];
      for (const s of list) if (inside(s, u, v)) { const a = s.col[3] / 255; c = c.map((ch, i) => ch * (1 - a) + s.col[i] * a); }
      r += c[0]; g += c[1]; b += c[2];
    }
    const n = ss * ss, i = (y * size + x) * 4;
    out[i] = Math.round(r / n); out[i + 1] = Math.round(g / n); out[i + 2] = Math.round(b / n); out[i + 3] = 255;
  }
  return png(size, out);
}

mkdirSync('web/icons', { recursive: true });
for (const s of [180, 192, 512]) writeFileSync(`web/icons/icon-${s}.png`, draw(s, false));
writeFileSync('web/icons/icon-maskable-512.png', draw(512, true));
console.log('icons written to web/icons');
