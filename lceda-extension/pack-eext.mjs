import fs from 'fs';
import path from 'path';
import zlib from 'zlib';
import { fileURLToPath } from 'url';

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const rootDir = __dirname;
const srcFile = path.join(rootDir, 'src', 'index.js');
const distDir = path.join(rootDir, 'dist');
const distFile = path.join(distDir, 'index.js');
const imagesDir = path.join(rootDir, 'images');
const logoFile = path.join(imagesDir, 'logo.png');
const eextFile = path.join(rootDir, 'lceda-part-radar.eext');

// ---------------------------------------------------------------------------
// 1. Build EasyEDA Pro IIFE bundle (globalName = edaEsbuildExportName)
// ---------------------------------------------------------------------------
fs.mkdirSync(distDir, { recursive: true });
const rawSrc = fs.readFileSync(srcFile, 'utf8');
const exportMatch = rawSrc.match(/export\s*\{([\s\S]*?)\};?\s*$/);
if (!exportMatch) {
  throw new Error('src/index.js must end with an export { ... }; block');
}
const exportedNames = exportMatch[1]
  .split(',')
  .map((s) => s.trim())
  .filter(Boolean);

const bodyWithoutExport = rawSrc.slice(0, exportMatch.index).trimEnd();
const iifeBundle =
  `"use strict";\n` +
  `var edaEsbuildExportName = (() => {\n` +
  `${bodyWithoutExport}\n` +
  `return {\n  ${exportedNames.join(',\n  ')}\n};\n` +
  `})();\n`;

fs.writeFileSync(distFile, iifeBundle, 'utf8');
console.log('[pack-eext] Built dist/index.js');

// ---------------------------------------------------------------------------
// 2. Generate a clean 128x128 PNG icon (zero dependencies)
// ---------------------------------------------------------------------------
function crc32(buf) {
  let c = 0xffffffff;
  for (let i = 0; i < buf.length; i++) {
    c ^= buf[i];
    for (let k = 0; k < 8; k++) {
      c = (c >>> 1) ^ (0xedb88320 & -(c & 1));
    }
  }
  return (c ^ 0xffffffff) >>> 0;
}

function pngChunk(type, data) {
  const len = Buffer.alloc(4);
  len.writeUInt32BE(data.length, 0);
  const typeBuf = Buffer.from(type, 'ascii');
  const crcBuf = Buffer.alloc(4);
  crcBuf.writeUInt32BE(crc32(Buffer.concat([typeBuf, data])), 0);
  return Buffer.concat([len, typeBuf, data, crcBuf]);
}

function generateLogoPng(size = 128) {
  const raw = Buffer.alloc((size * 4 + 1) * size);
  const cx = size / 2;
  const cy = size / 2;

  for (let y = 0; y < size; y++) {
    const rowStart = y * (size * 4 + 1);
    raw[rowStart] = 0; // filter none
    for (let x = 0; x < size; x++) {
      const dx = x - cx;
      const dy = y - cy;
      const dist = Math.hypot(dx, dy);

      // Deep slate background with rounded corners + cyan radar rings + center IC chip
      let r = 15, g = 23, b = 42, a = 255;

      // Radar rings
      if (Math.abs(dist - 48) < 2.2 || Math.abs(dist - 32) < 1.8) {
        r = 56; g = 189; b = 248;
      }
      // Crosshair lines
      if ((Math.abs(dx) < 1.2 || Math.abs(dy) < 1.2) && dist < 52 && dist > 18) {
        r = 56; g = 189; b = 248;
      }
      // Center SMD chip body
      if (Math.abs(dx) <= 14 && Math.abs(dy) <= 14) {
        r = 34; g = 197; b = 94;
        if (Math.abs(dx) <= 8 && Math.abs(dy) <= 8) {
          r = 15; g = 23; b = 42;
        }
      }
      // Corner rounding mask
      const corner = 22;
      const qx = Math.max(0, Math.abs(dx) - (cx - corner));
      const qy = Math.max(0, Math.abs(dy) - (cy - corner));
      if (Math.hypot(qx, qy) > corner) {
        a = 0;
      }

      const idx = rowStart + 1 + x * 4;
      raw[idx] = r;
      raw[idx + 1] = g;
      raw[idx + 2] = b;
      raw[idx + 3] = a;
    }
  }

  const ihdr = Buffer.alloc(13);
  ihdr.writeUInt32BE(size, 0);
  ihdr.writeUInt32BE(size, 4);
  ihdr[8] = 8; // bit depth
  ihdr[9] = 6; // RGBA
  ihdr[10] = 0;
  ihdr[11] = 0;
  ihdr[12] = 0;

  const signature = Buffer.from([137, 80, 78, 71, 13, 10, 26, 10]);
  return Buffer.concat([
    signature,
    pngChunk('IHDR', ihdr),
    pngChunk('IDAT', zlib.deflateSync(raw)),
    pngChunk('IEND', Buffer.alloc(0)),
  ]);
}

