import { provinceFromPostalCode, type LatLng, type PlaceSuggestion } from '@derepart/shared';
import { fetchJson } from '../../../lib/http';
import type { PlaceProvider } from '../types';

interface PhotonFeature {
  properties: {
    name?: string;
    street?: string;
    housenumber?: string;
    postcode?: string;
    city?: string;
    countrycode?: string;
  };
  geometry: { coordinates: [number, number] };
}

/** Mainland Spain, Balearic and Canary Islands, Ceuta and Melilla. */
const SPAIN_BBOX = '-18.4,27.5,4.6,43.9';

/**
 * Photon (photon.komoot.io): OpenStreetMap search made for autocomplete, unlike Nominatim,
 * whose policy forbids it. Finds businesses and public buildings by name.
 */
export class PhotonPlaces implements PlaceProvider {
  readonly name = 'photon';

  constructor(
    private readonly baseUrl: string,
    private readonly userAgent: string,
    private readonly timeoutMs: number,
  ) {}

  async search(text: string, near: LatLng | null): Promise<PlaceSuggestion[]> {
    const params = new URLSearchParams({ q: text, limit: '8', bbox: SPAIN_BBOX });
    if (near) {
      params.set('lat', String(near.lat));
      params.set('lon', String(near.lng));
    }
    const res = await fetchJson<{ features?: PhotonFeature[] }>(`${this.baseUrl}/api/?${params}`, {
      provider: this.name,
      timeoutMs: this.timeoutMs,
      retries: 0,
      headers: { 'User-Agent': this.userAgent },
    });
    const out: PlaceSuggestion[] = [];
    for (const f of res.features ?? []) {
      const s = this.toSuggestion(f);
      if (s && !out.some((o) => o.name === s.name && o.detail === s.detail)) out.push(s);
    }
    return out.slice(0, 6);
  }

  private toSuggestion(f: PhotonFeature): PlaceSuggestion | null {
    const p = f.properties;
    // The bounding box also covers Portugal and parts of France and Morocco.
    if (p.countrycode !== 'ES') return null;
    const address = [p.street, p.housenumber].filter(Boolean).join(', ');
    const name = p.name ?? address;
    if (!name) return null;
    const [lng, lat] = f.geometry.coordinates;
    // OSM's "county" is the comarca (Sierra de las Nieves), not the province.
    const province = provinceFromPostalCode(p.postcode)?.name ?? null;
    const town = [p.postcode, p.city].filter(Boolean).join(' ');
    return {
      name,
      detail: [p.name ? address : null, town, province !== p.city ? province : null].filter(Boolean).join(', '),
      street: p.street ?? null,
      number: p.housenumber ?? null,
      postalCode: p.postcode ?? null,
      city: p.city ?? null,
      province,
      country: 'ES',
      lat,
      lng,
      provider: this.name,
    };
  }
}
