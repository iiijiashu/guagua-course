// Red-team probe for defect 1: BOUNDSHEET (0x0085) byte layout in a real BIFF8 workbook.
// Extracts the Workbook stream from the OLE2 container, prints payload[4] (grbit lo = visibility),
// payload[5] (grbit hi = sheet type) and payload[6] (cch = sheet-name length) for every BOUNDSHEET,
// then evaluates the production condition `payload[6].toInt() == 0` (XlsWorkbookReader.kt:314).
'use strict';
const fs = require('node:fs');
const path = require('node:path');

const FILE = path.join(__dirname, '..', '..', 'app', 'src', 'test', 'resources', 'nwpu_class_timetable.xls');
const data = fs.readFileSync(FILE);

// ---- minimal OLE2/CFB reader (mirrors XlsWorkbookReader.Ole2Container) ----
const u16 = (buf, off) => buf[off] | (buf[off + 1] << 8);
const u32 = (buf, off) => (buf[off] | (buf[off + 1] << 8) | (buf[off + 2] << 16) | (buf[off + 3] << 24)) >>> 0;
const ENDOFCHAIN = 0xfffffffe, FREESECT = 0xffffffff;

const sectorShift = u16(data, 30);
const sectorSize = 1 << sectorShift;
const miniCutoff = u32(data, 56);
const firstDirSector = u32(data, 48);
const firstMiniFatSector = u32(data, 60);
const miniFatCount = u32(data, 64);
const firstDifatSector = u32(data, 68);
const difatCount = u32(data, 72);

const difat = [];
for (let i = 0; i < 109; i++) {
  const v = u32(data, 76 + 4 * i);
  if (v !== FREESECT && v !== ENDOFCHAIN) difat.push(v);
}
{
  let sector = firstDifatSector, left = difatCount;
  while (sector !== ENDOFCHAIN && left > 0) {
    const off = 512 + sector * sectorSize;
    for (let i = 0; i < sectorSize / 4 - 1; i++) {
      const v = u32(data, off + 4 * i);
      if (v !== FREESECT && v !== ENDOFCHAIN) difat.push(v);
    }
    sector = u32(data, off + sectorSize - 4);
    left--;
  }
}
const perSector = sectorSize / 4;
const fat = new Int32Array(difat.length * perSector).fill(FREESECT);
difat.forEach((fatSector, index) => {
  const off = 512 + fatSector * sectorSize;
  for (let i = 0; i < perSector; i++) fat[index * perSector + i] = u32(data, off + 4 * i);
});

function readChain(start, size) {
  const out = [];
  let sector = start, remaining = size, guard = 0;
  while (sector !== ENDOFCHAIN && remaining > 0) {
    if (guard++ > fat.length + 1 || sector < 0 || sector >= fat.length) break; // guard mirrors Kotlin version
    const off = 512 + sector * sectorSize;
    const take = Math.min(sectorSize, remaining);
    out.push(Buffer.from(data.subarray(off, off + take)));
    remaining -= take;
    sector = fat[sector];
  }
  return Buffer.concat(out);
}

const dirBytes = readChain(firstDirSector, Number.MAX_SAFE_INTEGER);
const entries = [];
for (let off = 0; off + 128 <= dirBytes.length; off += 128) {
  const nameLength = u16(dirBytes, off + 64);
  const type = dirBytes[off + 66];
  if (nameLength >= 2 && (type === 1 || type === 2 || type === 5)) {
    const chars = nameLength / 2 - 1;
    let name = '';
    for (let i = 0; i < Math.min(chars, 31); i++) {
      name += String.fromCharCode(dirBytes[off + 2 * i] | (dirBytes[off + 2 * i + 1] << 8));
    }
    entries.push({ name, type, start: u32(dirBytes, off + 116), size: Number(u32(dirBytes, off + 120)) });
  }
}
const root = entries.find((e) => e.type === 5);
const miniFatBytes = readChain(firstMiniFatSector, miniFatCount * sectorSize);
const miniFat = new Int32Array(miniFatBytes.length / 4);
for (let i = 0; i < miniFat.length; i++) miniFat[i] = u32(miniFatBytes, 4 * i);
const miniStream = root.size > 0 ? readChain(root.start, root.size) : Buffer.alloc(0);

