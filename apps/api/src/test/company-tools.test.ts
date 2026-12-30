import type { CompanyDto, CompanyInviteDto, CompanyMemberDto, DriverReportDto, ImportRowDto, MeDto, RouteDto, SplitPieceDto, TrackingDto } from '@derepart/shared';
import type { FastifyInstance } from 'fastify';
import { mkdtemp, readdir, readFile, rm, utimes } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import path from 'node:path';
import { afterAll, beforeAll, describe, expect, it } from 'vitest';
import { buildApp } from '../app';
import { eq } from 'drizzle-orm';
import { companyDoors, deliveries, routes } from '../db/schema';
import { savePurchase } from '../modules/fleet/plans';
import { tracking } from '../modules/fleet/tracking';
import { dayInZone } from '../modules/routes/timeWindows';
import { ProofStore } from '../services/proofStore';
import { purgeExpiredPersonalData } from '../services/retention';
import { FIXTURE_ADDRESSES, testDeps } from './fakes';

const start = { label: 'Almacén', lat: 36.62226, lng: -4.49986 };
const today = dayInZone(new Date());
const JPEG = Buffer.concat([Buffer.from([0xff, 0xd8, 0xff, 0xe0]), Buffer.from('photo of the parcel')]).toString('base64');
const PNG = Buffer.concat([Buffer.from([0x89, 0x50, 0x4e, 0x47]), Buffer.from('signature')]).toString('base64');

