import { afterEach, describe, expect, it, vi } from 'vitest';
import { nearbyQueries, normalizeQuery, rankNearby } from './addressMatching';
import { CartoCiudadGeocoder } from './geocoders/cartociudad';
import { PhotonPlaces } from './places/photon';
import type { RawCandidate } from './types';

const raw = (o: Partial<RawCandidate>): RawCandidate => ({
  formattedAddress: 'x', street: null, number: null, postalCode: null, city: 'Casarabonela', province: 'Málaga', provinceCode: '29',
  country: 'ES', lat: 36.78, lng: -4.84, precision: 'street', provider: 't', ...o,
});
const json = (body: unknown) => new Response(JSON.stringify(body), { status: 200 });

afterEach(() => vi.unstubAllGlobals());

describe('nearby suggestions for an address that was not found', () => {
  const q = normalizeQuery({ street: 'Calle Partido Comparate', number: '21', postalCode: '29566', city: 'Casarabonela', country: 'ES' });

  it('loosens the search: street, distinctive word, town', () => {
    expect(nearbyQueries(q).map((x) => x.query)).toEqual(['Calle Partido Comparate, Casarabonela', 'comparate, Casarabonela', 'Casarabonela']);
  });

  it('puts the matching district first, the town centre last, and drops other towns and unrelated streets', () => {
    const r = rankNearby(q, [
      raw({ street: 'Casarabonela', precision: 'locality', lat: 36.785, lng: -4.842 }),
      raw({ street: 'Lugar Comparate', postalCode: '29566', lat: 36.789, lng: -4.843 }),
      raw({ street: 'Calle Comparate', postalCode: '28001', city: 'Madrid' }),
      raw({ street: 'Calle Alta', postalCode: '29566', lat: 36.7, lng: -4.8 }),
    ]);
    expect(r.map((c) => c.street)).toEqual(['Lugar Comparate', 'Casarabonela']);
    expect(r.every((c) => c.issues.includes('low_precision') && c.score < 0.4)).toBe(true);
  });
});

describe('CartoCiudad positions', () => {
  const street = { id: '1', type: 'callejero', address: 'LUGAR COMPARATE, Casarabonela', tip_via: 'LUGAR', postalCode: '29566', muni: 'Casarabonela', province: 'Málaga', provinceCode: '29', lat: 0, lng: 0 };

  it('asks /find when /candidates answers 0,0', async () => {
    vi.stubGlobal('fetch', vi.fn(async (url: string) => (url.includes('/find?') ? json({ ...street, lat: 36.789, lng: -4.842 }) : json([street]))));
    const [c] = await new CartoCiudadGeocoder('https://cc.test', 1000).geocode({ street: 'Comparate', city: 'Casarabonela', country: 'ES' });
    expect([c.lat, c.lng]).toEqual([36.789, -4.842]);
  });

  it('never returns a candidate at 0,0', async () => {
    vi.stubGlobal('fetch', vi.fn(async (url: string) => (url.includes('/find?') ? json(null) : json([street]))));
    expect(await new CartoCiudadGeocoder('https://cc.test', 1000).geocode({ street: 'Comparate', city: 'Casarabonela', country: 'ES' })).toEqual([]);
  });
});

describe('Photon places', () => {
  it('maps businesses and leaves out other countries', async () => {
    const feature = (p: object) => ({ properties: p, geometry: { coordinates: [-4.917, 36.734] } });
    vi.stubGlobal('fetch', vi.fn(async () => json({
      features: [
        feature({ name: 'Ayuntamiento de Yunquera', street: 'Calle Blas Infante', postcode: '29410', city: 'Yunquera', county: 'Málaga', countrycode: 'ES' }),
        feature({ name: 'Yunquera', countrycode: 'PT' }),
      ],
    })));
    const r = await new PhotonPlaces('https://ph.test', 'ua', 1000).search('ayuntamiento yunquera', { lat: 36.7, lng: -4.9 });
    expect(r).toHaveLength(1);
    expect(r[0]).toMatchObject({ name: 'Ayuntamiento de Yunquera', detail: 'Calle Blas Infante, 29410 Yunquera, Málaga', lat: 36.734, lng: -4.917 });
  });
});