fs.mkdirSync(imagesDir, { recursive: true });
fs.writeFileSync(logoFile, generateLogoPng(128));
console.log('[pack-eext] Generated images/logo.png');

// ---------------------------------------------------------------------------
// 3. Minimal ZIP builder -> lceda-part-radar.eext
// ---------------------------------------------------------------------------
function createZipBuffer(entries) {
  const localParts = [];
  const centralParts = [];
  let offset = 0;

  for (const entry of entries) {
    const nameBuf = Buffer.from(entry.name.replace(/\\/g, '/'), 'utf8');
    const uncompressed = entry.data;
    const compressed = zlib.deflateRawSync(uncompressed);
    const crc = crc32(uncompressed);

    const local = Buffer.alloc(30);
    local.writeUInt32LE(0x04034b50, 0);
    local.writeUInt16LE(20, 4); // version needed
    local.writeUInt16LE(0, 6); // flags
    local.writeUInt16LE(8, 8); // deflate
    local.writeUInt16LE(0, 10); // mod time
    local.writeUInt16LE(0, 12); // mod date
    local.writeUInt32LE(crc, 14);
    local.writeUInt32LE(compressed.length, 18);
    local.writeUInt32LE(uncompressed.length, 22);
    local.writeUInt16LE(nameBuf.length, 26);
    local.writeUInt16LE(0, 28);

    localParts.push(local, nameBuf, compressed);

    const central = Buffer.alloc(46);
    central.writeUInt32LE(0x02014b50, 0);
    central.writeUInt16LE(20, 4);
    central.writeUInt16LE(20, 6);
    central.writeUInt16LE(0, 8);
    central.writeUInt16LE(8, 10);
    central.writeUInt16LE(0, 12);
    central.writeUInt16LE(0, 14);
    central.writeUInt32LE(crc, 16);
    central.writeUInt32LE(compressed.length, 20);
    central.writeUInt32LE(uncompressed.length, 24);
    central.writeUInt16LE(nameBuf.length, 28);
    central.writeUInt16LE(0, 30);
    central.writeUInt16LE(0, 32);
    central.writeUInt16LE(0, 34);
    central.writeUInt16LE(0, 36);
    central.writeUInt32LE(0, 38);
    central.writeUInt32LE(offset, 42);

    centralParts.push(central, nameBuf);
    offset += local.length + nameBuf.length + compressed.length;
  }

  const centralBuf = Buffer.concat(centralParts);
  const eocd = Buffer.alloc(22);
  eocd.writeUInt32LE(0x06054b50, 0);
  eocd.writeUInt16LE(0, 4);
  eocd.writeUInt16LE(0, 6);
  eocd.writeUInt16LE(entries.length, 8);
  eocd.writeUInt16LE(entries.length, 10);
  eocd.writeUInt32LE(centralBuf.length, 12);
  eocd.writeUInt32LE(offset, 16);
  eocd.writeUInt16LE(0, 20);

  return Buffer.concat([...localParts, centralBuf, eocd]);
}

const filesToPack = [
  { name: 'extension.json', data: fs.readFileSync(path.join(rootDir, 'extension.json')) },
  { name: 'dist/index.js', data: fs.readFileSync(distFile) },
  { name: 'images/logo.png', data: fs.readFileSync(logoFile) },
];

const eextBytes = createZipBuffer(filesToPack);
fs.writeFileSync(eextFile, eextBytes);
console.log(`[pack-eext] Packed ${eextFile}`);

// Sync into Android APK assets so the mobile app always bundles the latest .eext
const androidAssetsDir = path.join(rootDir, '..', 'android-app', 'app', 'src', 'main', 'assets');
fs.mkdirSync(androidAssetsDir, { recursive: true });
fs.writeFileSync(path.join(androidAssetsDir, 'lceda-part-radar.eext'), eextBytes);
console.log(`[pack-eext] Synced to ${path.join(androidAssetsDir, 'lceda-part-radar.eext')}`);
