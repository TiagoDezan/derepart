import type { OptimizeResultDto, PublicConfigDto, RouteDto, SavedPlaceDto, VehicleDto } from '@derepart/shared';
import type { FastifyInstance } from 'fastify';
import { afterAll, beforeAll, describe, expect, it } from 'vitest';
import { buildApp } from '../app';
import { CompositeMapProvider } from '../providers/maps/mapProvider';
import type { VehicleOptions } from '../providers/maps/types';
import { FakeGeocoder, FakeRouting, FIXTURE_ADDRESSES, testDeps } from './fakes';

/** Remembers which vehicle each request was for. */
class SpyRouting extends FakeRouting {
  asked: VehicleOptions[] = [];
  override async calculateMatrix(points: Parameters<FakeRouting['calculateMatrix']>[0], opts?: VehicleOptions) {
    if (opts) this.asked.push(opts);
    return super.calculateMatrix(points);
  }
  async directions(_from: unknown, _to: unknown, opts: VehicleOptions) {
    this.asked.push(opts);
    return { distanceM: 1, durationS: 1, geometry: '', steps: [] };
  }
}

const start = { label: 'Almacén', lat: 36.62226, lng: -4.49986 };

describe('vehicles, saved places and time windows', () => {
  const car = new SpyRouting();
  const truck = new SpyRouting();
  let deps: Awaited<ReturnType<typeof testDeps>>;
  let app: FastifyInstance;

  const client = async (email: string) => {
    const headers = { 'x-derepart-client': 'native' };
    const reg = await app.inject({ method: 'POST', url: '/api/auth/register', headers, payload: { name: 'Ana', email, password: 'segredo-123' } });
    const auth = { ...headers, authorization: `Bearer ${reg.json().token}` };
    return async <T>(method: 'GET' | 'POST' | 'PUT' | 'PATCH' | 'DELETE', url: string, payload?: object) => {
      const r = await app.inject({ method, url, payload, headers: auth });
      return { status: r.statusCode, body: (r.body ? r.json() : null) as T };
    };
  };
  let ana: Awaited<ReturnType<typeof client>>;

  beforeAll(async () => {
    deps = await testDeps();
    const maps = new CompositeMapProvider([new FakeGeocoder(FIXTURE_ADDRESSES)], car, 300, { warn: () => {} }, null, car, { engine: truck, vehicles: ['truck'] });
    app = await buildApp({ ...deps, maps });
    ana = await client('ana@example.com');
  });
  afterAll(async () => {
    await app.close();
    await deps.close();
  });

  const mine = async () => (await ana<VehicleDto[]>('GET', '/api/vehicles')).body[0];
  const stop = (i: number, extra: object = {}) => {
    const { street, number, postalCode, city, formattedAddress, lat, lng } = FIXTURE_ADDRESSES[i];
    return { street, number, postalCode, city, formattedAddress, lat, lng, ...extra };
  };

  it('plans and guides with the vehicle of the route, truck size included', async () => {
    const route = (await ana<RouteDto>('POST', '/api/routes', { start })).body;
    expect(route.vehicle.type).toBe('car');
    for (const i of [1, 2]) await ana('POST', `/api/routes/${route.id}/deliveries`, stop(i));
    await ana('POST', `/api/routes/${route.id}/optimize`, {});
    expect(car.asked.at(-1)?.vehicle).toBe('car');

    const v = await mine();
    const size = { heightM: 3.5, widthM: null, lengthM: null, weightT: 7.5 };
    expect((await ana('PUT', `/api/vehicles/${v.id}`, { ...v, type: 'truck', truck: size })).status).toBe(200);
    const changed = (await ana<RouteDto>('PATCH', `/api/routes/${route.id}`, { vehicleId: null })).body;
    expect(changed.vehicle).toMatchObject({ type: 'truck', truck: size });
    expect(changed.plan?.stale).toBe(true);

    car.asked = [];
    expect((await ana('POST', `/api/routes/${route.id}/optimize`, {})).status).toBe(200);
    expect(truck.asked.at(-1)).toMatchObject({ vehicle: 'truck', truck: size });
    await ana('POST', '/api/directions', { from: start, to: start, routeId: route.id });
    await ana('POST', '/api/directions', { from: start, to: start });
    expect(truck.asked.slice(-2).every((o) => o.vehicle === 'truck')).toBe(true);
    expect(car.asked).toEqual([]);

    // Another size alone also makes the plan old.
    await ana('PUT', `/api/vehicles/${v.id}`, { ...v, type: 'truck', truck: { ...size, heightM: 4 } });
    expect((await ana<RouteDto>('PATCH', `/api/routes/${route.id}`, { vehicleId: null })).body.plan?.stale).toBe(true);
    const bob = await client('bob@example.com');
    expect((await bob('POST', '/api/directions', { from: start, to: start, routeId: route.id })).status).toBe(404);
    await ana('PUT', `/api/vehicles/${v.id}`, { ...v, type: 'car' });
  });

  it('does not offer trucks without an engine for them', async () => {
    expect((await ana<PublicConfigDto>('GET', '/api/config')).body.vehicles).toContain('truck');
    const plain = await testDeps();
    const other = await buildApp(plain);
    expect((await other.inject({ url: '/api/config' })).json().vehicles).toEqual(['car', 'motorbike', 'van', 'bicycle', 'other']);
    const headers = { 'x-derepart-client': 'native' };
    const reg = await other.inject({ method: 'POST', url: '/api/auth/register', headers, payload: { name: 'Eva', email: 'eva@example.com', password: 'segredo-123' } });
    const auth = { ...headers, authorization: `Bearer ${reg.json().token}` };
    const refused = await other.inject({ method: 'POST', url: '/api/vehicles', headers: auth, payload: { type: 'truck' } });
    expect(refused.statusCode).toBe(400);
    await expect(plain.maps.directions(start, start, { vehicle: 'truck' })).rejects.toMatchObject({ code: 'PROVIDER_UNAVAILABLE' });
    await other.close();
    await plain.close();
  });

  it('saves, edits and deletes places, each driver only their own', async () => {
    const place = { kind: 'warehouse', label: 'Nave central', address: 'Calle Real, 40', street: 'Calle Real', number: '40', city: 'Alhaurín de la Torre', lat: 36.66, lng: -4.56 };
    const made = await ana<SavedPlaceDto>('POST', '/api/places', place);
    expect(made.status).toBe(201);
    expect(made.body).toMatchObject({ ...place, postalCode: null });
    const carl = await client('carl@example.com');
    expect((await carl('PUT', `/api/places/${made.body.id}`, place)).status).toBe(404);
    expect((await carl<SavedPlaceDto[]>('GET', '/api/places')).body).toEqual([]);
    const edited = await ana<SavedPlaceDto>('PUT', `/api/places/${made.body.id}`, { ...place, kind: 'office', label: 'Oficina' });
    expect(edited.body).toMatchObject({ id: made.body.id, kind: 'office', label: 'Oficina' });
    // Older clients send no kind and no address parts.
    expect((await ana<SavedPlaceDto>('POST', '/api/places', { label: 'Casa', address: 'x', lat: 1, lng: 1 })).body).toMatchObject({ kind: 'other', street: null });
    expect((await ana('DELETE', `/api/places/${made.body.id}`)).status).toBe(204);
    expect((await ana<SavedPlaceDto[]>('GET', '/api/places')).body.map((p) => p.label)).toEqual(['Casa']);
  });

  it('waits for the start of a window and says when the end is missed', async () => {
    const route = (await ana<RouteDto>('POST', '/api/routes', { start })).body;
    let r = (await ana<RouteDto>('POST', `/api/routes/${route.id}/deliveries`, stop(1, { timeWindowStart: '11:00', timeWindowEnd: '12:00' }))).body;
    const id = r.deliveries[0].id;
    // 10:00 in Madrid (winter).
    const departureAt = '2027-01-12T09:00:00.000Z';
    let plan = (await ana<OptimizeResultDto>('POST', `/api/routes/${route.id}/optimize`, { departureAt })).body.route;
    expect(plan.deliveries[0].etaAt).toBe('2027-01-12T10:00:00.000Z');
    expect(plan.deliveries[0].windowViolated).toBe(false);

    r = (await ana<RouteDto>('PATCH', `/api/routes/${route.id}/deliveries/${id}`, { timeWindowStart: null, timeWindowEnd: '10:05' })).body;
    expect(r.plan?.stale).toBe(true);
    plan = (await ana<OptimizeResultDto>('POST', `/api/routes/${route.id}/optimize`, { departureAt })).body.route;
    expect(plan.deliveries[0].windowViolated).toBe(true);
    const wrong = await ana('PATCH', `/api/routes/${route.id}/deliveries/${id}`, { timeWindowStart: '12:00', timeWindowEnd: '11:00' });
    expect(wrong.status).toBe(400);
  });
});
