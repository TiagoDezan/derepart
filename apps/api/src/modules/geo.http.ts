import { directionsSchema, geocodeRequestSchema, placeSearchSchema, reverseGeocodeSchema, type PublicConfigDto, MAX_STOPS_PER_ROUTE } from '@derepart/shared';
import type { FastifyInstance } from 'fastify';
import { requireAuth } from '../auth/auth';
import type { AppDeps } from '../context';
import { AppError } from '../lib/errors';
import type { RoutesService } from './routes/routes.service';

export function geoHttp(app: FastifyInstance, deps: AppDeps, routes: RoutesService) {
  const geoLimit = { rateLimit: { max: 60, timeWindow: '1 minute' } };

  app.get('/api/config', async (): Promise<PublicConfigDto> => ({
    authProvider: deps.config.AUTH_PROVIDER,
    mapProvider: deps.maps.routingName,
    trafficAware: deps.maps.capabilities.traffic,
    roadPreferences: deps.maps.capabilities.roadPreferences,
    geocoders: deps.maps.geocoderNames,
    aiProvider: deps.ai.name,
    fleet: deps.config.FLEET_ENABLED ?? false,
    maxStops: MAX_STOPS_PER_ROUTE,
  }));

  app.post('/api/geocode', { config: geoLimit }, async (req) => {
    requireAuth(req);
    const input = geocodeRequestSchema.parse(req.body);
    if (!input.street && !input.query) throw new AppError('VALIDATION', { fields: { street: 'Informe a rua ou um endereço' } });
    return deps.maps.geocode(input);
  });

  /** Search as you type. POST so that what the driver types never ends up in access logs. */
  app.post('/api/geocode/suggest', { config: { rateLimit: { max: 120, timeWindow: '1 minute' } } }, async (req) => {
    requireAuth(req);
    const { q, lat, lng } = placeSearchSchema.parse(req.body);
    return { places: await deps.maps.searchPlaces(q, lat != null && lng != null ? { lat, lng } : null) };
  });

  /** Directions to one stop for the in-app GPS. POST so that positions never end up in access logs. */
  app.post('/api/directions', { config: geoLimit }, async (req) => {
    const ctx = requireAuth(req);
    const { from, to, routeId } = directionsSchema.parse(req.body);
    return deps.maps.directions(from, to, await routes.vehicleFor(ctx, routeId));
  });

  app.get('/api/geocode/reverse', { config: geoLimit }, async (req) => {
    requireAuth(req);
    const { lat, lng } = reverseGeocodeSchema.parse(req.query);
    return { candidate: await deps.maps.reverseGeocode(lat, lng) };
  });
}
