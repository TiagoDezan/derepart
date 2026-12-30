import { SPANISH_POSTAL_CODE, titleCase, type ImportRowDto } from '@derepart/shared';
import { AppError } from '../../lib/errors';
import { splitStreetNumber } from '../recognition/labelParser';

/** Titles of the columns, without accents, in the languages of the app. The first title that matches wins. */
const COLUMNS = {
  recipientName: ['destinatario', 'nombre', 'nombre y apellidos', 'cliente', 'contacto', 'name', 'recipient', 'customer', 'nome', 'nom', 'client', 'destinataire', 'empfanger', 'kunde'],
  phone: ['telefono', 'movil', 'tel', 'tlf', 'tfno', 'phone', 'mobile', 'telefone', 'celular', 'telephone', 'telefon', 'handy', 'cellulare'],
  street: ['direccion', 'direccion de entrega', 'domicilio', 'calle', 'via', 'address', 'delivery address', 'street', 'endereco', 'morada', 'rua', 'adresse', 'rue', 'indirizzo', 'strasse', 'straße'],
  number: ['numero', 'num', 'n', 'no', 'nº', 'portal', 'number', 'house number', 'civico', 'hausnummer'],
  complement: ['piso', 'puerta', 'piso puerta', 'complemento', 'escalera', 'flat', 'apartment', 'unit', 'andar', 'etage', 'interno'],
  postalCode: ['codigo postal', 'cp', 'c p', 'cod postal', 'postal code', 'postcode', 'zip', 'zip code', 'cep', 'code postal', 'cap', 'plz', 'postleitzahl'],
  city: ['ciudad', 'poblacion', 'localidad', 'municipio', 'city', 'town', 'cidade', 'localidade', 'ville', 'citta', 'comune', 'stadt', 'ort'],
  notes: ['notas', 'nota', 'observaciones', 'comentarios', 'instrucciones', 'notes', 'comments', 'instructions', 'observacoes', 'note', 'remarques', 'notizen'],
  from: ['desde', 'hora inicio', 'desde las', 'inicio', 'from', 'start', 'das', 'de', 'dalle', 'von'],
  to: ['hasta', 'hora fin', 'hasta las', 'fin', 'to', 'until', 'end', 'ate', 'as', 'alle', 'bis', 'a'],
  window: ['franja', 'franja horaria', 'horario', 'hora', 'time window', 'janela', 'creneau', 'fascia oraria', 'zeitfenster'],
  parcels: ['bultos', 'paquetes', 'cantidad', 'parcels', 'packages', 'quantity', 'volumes', 'pacotes', 'colis', 'colli', 'pakete'],
  skills: ['competencias', 'competencia', 'requisitos', 'requiere', 'skills', 'requirements', 'competences', 'competenze', 'kenntnisse'],
} as const;
type Column = keyof typeof COLUMNS;

const MAX_ROWS = 150;
/** "Nº" → "no" in some files and "n" in others: both are listed. */
const title = (s: string) =>
  s
    .normalize('NFD')
    .replace(/[\u0300-\u036f]/g, '')
    .toLowerCase()
    .replace(/[^a-zß\s]/g, ' ')
    .replace(/\s+/g, ' ')
    .trim();

function columnsOf(row: string[]): Map<Column, number> {
  const titles = row.map(title);
  const found = new Map<Column, number>();
  const taken = new Set<number>();
  for (const [name, options] of Object.entries(COLUMNS) as [Column, readonly string[]][]) {
    const at = options.map((o) => titles.findIndex((t, i) => t === o && !taken.has(i))).find((i) => i >= 0);
    if (at === undefined) continue;
    found.set(name, at);
    taken.add(at);
  }
  return found;
}

/** "9:30", "09.30", "9h", "9" or the fraction of a day Excel keeps → "09:30". */
function clock(s: string): string | null {
  const v = s.trim();
  if (/^0?\.\d+$|^\d\.\d+E-\d+$/i.test(v)) {
    const minutes = Math.round(Number(v) * 1440);
    return minutes < 1440 ? `${String(Math.floor(minutes / 60)).padStart(2, '0')}:${String(minutes % 60).padStart(2, '0')}` : null;
  }
  const m = /^(\d{1,2})(?:\s*[:.h]\s*(\d{2})?(?::\d{2})?)?\s*(am|pm|h)?$/i.exec(v);
  if (!m) return null;
  let hour = Number(m[1]);
  if (/pm/i.test(m[3] ?? '') && hour < 12) hour += 12;
  if (/am/i.test(m[3] ?? '') && hour === 12) hour = 0;
  const minute = Number(m[2] ?? 0);
  return hour < 24 && minute < 60 ? `${String(hour).padStart(2, '0')}:${String(minute).padStart(2, '0')}` : null;
}