function readMiniChain(start, size) {
  const out = [];
  let sector = start, remaining = size;
  while (sector !== ENDOFCHAIN && remaining > 0) {
    const off = sector * 64;
    const take = Math.min(64, remaining);
    out.push(Buffer.from(miniStream.subarray(off, off + take)));
    remaining -= take;
    sector = miniFat[sector];
  }
  return Buffer.concat(out);
}

function stream(name) {
  const entry = entries.find((e) => e.type === 2 && e.name.toUpperCase() === name);
  if (!entry) return null;
  return entry.size >= miniCutoff ? readChain(entry.start, entry.size) : readMiniChain(entry.start, entry.size);
}

const workbook = stream('WORKBOOK') || stream('BOOK');
if (!workbook) throw new Error('Workbook stream not found');

console.log('== BOUNDSHEET (0x0085) probe:', path.basename(FILE), `(${data.length} bytes, Workbook stream ${workbook.length} bytes) ==`);
console.log('BIFF record layout per [MS-XLS] 2.5.191 BOUNDSHEET:');
console.log('  payload[0..3]=lbPlyPos, payload[4..5]=grbit(4=hsState:0 visible/1 hidden/2 veryHidden, 5=dt), payload[6]=cch, payload[7]=A bit flags');

let count = 0;
let anyRecordAccepted = false;
let anyHidden = false;
const hiddenNames = [];
let position = 0;
const sheetStarts = [];
while (position + 4 <= workbook.length) {
  const id = u16(workbook, position);
  const length = u16(workbook, position + 2);
  const payload = workbook.subarray(position + 4, position + 4 + length);
  if (id === 0x0085) {
    count++;
    const lbPlyPos = u32(payload, 0);
    const hsState = payload[4] & 0x03;
    const dt = payload[5];
    const cch = payload[6];
    const flags = payload[7];
    const chars = payload.subarray(8, 8 + cch);
    const name = (flags & 0x01) ? Buffer.from(chars).swap16().toString('utf16le') : Buffer.from(chars).toString('latin1');
    const productionCondition = payload[6] === 0;
    if (productionCondition) anyRecordAccepted = true;
    if (hsState !== 0) { anyHidden = true; hiddenNames.push(name); }
    sheetStarts.push(lbPlyPos);
    console.log(`  BOUNDSHEET#${count}: lbPlyPos=${lbPlyPos} payload[4]=0x${payload[4].toString(16).padStart(2, '0')} (hsState=${hsState}) payload[5]=0x${payload[5].toString(16).padStart(2, '0')} (dt=${dt}) payload[6]=${cch} payload[7]=0x${flags.toString(16).padStart(2, '0')} name="${name}"`);
    console.log(`    -> production guard payload[6]==0 evaluates to: ${productionCondition} (sheet accepted into sheetPositions? ${productionCondition})`);
  }
  position += 4 + length;
}
console.log(`Total BOUNDSHEET records: ${count}`);
console.log(`Records accepted by guard payload[6]==0: ${anyRecordAccepted ? 'some' : 'NONE'} -> sheetPositions.size stays 0`);
console.log(`Hidden sheets present (hsState!=0): ${anyHidden ? 'yes (' + hiddenNames.join(', ') + ') - never filtered' : 'no'}`);
console.log(`=> sheetPositions.size stays 0 on this real workbook`);

// Cross-check: how many worksheet BOF blocks exist (what sheetsByStart would hold).
let bofType10 = 0;
position = 0;
while (position + 4 <= workbook.length) {
  const id = u16(workbook, position);
  const length = u16(workbook, position + 2);
  const payload = workbook.subarray(position + 4, position + 4 + length);
  if (id === 0x0809 && payload.length >= 4 && u16(payload, 2) === 0x0010) bofType10++;
  position += 4 + length;
}
console.log(`Worksheet-globals BOF (type 0x0010) blocks found: ${bofType10} (sheetsByStart.size will be ${bofType10})`);
console.log(`Ordered fallback taken? sheetPositions.size(0) != sheetsByStart.size(${bofType10}) -> ${bofType10 > 0 ? 'YES, order falls back to LinkedHashMap insertion order (lines 330-331)' : 'no'}`);
console.log('MAX_SHEETS check (line 315) is inside the dead branch -> unreachable dead code');