describe('what a company has besides its routes', () => {
  let deps: Awaited<ReturnType<typeof testDeps>>;
  let app: FastifyInstance;
  let dir: string;
  let ip = 0;

  const client = async (name: string) => {
    const headers = { 'x-derepart-client': 'native' };
    const payload = { name, email: `${name.split(' ')[0].toLowerCase()}@example.com`, password: 'segredo-123' };
    const reg = await app.inject({ method: 'POST', url: '/api/auth/register', headers, payload, remoteAddress: `10.0.1.${++ip}` });
    const auth = { ...headers, authorization: `Bearer ${reg.json().token}` };
    const call = async <T>(method: 'GET' | 'POST' | 'PUT' | 'PATCH' | 'DELETE', url: string, body?: object) => {
      const r = await app.inject({ method, url, payload: body, headers: auth });
      const json = r.headers['content-type']?.toString().includes('json');
      return { status: r.statusCode, body: (json ? r.json() : r.rawPayload) as T, type: r.headers['content-type'] };
    };
    return Object.assign(call, { id: (reg.json() as MeDto).user.id });
  };
  type Client = Awaited<ReturnType<typeof client>>;
  let boss: Client, ana: Client, luis: Client, stranger: Client;
  let company: CompanyDto;
  const at = (rest: string) => `/api/companies/${company.id}${rest}`;

  const stop = (i: number, extra: object = {}) => {
    const { street, number, postalCode, city, formattedAddress, lat, lng } = FIXTURE_ADDRESSES[i];
    return { street, number, postalCode, city, formattedAddress, lat, lng, ...extra };
  };
  const route = async (driver: Client | null, stops: object[]) => {
    const r = (await boss<RouteDto>('POST', at('/routes'), { start, scheduledOn: today, driverId: driver?.id })).body;
    for (const s of stops) expect((await boss('POST', `/api/routes/${r.id}/deliveries`, s)).status).toBe(201);
    return (await boss<RouteDto>('GET', `/api/routes/${r.id}`)).body;
  };
  const go = async (driver: Client, id: string) => {
    await boss('POST', `/api/routes/${id}/optimize`, {});
    return (await driver<RouteDto>('POST', `/api/routes/${id}/start`)).body;
  };
  const event = (driver: Client, r: string, deliveryId: string, type = 'delivery_completed', extra: object = {}) =>
    driver('POST', `/api/routes/${r}/events`, { events: [{ id: crypto.randomUUID(), type, deliveryId, occurredAt: new Date().toISOString(), ...extra }] });

  beforeAll(async () => {
    dir = await mkdtemp(path.join(tmpdir(), 'proofs-'));
    deps = await testDeps({ env: { FLEET_ENABLED: 'true', PROOFS_DIR: dir, PUBLIC_URL: 'https://api.example.com/' } });
    app = await buildApp(deps);
    [boss, ana, luis, stranger] = [await client('Marta'), await client('Ana García López'), await client('Luis'), await client('Otro')];
    company = (await boss<CompanyDto>('POST', '/api/companies', { name: 'Reparto Sur' })).body;
    const now = new Date();
    await savePurchase(deps.db, boss.id, { store: 'apple', reference: '1', maxDrivers: 15, until: new Date(Date.now() + 30 * 86_400_000), purchasedAt: now, checkedAt: now });
    for (const who of [ana, luis]) await who('POST', '/api/companies/join', { code: (await boss<CompanyInviteDto>('POST', at('/invites'), {})).body.code });
  });
  afterAll(async () => {
    await app.close();
    await deps.close();
    await rm(dir, { recursive: true, force: true });
  });

  it('remembers a door for whoever goes there next', async () => {
    const first = await route(ana, [stop(0)]);
    const url = `/api/routes/${first.id}/deliveries/${first.deliveries[0].id}/door`;
    expect(first.deliveries[0].door).toBeNull();
    const point = { lat: 36.62401, lng: -4.49901 };
    expect((await luis('PUT', url, { note: 'x' })).status).toBe(404); // not his route
    expect((await stranger('PUT', url, { note: 'x' })).status).toBe(404);
    expect((await ana<RouteDto>('PUT', url, { note: ' Portón azul, tocar en el 2º ', point })).body.deliveries[0].door).toMatchObject({ note: 'Portón azul, tocar en el 2º', ...point, by: 'Ana García López' });

    // Written another way, another flat: the same building. The stop goes to the marked spot.
    const next = await route(luis, [stop(0, { street: 'C/ San Miguel', complement: '3º B' }), stop(1)]);
    const seen = (await luis<RouteDto>('GET', `/api/routes/${next.id}`)).body.deliveries;
    expect(seen[0]).toMatchObject({ ...point, door: { note: 'Portón azul, tocar en el 2º' } });
    expect(seen[1].door).toBeNull();

    // Kept unreadable, and not mixed with the driver's own routes.
    const [row] = await deps.db.select().from(companyDoors);
    expect(JSON.stringify(row)).not.toMatch(/azul|Miguel/i);
    const own = (await luis<RouteDto>('POST', '/api/routes', { start })).body;
    const mine = (await luis<RouteDto>('POST', `/api/routes/${own.id}/deliveries`, stop(0))).body.deliveries[0];
    expect(mine.door).toBeUndefined();
    expect(mine.lat).toBe(FIXTURE_ADDRESSES[0].lat);
    expect((await luis('PUT', `/api/routes/${own.id}/deliveries/${mine.id}/door`, { note: 'x' })).status).toBe(403);

    expect((await ana<RouteDto>('PUT', url, { note: '', point: null })).body.deliveries[0].door).toBeNull();
    expect(await deps.db.select().from(companyDoors)).toEqual([]);
    for (const r of [first, next]) await boss('DELETE', `/api/routes/${r.id}`);
    await luis('DELETE', `/api/routes/${own.id}`);
  });

  it('forgets a door nobody has been to for a year', async () => {
    const r = await route(ana, [stop(0)]);
    await ana('PUT', `/api/routes/${r.id}/deliveries/${r.deliveries[0].id}/door`, { note: 'Timbre roto' });
    const later = (days: number) => purgeExpiredPersonalData(deps.db, 10_000, new Date(Date.now() + days * 86_400_000));
    await later(364);
    expect(await deps.db.select().from(companyDoors)).toHaveLength(1);
    await later(366);
    expect(await deps.db.select().from(companyDoors)).toHaveLength(0);
    await boss('DELETE', `/api/routes/${r.id}`);
  });

  it('keeps the proof of a delivery for the manager, encrypted', async () => {
    const r = await route(ana, [stop(0), stop(1)]);
    const d = r.deliveries[0].id;
    const url = `/api/routes/${r.id}/deliveries/${d}/proof`;
    const proof = { at: new Date().toISOString(), receivedBy: 'Carmen Ruiz', photo: JPEG, signature: PNG };
    expect((await boss('PUT', url, proof)).status).toBe(403);
    expect((await luis('PUT', url, proof)).status).toBe(404);
    expect((await ana('PUT', url, { ...proof, photo: PNG })).status).toBe(400);
    expect((await ana('PUT', url, { at: proof.at })).status).toBe(400);
    expect((await ana('PUT', url, proof)).status).toBe(204);
    expect((await ana('PUT', url, proof)).status).toBe(204); // sent twice after losing the answer

    const seen = (await boss<RouteDto>('GET', `/api/routes/${r.id}`)).body.deliveries.find((x) => x.id === d);
    expect(seen?.proof).toEqual({ at: proof.at, addedAt: null, receivedBy: 'Carmen Ruiz', hasPhoto: true, hasSignature: true });
    const image = await boss<Buffer>('GET', `${url}/photo`);
    expect([image.status, image.type, image.body.toString('base64')]).toEqual([200, 'image/jpeg', JPEG]);
    for (const who of [luis, stranger]) expect((await who('GET', `${url}/photo`)).status).toBe(404);
    expect((await readdir(dir)).sort()).toEqual([`${d}.photo`, `${d}.signature`]);
    expect((await readFile(path.join(dir, `${d}.photo`))).includes('photo of the parcel')).toBe(false);

    // replaced by one without a signature
    await ana('PUT', url, { ...proof, signature: null });
    expect((await boss('GET', `${url}/signature`)).status).toBe(404);

    // the route goes, and its files with it (not the ones that have just been written)
    const store = new ProofStore(dir, deps.cipher);
    await boss('DELETE', `/api/routes/${r.id}`);
    expect(await store.sweep(deps.db)).toBe(0);
    const old = new Date(Date.now() - 2 * 3_600_000);
    await utimes(path.join(dir, `${d}.photo`), old, old);
    expect(await store.sweep(deps.db)).toBe(1);
    expect(await readdir(dir)).toEqual([]);
  });

  it('shows the recipient only their own delivery', async () => {
    const planned = await route(ana, [stop(0, { recipientName: 'Carmen Ruiz', phone: '600112233' }), stop(4), stop(1)]);
    const going = await go(ana, planned.id);
    const [first, second] = going.deliveries;
    const link = async (who: Client, id: string) => who<{ url: string }>('POST', `/api/routes/${going.id}/deliveries/${id}/track`);
    expect((await stranger('POST', `/api/routes/${going.id}/deliveries/${second.id}/track`)).status).toBe(404);
    const { url } = (await link(ana, second.id)).body;
    expect(url).toMatch(/^https:\/\/api\.example\.com\/e\/[\w-]{22}$/);
    expect((await link(boss, second.id)).body.url).toBe(url); // always the same
    const token = url.split('/').pop()!;
    const open = async () => {
      const r = await app.inject(`/api/track/${token}`);
      return { status: r.statusCode, text: r.body, body: r.json() as TrackingDto };
    };

    const here = { lat: 36.63, lng: -4.5 };
    await ana('PUT', at('/share-location'), { shareLocation: true });
    await ana('POST', `/api/routes/${going.id}/position`, here);
    let page = await open();
    // Someone else is before: the driver's whereabouts are not theirs to see.
    expect(page.body).toMatchObject({ company: 'Reparto Sur', status: 'on_route', driver: 'Ana', stopsBefore: 1, position: null, door: null });
    expect(Date.parse(page.body.etaAt!)).toBeGreaterThan(Date.now());
    expect(page.text).not.toMatch(/García|Carmen|600112233|San Miguel/);

    await event(ana, going.id, first.id);
    page = await open();
    expect(page.body).toMatchObject({ status: 'next', stopsBefore: 0, position: here });
    await ana('PUT', at('/share-location'), { shareLocation: false });
    expect((await open()).body.position).toBeNull();
    await ana('PUT', at('/share-location'), { shareLocation: true });
    await ana('POST', `/api/routes/${going.id}/position`, here);
    expect((await tracking(deps.db, token, new Date(Date.now() + 6 * 60_000))).position).toBeNull(); // the phone went quiet

    await event(ana, going.id, second.id);
    expect((await open()).body).toMatchObject({ status: 'delivered', position: null, driver: null });
    await expect(tracking(deps.db, token, new Date(Date.now() + 3 * 86_400_000))).rejects.toMatchObject({ code: 'NOT_FOUND' });
    const third = (await link(ana, going.deliveries[2].id)).body.url.split('/').pop()!;
    await event(ana, going.id, going.deliveries[2].id, 'delivery_failed', { reason: 'absent' });
    expect((await app.inject(`/api/track/${third}`)).json().status).toBe('failed');

    for (const bad of ['x', 'A'.repeat(22)]) expect((await app.inject(`/api/track/${bad}`)).statusCode).toBe(404);
    const html = await app.inject(`/e/${token}`);
    expect(html.headers['content-type']).toContain('text/html');
    expect(html.headers['referrer-policy']).toBe('no-referrer');
    const nonce = /script-src 'nonce-([^']+)'/.exec(String(html.headers['content-security-policy']))?.[1];
    expect(html.body).toContain(`<script nonce="${nonce}">`);
    await ana('POST', `/api/routes/${going.id}/complete`, {});
  });

  it('erases the proof and the link when the personal data expires', async () => {
    const r = await route(ana, [stop(0)]);
    const d = r.deliveries[0].id;
    await go(ana, r.id);
    await ana('PUT', `/api/routes/${r.id}/deliveries/${d}/proof`, { at: new Date().toISOString(), receivedBy: 'Carmen', photo: JPEG });
    const token = (await ana<{ url: string }>('POST', `/api/routes/${r.id}/deliveries/${d}/track`)).body.url.split('/').pop()!;
    await event(ana, r.id, d);
    await ana('POST', `/api/routes/${r.id}/complete`, {});
    await deps.db.update(routes).set({ completedAt: new Date(Date.now() - 91 * 86_400_000) }).where(eq(routes.id, r.id));
    await purgeExpiredPersonalData(deps.db, 90);
    expect((await boss<RouteDto>('GET', `/api/routes/${r.id}`)).body.deliveries[0].proof).toBeNull();
    expect((await app.inject(`/api/track/${token}`)).statusCode).toBe(404);
    expect((await ana('PUT', `/api/routes/${r.id}/deliveries/${d}/proof`, { at: new Date().toISOString(), receivedBy: 'Carmen' })).status).toBe(409);
    await boss('DELETE', `/api/routes/${r.id}`);
  });

  it('adds up what each driver did', async () => {
    const url = at(`/report?from=${today}&to=${today}`);
    expect((await ana('GET', url)).status).toBe(403);
    expect((await boss('GET', at(`/report?from=${today}&to=2020-01-01`))).status).toBe(400);
    const r = await route(luis, [stop(0), stop(1)]);
    const going = await go(luis, r.id);
    await event(luis, r.id, going.deliveries[0].id);
    const rows = (await boss<DriverReportDto[]>('GET', url)).body;
    expect(rows.map((x) => [x.driver?.name, x.routes, x.delivered, x.failed, x.skipped])).toEqual([['Ana García López', 1, 2, 1, 0], ['Luis', 1, 1, 0, 0]]);
    expect(rows[0].distanceM).toBeGreaterThan(0);
    expect((await boss<DriverReportDto[]>('GET', at('/report?from=2020-01-01&to=2020-01-31'))).body).toEqual([]);
    await luis('POST', `/api/routes/${r.id}/complete`, {});
  });

  it('reads the stops of a spreadsheet', async () => {
    const csv = 'Cliente;Dirección;CP;Ciudad;Bultos\nCarmen Ruiz;Calle San Miguel 15;29620;Torremolinos;3\n';
    const file = Buffer.from(csv, 'latin1').toString('base64');
    expect((await ana('POST', at('/import'), { file })).status).toBe(403);
    const { rows } = (await boss<{ rows: ImportRowDto[] }>('POST', at('/import'), { file })).body;
    expect(rows).toMatchObject([{ line: 2, recipientName: 'Carmen Ruiz', street: 'Calle San Miguel', number: '15', postalCode: '29620', city: 'Torremolinos', parcels: 3 }]);
    expect((await boss('POST', at('/import'), { file: Buffer.from('a;b\n1;2').toString('base64') })).status).toBe(422);
  });

  it('shares a route by what each driver can carry and do', async () => {
    const skills = (who: Client, list: string[]) => boss('PUT', at(`/members/${who.id}/skills`), { skills: list });
    expect((await ana('PUT', at(`/members/${ana.id}/skills`), { skills: ['Frío'] })).status).toBe(403);
    expect((await skills(luis, [' Frío ', 'FRIO', 'Grúa'])).status).toBe(204);
    for (const [who, capacity] of [[ana, 4], [luis, 20]] as const) expect((await boss('PUT', at(`/members/${who.id}/vehicle`), { type: 'van', capacity })).status).toBe(204);
    const people = (await boss<CompanyMemberDto[]>('GET', at('/members'))).body;
    expect(people.find((m) => m.userId === luis.id)).toMatchObject({ skills: ['FRIO', 'Grúa'], vehicle: { capacity: 20 } });
    // an older app that knows nothing of the capacity does not erase it
    await boss('PUT', at(`/members/${ana.id}/vehicle`), { type: 'van' });

    const r = await route(null, [0, 1, 2, 3, 4, 5].map((i) => stop(i, { parcels: 2, skills: i === 0 ? ['frío'] : [] })));
    expect(r.deliveries[0]).toMatchObject({ parcels: 2, skills: ['frío'] });
    // Changing the notes leaves them as they were.
    await boss('PATCH', `/api/routes/${r.id}/deliveries/${r.deliveries[0].id}`, { notes: 'x' });
    const split = async () => (await boss<SplitPieceDto[]>('POST', at(`/routes/${r.id}/split/preview`), { driverIds: [ana.id, luis.id] })).body;
    let [a, l] = await split();
    expect([a.driverId, l.driverId]).toEqual([ana.id, luis.id]);
    expect(l.deliveryIds).toContain(r.deliveries[0].id);
    expect(a.parcels).toBeLessThanOrEqual(4);
    expect(a.parcels + l.parcels).toBe(12);
    expect([a, l].map((p) => [p.overCapacity, p.missingSkills])).toEqual([[false, []], [false, []]]);

    // What can't be solved is said.
    await skills(luis, []);
    await boss('PUT', at(`/members/${luis.id}/vehicle`), { type: 'van', capacity: 4 });
    [a, l] = await split();
    expect(a.overCapacity || l.overCapacity).toBe(true);
    expect([...a.missingSkills, ...l.missingSkills]).toEqual(['frío']);
    expect(await deps.db.$count(deliveries, eq(deliveries.routeId, r.id))).toBe(6);
  });
});
