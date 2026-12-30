import type { CompanyDto, CompanyInviteDto, CompanyMemberDto, DriverPositionDto, MeDto, RouteDto, RouteSummaryDto, SplitPieceDto, VehicleDto } from '@derepart/shared';
import type { FastifyInstance } from 'fastify';
import { afterAll, beforeAll, describe, expect, it } from 'vitest';
import { buildApp } from '../app';
import { dayInZone, momentInZone } from '../modules/routes/timeWindows';
import { savePurchase } from '../modules/fleet/plans';
import { FIXTURE_ADDRESSES, testDeps } from './fakes';

const start = { label: 'Almacén', lat: 36.62226, lng: -4.49986 };
const today = dayInZone(new Date());
const tomorrow = dayInZone(new Date(Date.now() + 86_400_000));

describe('companies with several drivers', () => {
  let deps: Awaited<ReturnType<typeof testDeps>>;
  let app: FastifyInstance;
  let ip = 0;

  const client = async (name: string) => {
    const headers = { 'x-derepart-client': 'native' };
    const payload = { name, email: `${name.toLowerCase()}@example.com`, password: 'segredo-123' };
    const reg = await app.inject({ method: 'POST', url: '/api/auth/register', headers, payload, remoteAddress: `10.0.0.${++ip}` });
    const auth = { ...headers, authorization: `Bearer ${reg.json().token}` };
    const call = async <T>(method: 'GET' | 'POST' | 'PUT' | 'PATCH' | 'DELETE', url: string, body?: object) => {
      const r = await app.inject({ method, url, payload: body, headers: auth });
      return { status: r.statusCode, body: (r.body ? r.json() : null) as T };
    };
    return Object.assign(call, { id: (reg.json() as MeDto).user.id });
  };
  type Client = Awaited<ReturnType<typeof client>>;
  let boss: Client, ana: Client, luis: Client, stranger: Client;
  let company: CompanyDto;

  const invite = async (by: Client, role = 'driver') => (await by<CompanyInviteDto>('POST', `/api/companies/${company.id}/invites`, { role })).body;
  const stop = (i: number, extra: object = {}) => {
    const { street, number, postalCode, city, formattedAddress, lat, lng } = FIXTURE_ADDRESSES[i];
    return { street, number, postalCode, city, formattedAddress, lat, lng, ...extra };
  };
  const newRoute = async (extra: object = {}, stops: number[] = []) => {
    const r = await boss<RouteDto>('POST', `/api/companies/${company.id}/routes`, { start, scheduledOn: today, ...extra });
    expect(r.status).toBe(201);
    for (const i of stops) await boss('POST', `/api/routes/${r.body.id}/deliveries`, stop(i));
    return r.body;
  };

  beforeAll(async () => {
    deps = await testDeps({ env: { FLEET_ENABLED: 'true' } });
    app = await buildApp(deps);
    [boss, ana, luis, stranger] = [await client('Marta'), await client('Ana'), await client('Luis'), await client('Otro')];
    company = (await boss<CompanyDto>('POST', '/api/companies', { name: 'Reparto Sur' })).body;
    const now = new Date();
    await savePurchase(deps.db, boss.id, { store: 'apple', reference: '1', maxDrivers: 15, until: new Date(Date.now() + 30 * 86_400_000), purchasedAt: now, checkedAt: now });
  });
  afterAll(async () => {
    await app.close();
    await deps.close();
  });

  it('lets people in with a code that works once', async () => {
    expect(company).toMatchObject({ name: 'Reparto Sur', role: 'owner', shareLocation: false });
    const { code } = await invite(boss);
    expect(code).toMatch(/^[A-Z2-9]{8}$/);
    const typed = `${code.slice(0, 4).toLowerCase()} - ${code.slice(4)}`;
    expect((await ana<CompanyDto>('POST', '/api/companies/join', { code: typed })).body).toMatchObject({ id: company.id, role: 'driver' });
    expect((await stranger('POST', '/api/companies/join', { code })).status).toBe(404);

    // someone who is already in does not spend the code
    const second = await invite(boss);
    expect((await ana('POST', '/api/companies/join', { code: second.code })).status).toBe(409);
    expect((await luis('POST', '/api/companies/join', { code: second.code })).status).toBe(200);
    expect((await boss<CompanyInviteDto[]>('GET', `/api/companies/${company.id}/invites`)).body).toEqual([]);
    const people = (await boss<CompanyMemberDto[]>('GET', `/api/companies/${company.id}/members`)).body;
    expect(people.map((m) => [m.name, m.role, m.vehicle.type])).toEqual([['Ana', 'driver', 'car'], ['Luis', 'driver', 'car'], ['Marta', 'owner', 'car']]);
  });

  it('keeps the own workspace of a driver after joining', async () => {
    const login = await app.inject({ method: 'POST', url: '/api/auth/login', payload: { email: 'ana@example.com', password: 'segredo-123' } });
    expect(login.json().user.orgId).not.toBe(company.id);
    const own = (await ana<RouteDto>('POST', '/api/routes', { start })).body;
    expect(own).toMatchObject({ company: null, scheduledOn: null, driver: { name: 'Ana' } });
    expect((await boss('GET', `/api/routes/${own.id}`)).status).toBe(404);
    expect((await boss('PATCH', `/api/companies/${company.id}/routes/${own.id}`, { driverId: luis.id })).status).toBe(404);
    await ana('DELETE', `/api/routes/${own.id}`);
  });

  it('shows drivers and strangers nothing of the company', async () => {
    const r = await newRoute({}, [1]);
    for (const [who, status] of [[ana, 403], [stranger, 404]] as const) {
      for (const path of ['members', 'invites', 'positions', `routes?day=${today}`]) expect((await who('GET', `/api/companies/${company.id}/${path}`)).status).toBe(status);
      expect((await who('POST', `/api/companies/${company.id}/invites`, {})).status).toBe(status);
      expect((await who('POST', `/api/companies/${company.id}/routes`, { start, scheduledOn: today })).status).toBe(status);
      expect((await who('GET', `/api/routes/${r.id}`)).status).toBe(404);
      expect((await who('DELETE', `/api/routes/${r.id}`)).status).toBe(404);
    }
    expect((await boss('PATCH', `/api/companies/${company.id}/routes/${r.id}`, { driverId: stranger.id })).status).toBe(400);
    expect((await boss('DELETE', `/api/routes/${r.id}`)).status).toBe(204);
  });

  it('gives a route to a driver, who drives it from the same app', async () => {
    const v = (await ana<VehicleDto[]>('GET', '/api/vehicles')).body[0];
    await ana('PUT', `/api/vehicles/${v.id}`, { ...v, type: 'van' });
    const r = await newRoute({ name: 'Costa' }, [0, 5, 3]);
    expect(r).toMatchObject({ driver: null, company: { name: 'Reparto Sur' }, vehicle: { type: 'car' } });
    const given = (await boss<RouteDto>('PATCH', `/api/companies/${company.id}/routes/${r.id}`, { driverId: ana.id })).body;
    expect(given).toMatchObject({ driver: { id: ana.id, name: 'Ana' }, vehicle: { type: 'van' } });
    expect((await boss('POST', `/api/routes/${r.id}/optimize`, {})).status).toBe(200);

    expect((await ana<{ route: RouteSummaryDto }>('GET', '/api/routes/active')).body.route).toMatchObject({ id: r.id, company: { name: 'Reparto Sur' } });
    expect((await luis<{ route: null }>('GET', '/api/routes/active')).body.route).toBeNull();
    expect((await boss('POST', `/api/routes/${r.id}/start`)).status).toBe(403);
    const going = (await ana<RouteDto>('POST', `/api/routes/${r.id}/start`)).body;
    expect(going.status).toBe('in_progress');
    expect((await boss('PATCH', `/api/companies/${company.id}/routes/${r.id}`, { driverId: luis.id })).status).toBe(409);

    const event = { id: crypto.randomUUID(), type: 'delivery_completed', deliveryId: going.deliveries[0].id, occurredAt: new Date().toISOString() };
    expect((await boss('POST', `/api/routes/${r.id}/events`, { events: [event] })).status).toBe(403);
    expect((await ana('POST', `/api/routes/${r.id}/events`, { events: [event] })).status).toBe(200);
    const day = (await boss<RouteSummaryDto[]>('GET', `/api/companies/${company.id}/routes?day=${today}`)).body;
    expect(day.find((x) => x.id === r.id)).toMatchObject({ deliveriesTotal: 3, deliveriesDone: 1, status: 'in_progress' });

    // the history of the company is not the driver's to delete
    expect((await ana('DELETE', `/api/routes/${r.id}`)).status).toBe(403);
    await ana('DELETE', '/api/me/routes');
    expect((await boss('GET', `/api/routes/${r.id}`)).status).toBe(200);
  });

  it('shows where a driver is only if they agree, and only during the route', async () => {
    const { id, deliveries } = (await ana<{ route: RouteDto }>('GET', '/api/routes/active')).body.route;
    expect(deliveries.length).toBeGreaterThan(0);
    const where = async () => (await boss<DriverPositionDto[]>('GET', `/api/companies/${company.id}/positions`)).body;
    const at = { lat: 36.6, lng: -4.5 };
    expect((await ana('POST', `/api/routes/${id}/position`, at)).body).toEqual({ shared: false });
    expect(await where()).toEqual([]);
    await ana('PUT', `/api/companies/${company.id}/share-location`, { shareLocation: true });
    expect((await ana('POST', `/api/routes/${id}/position`, at)).body).toEqual({ shared: true });
    expect((await luis('POST', `/api/routes/${id}/position`, at)).body).toEqual({ shared: false });
    expect(await where()).toMatchObject([{ driver: { name: 'Ana' }, routeId: id, ...at }]);
    await ana('PUT', `/api/companies/${company.id}/share-location`, { shareLocation: false });
    expect(await where()).toEqual([]);
    await ana('PUT', `/api/companies/${company.id}/share-location`, { shareLocation: true });
    await ana('POST', `/api/routes/${id}/position`, at);
    await ana('POST', `/api/routes/${id}/complete`, {});
    expect(await where()).toEqual([]);
    expect((await ana('POST', `/api/routes/${id}/position`, at)).body).toEqual({ shared: false });
  });

  it('tells the vehicles apart by their plate, whoever writes it', async () => {
    const url = `/api/companies/${company.id}/members/${luis.id}/vehicle`;
    const r = await newRoute({ scheduledOn: tomorrow, driverId: luis.id }, [1, 2]);
    await boss('POST', `/api/routes/${r.id}/optimize`, {});
    const moto = { type: 'motorbike', plate: ' 5678-fgh ', brand: 'Honda', model: 'PCX 125' };
    expect((await ana('PUT', url, moto)).status).toBe(403);
    expect((await stranger('PUT', url, moto)).status).toBe(404);
    expect((await boss('PUT', `/api/companies/${company.id}/members/${stranger.id}/vehicle`, moto)).status).toBe(404);
    expect((await boss('PUT', url, moto)).status).toBe(204);
    const seen = async () => (await boss<CompanyMemberDto[]>('GET', `/api/companies/${company.id}/members`)).body.find((m) => m.userId === luis.id)?.vehicle;
    expect(await seen()).toEqual({ ...moto, plate: '5678 FGH', capacity: null });
    expect((await boss<RouteDto>('GET', `/api/routes/${r.id}`)).body).toMatchObject({ vehicle: { type: 'motorbike' }, plan: { stale: true } });

    // the driver has the same one, and an older app does not wipe the plate
    const { plate, brand, model, ...old } = (await luis<VehicleDto[]>('GET', '/api/vehicles')).body.find((x) => x.isDefault)!;
    expect([plate, brand, model]).toEqual(['5678 FGH', 'Honda', 'PCX 125']);
    expect((await luis<VehicleDto>('PUT', `/api/vehicles/${old.id}`, { ...old, type: 'bicycle' })).body.plate).toBe('5678 FGH');
    await luis('PUT', `/api/vehicles/${old.id}`, { ...old, type: 'bicycle', plate: '' });
    expect(await seen()).toMatchObject({ type: 'bicycle', plate: null, brand: 'Honda' });
    await boss('DELETE', `/api/routes/${r.id}`);
  });

  it('plans another day from its own departure time and does not put it in front of today', async () => {
    const r = await newRoute({ scheduledOn: tomorrow, departTime: '07:30', driverId: luis.id }, [1]);
    await boss('POST', `/api/routes/${r.id}/deliveries`, stop(2, { timeWindowStart: '09:00', timeWindowEnd: '10:00' }));
    const { route } = (await boss<{ route: RouteDto }>('POST', `/api/routes/${r.id}/optimize`, {})).body;
    expect(route.plan?.departureAt).toBe(momentInZone(tomorrow, '07:30').toISOString());
    expect(route.deliveries.some((d) => d.windowViolated)).toBe(false);
    expect((await luis<{ route: null }>('GET', '/api/routes/active')).body.route).toBeNull();
    const later = (await boss<RouteDto>('PATCH', `/api/companies/${company.id}/routes/${r.id}`, { departTime: '12:00' })).body;
    expect(later.plan?.stale).toBe(true);
  });

  it('divides one route among the drivers without losing a stop', async () => {
    const r = await newRoute({ name: 'Todo', scheduledOn: tomorrow, returnToStart: true }, [0, 1, 2, 3, 4, 5, 6]);
    const url = `/api/companies/${company.id}/routes/${r.id}/split`;
    expect((await ana('POST', `${url}/preview`, { driverIds: [ana.id, luis.id] })).status).toBe(403);
    expect((await boss('POST', `${url}/preview`, { driverIds: [ana.id, stranger.id] })).status).toBe(400);
    const pieces = (await boss<SplitPieceDto[]>('POST', `${url}/preview`, { driverIds: [ana.id, luis.id] })).body;
    expect(pieces.map((p) => p.driverId)).toEqual([ana.id, luis.id]);
    expect(pieces.every((p) => p.distanceM > 0 && p.durationS >= p.deliveryIds.length * 180)).toBe(true);
    expect((await boss<RouteDto>('GET', `/api/routes/${r.id}`)).body.deliveries).toHaveLength(7); // a preview changes nothing

    const [first, second] = pieces;
    const short = [{ ...first, deliveryIds: first.deliveryIds.slice(1) }, second];
    if (first.deliveryIds.length > 1) expect((await boss('POST', url, { pieces: short })).status).toBe(409);
    expect((await boss('POST', url, { pieces: [first, { ...second, deliveryIds: first.deliveryIds }] })).status).toBe(400);
    const parts = (await boss<RouteSummaryDto[]>('POST', url, { pieces })).body;
    for (const p of pieces) expect(parts.find((x) => x.driver?.id === p.driverId)?.deliveriesTotal).toBe(p.deliveryIds.length);
    expect(parts.map((p) => p.driver?.name).sort()).toEqual(['Ana', 'Luis']);
    expect(parts.reduce((s, p) => s + p.deliveriesTotal, 0)).toBe(7);
    expect(parts.every((p) => p.status === 'planned' && p.deliveriesTotal > 0 && p.returnToStart)).toBe(true);
    expect((await boss('GET', `/api/routes/${r.id}`)).status).toBe(404);
  });

  it('takes the open routes back when a driver leaves', async () => {
    const before = (await boss<RouteSummaryDto[]>('GET', `/api/companies/${company.id}/routes?day=${tomorrow}`)).body;
    const his = before.filter((x) => x.driver?.id === luis.id).map((x) => x.id);
    expect(his.length).toBeGreaterThan(0);
    expect((await ana('DELETE', `/api/companies/${company.id}/members/${luis.id}`)).status).toBe(403);
    expect((await luis('DELETE', `/api/companies/${company.id}/members/${luis.id}`)).status).toBe(204);
    const after = (await boss<RouteSummaryDto[]>('GET', `/api/companies/${company.id}/routes?day=${tomorrow}`)).body;
    expect(after.filter((x) => his.includes(x.id)).every((x) => x.driver === null)).toBe(true);
    expect((await luis('GET', `/api/routes/${his[0]}`)).status).toBe(404);
    expect((await boss('DELETE', `/api/companies/${company.id}/members/${boss.id}`)).status).toBe(409);
  });

  it('a manager plans, but only the owner decides who manages', async () => {
    const mgr = await client('Gema');
    expect((await mgr('POST', '/api/companies/join', { code: (await invite(boss, 'dispatcher')).code })).status).toBe(200);
    expect((await mgr('GET', `/api/companies/${company.id}/members`)).status).toBe(200);
    expect((await mgr('POST', `/api/companies/${company.id}/invites`, { role: 'dispatcher' })).status).toBe(403);
    expect((await mgr('PATCH', `/api/companies/${company.id}/members/${ana.id}`, { role: 'dispatcher' })).status).toBe(403);
    expect((await mgr('DELETE', `/api/companies/${company.id}`)).status).toBe(403);
    expect((await mgr('DELETE', `/api/companies/${company.id}/members/${boss.id}`)).status).toBe(403);

    // the owner deletes their account: the company goes on with the manager
    expect((await boss('DELETE', '/api/me')).status).toBe(204);
    expect((await mgr<CompanyDto[]>('GET', '/api/companies')).body).toMatchObject([{ id: company.id, role: 'owner' }]);

    // a driver deletes theirs: what they delivered stays in the company, without a name
    const [done] = (await mgr<RouteSummaryDto[]>('GET', `/api/companies/${company.id}/routes?day=${today}`)).body;
    expect((await ana('DELETE', '/api/me')).status).toBe(204);
    expect((await mgr<RouteDto>('GET', `/api/routes/${done.id}`)).body).toMatchObject({ status: 'completed', driver: null });
    expect((await mgr('DELETE', '/api/me')).status).toBe(204);
  });

  it('is closed until the server turns it on', async () => {
    const off = await buildApp({ ...deps, config: { ...deps.config, FLEET_ENABLED: undefined } });
    expect((await off.inject('/api/config')).json().fleet).toBe(false);
    const reg = await off.inject({ method: 'POST', url: '/api/auth/register', headers: { 'x-derepart-client': 'native' }, payload: { name: 'Eva', email: 'eva@example.com', password: 'segredo-123' } });
    const r = await off.inject({ method: 'POST', url: '/api/companies', headers: { authorization: `Bearer ${reg.json().token}` }, payload: { name: 'X' } });
    expect(r.statusCode).toBe(403);
    await off.close();
  });
});

describe('momentInZone', () => {
  it('follows the clocks of Madrid in winter and summer', () => {
    expect(momentInZone('2026-01-15', '08:00').toISOString()).toBe('2026-01-15T07:00:00.000Z');
    expect(momentInZone('2026-07-15', '00:30').toISOString()).toBe('2026-07-14T22:30:00.000Z');
  });
});