const POSTAL = /(?<!\d)(\d{5})(?!\d)/;

/** One cell with the whole address: "Calle Real 4, 2º B, 29640 Fuengirola". */
function splitAddress(text: string): Pick<ImportRowDto, 'street' | 'number' | 'complement' | 'postalCode' | 'city'> {
  const code = POSTAL.exec(text);
  const valid = code && SPANISH_POSTAL_CODE.test(code[1]) ? code : null;
  const head = (valid ? text.slice(0, valid.index) : text).replace(/[\s,.-]+$/, '');
  let city = valid ? text.slice(valid.index + 5).replace(/^[\s,.-]+/, '').split(/[,(]/)[0].trim() : '';
  let street = head;
  if (!valid) {
    // "Calle Real 4, Fuengirola": what comes last, after the number, is the town.
    const last = /^(.*\d.*),\s*([^\d,]{3,})$/.exec(head);
    if (last) [street, city] = [last[1], last[2].trim()];
  }
  const s = splitStreetNumber(street);
  return { street: s.street || null, number: s.number, complement: s.complement, postalCode: valid?.[1] ?? null, city: city ? titleCase(city) : null };
}

/** The stops written in a spreadsheet. The columns are recognised by their title. */
export function importRows(table: string[][]): ImportRowDto[] {
  // The titles may come after a heading or an empty line.
  const top = table.slice(0, 10).findIndex((r) => columnsOf(r).has('street'));
  if (top < 0) throw new AppError('IMPORT_NO_ADDRESS');
  const columns = columnsOf(table[top]);
  const rows: ImportRowDto[] = [];
  for (const [i, cells] of table.entries()) {
    if (i <= top) continue;
    const get = (c: Column, max: number) => {
      const at = columns.get(c);
      return (at === undefined ? '' : (cells[at] ?? '')).replace(/\s+/g, ' ').trim().slice(0, max) || null;
    };
    const written = get('street', 300);
    if (!written) continue;
    if (rows.length === MAX_ROWS) throw new AppError('IMPORT_TOO_LONG', { max: MAX_ROWS });
    const a = splitAddress(written);
    const own = get('number', 20);
    const code = get('postalCode', 10)?.replace(/\.0+$/, '') ?? null;
    const [w1, w2] = (get('window', 40) ?? '').split(/\s*(?:-|–|—|\/|\ba(?: las)?\b|\bto\b)\s*/i).map((t) => clock(t.replace(/^(de|desde|das)\s+(las\s+)?/i, '')));
    let from = clock(get('from', 20) ?? '') ?? (w2 ? w1 : null);
    let to = clock(get('to', 20) ?? '') ?? w2 ?? null;
    if (from && to && from >= to) [from, to] = [null, null];
    const parcels = Math.round(Number((get('parcels', 10) ?? '1').replace(',', '.')));
    rows.push({
      line: i + 1,
      recipientName: get('recipientName', 120),
      phone: get('phone', 30)?.replace(/\.0$/, '') ?? null,
      // With a column for the number, the street cell may still repeat it.
      street: (a.street ?? written).slice(0, 160),
      number: (own?.replace(/\.0$/, '') ?? a.number)?.slice(0, 20) ?? null,
      complement: get('complement', 80) ?? a.complement?.slice(0, 80) ?? null,
      // Excel eats the zero of "08001".
      postalCode: code ? (/^\d{4}$/.test(code) ? `0${code}` : code) : a.postalCode,
      city: get('city', 80) ?? a.city?.slice(0, 80) ?? null,
      notes: get('notes', 500),
      timeWindowStart: from,
      timeWindowEnd: to,
      parcels: parcels >= 1 && parcels <= 999 ? parcels : 1,
      skills: [...new Set((get('skills', 300) ?? '').split(/[,;/]/).map((s) => s.trim().slice(0, 30)).filter(Boolean))].slice(0, 10),
    });
  }
  if (!rows.length) throw new AppError('IMPORT_NO_ADDRESS');
  return rows;
}
