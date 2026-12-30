import { inflateRawSync } from 'node:zlib';
import { AppError } from '../../lib/errors';

/** Lines of a spreadsheet as text, from an .xlsx or .csv file. Only the first sheet. */
export function readTable(file: Buffer): string[][] {
  if (file.length > 3 && file.readUInt32LE(0) === 0x04034b50) return readXlsx(file);
  if (file.length > 8 && file.readUInt32BE(0) === 0xd0cf11e0) throw unreadable('Guarda el archivo como .xlsx o .csv.'); // the old .xls
  return readCsv(file);
}

const unreadable = (cause: string) => new AppError('IMPORT_UNREADABLE', undefined, { cause });
const MAX_LINES = 2000;

// ---- csv ----

export function readCsv(file: Buffer): string[][] {
  let text: string;
  if (file[0] === 0xff && file[1] === 0xfe) text = file.toString('utf16le');
  else {
    try {
      text = new TextDecoder('utf-8', { fatal: true }).decode(file);
    } catch {
      text = new TextDecoder('windows-1252').decode(file); // Excel in Spanish
    }
  }
  text = text.replace(/^\uFEFF/, '');
  if (text.includes('\0')) throw unreadable('binary file');
  const first = text.split(/\r?\n/).find((l) => l.trim()) ?? '';
  const count = (c: string) => first.split(c).length;
  const sep = [';', '\t', ','].reduce((a, b) => (count(b) > count(a) ? b : a));

  const rows: string[][] = [];
  let row: string[] = [];
  let cell = '';
  let quoted = false;
  const endRow = () => {
    row.push(cell);
    rows.push(row);
    [row, cell] = [[], ''];
  };
  for (let i = 0; i < text.length && rows.length < MAX_LINES; i++) {
    const c = text[i];
    if (quoted) {
      if (c !== '"') cell += c;
      else if (text[i + 1] === '"') [cell, i] = [cell + '"', i + 1];
      else quoted = false;
    } else if (c === '"' && !cell.trim()) [quoted, cell] = [true, ''];
    else if (c === sep) {
      row.push(cell);
      cell = '';
    } else if (c === '\n') endRow();
    else if (c !== '\r') cell += c;
  }
  if (cell || row.length) endRow();
  return rows.map((r) => r.map((c) => c.trim()));
}

// ---- xlsx: a zip with one XML per sheet ----

/** Unpacked size of each part: a small file can be made to unpack into gigabytes. */
const MAX_PART = 20 * 1024 * 1024;

function unzip(file: Buffer): (name: string) => string | null {
  const from = Math.max(0, file.length - 65_557);
  const end = file.lastIndexOf(Buffer.from([0x50, 0x4b, 5, 6]));
  if (end < from) throw unreadable('zip without directory');
  const entries = new Map<string, { method: number; size: number; at: number }>();
  let p = file.readUInt32LE(end + 16);
  for (let n = file.readUInt16LE(end + 10); n > 0; n--) {
    if (file.readUInt32LE(p) !== 0x02014b50) throw unreadable('bad zip directory');
    const nameLength = file.readUInt16LE(p + 28);
    entries.set(file.toString('utf8', p + 46, p + 46 + nameLength), { method: file.readUInt16LE(p + 10), size: file.readUInt32LE(p + 20), at: file.readUInt32LE(p + 42) });
    p += 46 + nameLength + file.readUInt16LE(p + 30) + file.readUInt16LE(p + 32);
  }
  return (name) => {
    const e = entries.get(name);
    if (!e) return null;
    const start = e.at + 30 + file.readUInt16LE(e.at + 26) + file.readUInt16LE(e.at + 28);
    const packed = file.subarray(start, start + e.size);
    return (e.method === 0 ? packed : inflateRawSync(packed, { maxOutputLength: MAX_PART })).toString('utf8');
  };
}

const ENTITIES: Record<string, string> = { amp: '&', lt: '<', gt: '>', quot: '"', apos: "'" };
const decode = (s: string) =>
  s.replace(/&(#x[0-9a-f]+|#\d+|\w+);/gi, (all, e: string) => {
    if (e[0] !== '#') return ENTITIES[e] ?? all;
    const code = e[1].toLowerCase() === 'x' ? parseInt(e.slice(2), 16) : Number(e.slice(1));
    return code <= 0x10ffff ? String.fromCodePoint(code) : '';
  });
/** The <t> texts of a cell; the phonetic guides (<rPh>) are not part of it. */
const texts = (xml: string) =>
  [...xml.replace(/<(?:\w+:)?rPh\b[^]*?<\/(?:\w+:)?rPh>/g, '').matchAll(/<(?:\w+:)?t(?:\s[^>]*)?>([^<]*)<\/(?:\w+:)?t>/g)].map((m) => decode(m[1])).join('');
const attr = (tag: string, name: string) => new RegExp(`\\s${name}="([^"]*)"`).exec(tag)?.[1];

function readXlsx(file: Buffer): string[][] {
  try {
    const part = unzip(file);
    const workbook = part('xl/workbook.xml') ?? '';
    const sheet = /<(?:\w+:)?sheet\s[^>]*>/.exec(workbook)?.[0] ?? '';
    const id = attr(sheet, '(?:\\w+:)?id');
    const link = [...(part('xl/_rels/workbook.xml.rels') ?? '').matchAll(/<(?:\w+:)?Relationship\s[^>]*>/g)].map((m) => m[0]).find((r) => attr(r, 'Id') === id);
    const target = (link && attr(link, 'Target')) ?? 'worksheets/sheet1.xml';
    const xml = part(target.startsWith('/') ? target.slice(1) : `xl/${target}`);
    if (!xml) throw unreadable('no sheet');
    const shared = [...(part('xl/sharedStrings.xml') ?? '').matchAll(/<(?:\w+:)?si>([^]*?)<\/(?:\w+:)?si>/g)].map((m) => texts(m[1]));

    const rows: string[][] = [];
    for (const r of xml.matchAll(/<(?:\w+:)?row(\s[^>]*)?>([^]*?)<\/(?:\w+:)?row>/g)) {
      const at = Number(attr(r[1] ?? '', 'r') ?? rows.length + 1);
      if (!(at >= 1) || at > MAX_LINES) break;
      const row: string[] = [];
      for (const c of r[2].matchAll(/<(?:\w+:)?c(\s[^>]*?)?(?:\/>|>([^]*?)<\/(?:\w+:)?c>)/g)) {
        const letters = /^[A-Z]{1,2}/.exec(attr(c[1] ?? '', 'r') ?? '')?.[0];
        const col = letters ? [...letters].reduce((n, l) => n * 26 + l.charCodeAt(0) - 64, 0) - 1 : row.length;
        const value = /<(?:\w+:)?v(?:\s[^>]*)?>([^<]*)</.exec(c[2] ?? '')?.[1] ?? '';
        const type = attr(c[1] ?? '', 't');
        row[col] = (type === 's' ? (shared[Number(value)] ?? '') : type === 'inlineStr' ? texts(c[2] ?? '') : decode(value)).trim();
      }
      rows[at - 1] = Array.from(row, (v) => v ?? '');
    }
    return Array.from(rows, (r) => r ?? []);
  } catch (err) {
    throw err instanceof AppError ? err : new AppError('IMPORT_UNREADABLE', undefined, { cause: err });
  }
}
