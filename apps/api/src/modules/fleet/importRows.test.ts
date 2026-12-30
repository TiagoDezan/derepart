import { execFileSync } from 'node:child_process';
import { mkdirSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import path from 'node:path';
import { describe, expect, it } from 'vitest';
import { importRows } from './importRows';
import { readTable } from './spreadsheet';
import { fitPieces } from './split';

const read = (text: string, encoding: BufferEncoding = 'utf8') => importRows(readTable(Buffer.from(text, encoding)));

/** The parts Excel writes, packed with the system's zip. */
function xlsx(sheet: string, shared: string) {
  const dir = mkdtempSync(path.join(tmpdir(), 'xlsx-'));
  try {
    mkdirSync(path.join(dir, 'xl/worksheets'), { recursive: true });
    mkdirSync(path.join(dir, 'xl/_rels'));
    writeFileSync(path.join(dir, 'xl/workbook.xml'), '<workbook><sheets><sheet name="Hoja1" sheetId="1" r:id="rId3"/></sheets></workbook>');
    writeFileSync(path.join(dir, 'xl/_rels/workbook.xml.rels'), '<Relationships><Relationship Id="rId1" Target="styles.xml"/><Relationship Id="rId3" Target="worksheets/sheet7.xml"/></Relationships>');
    writeFileSync(path.join(dir, 'xl/worksheets/sheet7.xml'), sheet);
    writeFileSync(path.join(dir, 'xl/sharedStrings.xml'), shared);
    execFileSync('zip', ['-qr', 'a.xlsx', 'xl'], { cwd: dir });
    return readFileSync(path.join(dir, 'a.xlsx'));
  } finally {
    rmSync(dir, { recursive: true });
  }
}

describe('spreadsheets', () => {
  it('understands addresses in one cell', () => {
    const rows = read('Dirección\n"Calle Real 4, 2º B, 29640 Fuengirola"\n"Avda. de Andalucía, 12, Málaga"\nPlaza Mayor s/n\n');
    expect(rows.map((r) => [r.street, r.number, r.complement, r.postalCode, r.city])).toEqual([
      ['Calle Real', '4', '2º B', '29640', 'Fuengirola'],
      ['Avenida de Andalucía', '12', null, null, 'Málaga'],
      ['Plaza Mayor', 's/n', null, null, null],
    ]);
  });

  it('takes the columns by their title, in any order and after a heading', () => {
    const [r] = read('Reparto del lunes;;;;;;;\n;;;;;;;\nTeléfono;Calle;Nº;Piso/Puerta;C.P.;Población;Franja horaria;Competencias\n600 11 22 33;Larios;5;3º A;8001;Barcelona;De 9:30 a 14h;Frío, Grúa\n;;;;;;;\n');
    expect(r).toMatchObject({ line: 4, phone: '600 11 22 33', street: 'Larios', number: '5', complement: '3º A', postalCode: '08001', city: 'Barcelona', timeWindowStart: '09:30', timeWindowEnd: '14:00', skills: ['Frío', 'Grúa'] });
  });

  it('reads quotes, line breaks inside a cell and other languages', () => {
    const rows = read('Name,Address,Notes,From,To\r\n"Smith, ""Bob""","Calle Sol 3","Ring twice\nblue door",9,1 pm\r\n');
    expect(rows).toMatchObject([{ recipientName: 'Smith, "Bob"', notes: 'Ring twice blue door', timeWindowStart: '09:00', timeWindowEnd: '13:00' }]);
    expect(read('Endereço;Cidade\nRua Augusta 10;Lisboa')[0]).toMatchObject({ street: 'Rua Augusta', number: '10', city: 'Lisboa' });
  });

  it('reads an Excel file, with empty cells and hours as a fraction of the day', () => {
    const shared = '<sst><si><t>Dirección</t></si><si><t>Desde</t></si><si><r><t>Calle </t></r><r><t xml:space="preserve">San Miguel &amp; Cía 15</t></r></si><si><t>Notas</t></si><si><t>Hasta</t></si></sst>';
    const sheet =
      '<worksheet><sheetData><row r="1"><c r="A1" t="s"><v>0</v></c><c r="B1" t="s"><v>3</v></c><c r="C1" t="s"><v>1</v></c><c r="D1" t="s"><v>4</v></c></row>' +
      '<row r="3" spans="1:4"><c r="A3" t="s"><v>2</v></c><c r="B3" s="1"/><c r="C3" s="2"><v>0.39583333333333331</v></c><c r="D3"><v>0.5</v></c></row></sheetData></worksheet>';
    const rows = importRows(readTable(xlsx(sheet, shared)));
    expect(rows).toMatchObject([{ line: 3, street: 'Calle San Miguel & Cía', number: '15', notes: null, timeWindowStart: '09:30', timeWindowEnd: '12:00' }]);
  });

  it('says what is wrong with a file it cannot use', () => {
    const code = (f: () => unknown) => {
      try {
        f();
      } catch (e) {
        return (e as { code: string }).code;
      }
    };
    expect(code(() => read('Nombre;Importe\nAna;3'))).toBe('IMPORT_NO_ADDRESS');
    expect(code(() => read('Dirección\n' + 'Calle Sol 1\n'.repeat(151)))).toBe('IMPORT_TOO_LONG');
    expect(code(() => readTable(Buffer.from('PK\x03\x04 broken')))).toBe('IMPORT_UNREADABLE');
    expect(code(() => readTable(Buffer.from('d0cf11e0a1b11ae100', 'hex')))).toBe('IMPORT_UNREADABLE');
    const bomb = xlsx('<worksheet>' + ' '.repeat(30 * 1024 * 1024) + '</worksheet>', '');
    expect(bomb.length).toBeLessThan(200_000);
    expect(code(() => readTable(bomb))).toBe('IMPORT_UNREADABLE');
  });
});

describe('fitPieces', () => {
  const at = [0, 5, 6, 7, -5, -6, -7];
  const d = at.map((a) => at.map((b) => Math.abs(a - b) * 60));
  const anyone = { capacity: Infinity, can: () => true };

  it('changes nothing when everybody can do their part', () => {
    const pieces = [[1, 2, 3], [6, 5, 4]];
    expect(fitPieces(pieces, [anyone, anyone], () => 1, d, 60, true)).toBe(pieces);
  });

  it('swaps the areas when the other driver is the one who can', () => {
    const cold = { capacity: Infinity, can: (n: number) => n > 3 };
    const out = fitPieces([[1, 2, 3], [6, 5, 4]], [cold, anyone], () => 1, d, 60, true);
    expect(out.map((p) => [...p].sort())).toEqual([[4, 5, 6], [1, 2, 3]]);
  });

  it('is quick with the biggest route', () => {
    const n = 150;
    const points = Array.from({ length: n + 1 }, (_, i) => [Math.sin(i * 7.1) * 50, Math.cos(i * 3.3) * 50]);
    const m = points.map((a) => points.map((b) => Math.hypot(a[0] - b[0], a[1] - b[1]) * 60));
    const pieces = Array.from({ length: 15 }, (_, k) => Array.from({ length: 10 }, (_, i) => k * 10 + i + 1));
    const drivers = pieces.map((_, k) => ({ capacity: 12, can: (s: number) => s % 5 !== 0 || k < 5 }));
    const t = performance.now();
    const out = fitPieces(pieces, drivers, () => 1, m, 180, true);
    expect(performance.now() - t).toBeLessThan(3000);
    expect(out.flat().sort((a, b) => a - b)).toEqual(pieces.flat());
    out.forEach((p, k) => expect(p.length <= 12 && p.every(drivers[k].can)).toBe(true));
  });
});
