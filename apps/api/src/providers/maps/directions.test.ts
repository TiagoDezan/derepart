import { afterEach, describe, expect, it, vi } from 'vitest';
import { OsrmRouting } from './routing/osrm';
import { ValhallaRouting } from './routing/valhalla';

afterEach(() => vi.unstubAllGlobals());

const osrm = new OsrmRouting('https://osrm.test/', 'https://bike.test', 1000, 100);

describe('turn-by-turn directions', () => {
  it('keeps the maneuvers OSRM sends, with lat/lng in our order', async () => {
    const fetched: string[] = [];
    vi.stubGlobal('fetch', async (url: string) => {
      fetched.push(String(url));
      return Response.json({
        code: 'Ok',
        routes: [
          {
            distance: 250,
            duration: 40,
            geometry: 'abc',
            legs: [
              {
                distance: 250,
                duration: 40,
                steps: [
                  { name: 'Calle Real', distance: 200, maneuver: { type: 'depart', location: [-4.5, 36.6] } },
                  { name: '', ref: 'A-404', distance: 50, maneuver: { type: 'roundabout', modifier: 'right', exit: 2, location: [-4.51, 36.61] } },
                ],
              },
            ],
          },
        ],
      });
    });
    const r = await osrm.directions({ lat: 36.6, lng: -4.5 }, { lat: 36.62, lng: -4.52 }, { vehicle: 'car' });
    expect(fetched[0]).toContain('/route/v1/driving/-4.500000,36.600000;-4.520000,36.620000?');
    expect(r).toMatchObject({ distanceM: 250, durationS: 40, geometry: 'abc' });
    expect(r.steps[1]).toEqual({ type: 'roundabout', modifier: 'right', road: 'A-404', exit: 2, distanceM: 50, lat: 36.61, lng: -4.51 });
  });

  it('says when there is no road between the points', async () => {
    vi.stubGlobal('fetch', async () => Response.json({ code: 'NoRoute', message: 'x' }, { status: 400 }));
    await expect(osrm.directions({ lat: 0, lng: 0 }, { lat: 1, lng: 1 }, { vehicle: 'car' })).rejects.toMatchObject({ code: 'ROUTE_IMPOSSIBLE' });
  });

  it('sends a bicycle by the bicycle server', async () => {
    let asked = '';
    vi.stubGlobal('fetch', async (url: string) => {
      asked = String(url);
      return Response.json({ code: 'NoRoute' }, { status: 400 });
    });
    await osrm.directions({ lat: 0, lng: 0 }, { lat: 1, lng: 1 }, { vehicle: 'bicycle' }).catch(() => {});
    expect(asked).toContain('https://bike.test/route/');
  });

  it('tells Valhalla the size of the truck, only what is known', async () => {
    let body: Record<string, unknown> = {};
    vi.stubGlobal('fetch', async (_url: string, init: RequestInit) => {
      body = JSON.parse(String(init.body));
      return Response.json({ code: 'Ok', routes: [{ distance: 1, duration: 1, geometry: 'abc', legs: [{ distance: 1, duration: 1, steps: [] }] }] });
    });
    const truck = { heightM: 3.5, widthM: null, lengthM: null, weightT: 7.5 };
    const r = await new ValhallaRouting('https://valhalla.test', 1000, 50).directions({ lat: 0, lng: 0 }, { lat: 1, lng: 1 }, { vehicle: 'truck', truck });
    expect(r.geometry).toBe('abc');
    expect(body).toMatchObject({ costing: 'truck', format: 'osrm', shape_format: 'polyline5', costing_options: { truck: { height: 3.5, weight: 7.5 } } });
    expect((body.costing_options as { truck: object }).truck).not.toHaveProperty('width');
  });
});
