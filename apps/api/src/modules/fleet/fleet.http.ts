import {
  companySchema,
  createCompanyRouteSchema,
  inviteSchema,
  joinCompanySchema,
  latLngSchema,
  memberRoleSchema,
  memberVehicleSchema,
  shareLocationSchema,
  splitPreviewSchema,
  splitRouteSchema,
  updateCompanyRouteSchema,
} from '@derepart/shared';
import type { FastifyInstance, FastifyReply } from 'fastify';
import { z } from 'zod';
import { requireAuth } from '../../auth/auth';
import type { AppDeps } from '../../context';
import type { RoutesService } from '../routes/routes.service';
import type { PlayVerifier } from '../googlePlay';
import { FleetService } from './fleet.service';

const company = z.object({ id: z.uuid() });
const member = company.extend({ userId: z.uuid() });
const invite = company.extend({ inviteId: z.uuid() });
const route = company.extend({ routeId: z.uuid() });
const dayQuery = z.object({ day: z.iso.date() });
const perMinute = (max: number) => ({ config: { rateLimit: { max, timeWindow: '1 minute' } } });
const done = (reply: FastifyReply) => reply.status(204).send();

export function fleetHttp(app: FastifyInstance, deps: AppDeps, routesService: RoutesService, play: PlayVerifier | null) {
  const fleet = new FleetService(deps, routesService, play);

  app.get('/api/companies', async (req) => fleet.companies(requireAuth(req)));

  app.post('/api/companies', perMinute(10), async (req, reply) => {
    reply.status(201);
    return fleet.create(requireAuth(req), companySchema.parse(req.body).name);
  });

  /** Few tries per minute: the code is short. */
  app.post('/api/companies/join', perMinute(6), async (req) => fleet.join(requireAuth(req), joinCompanySchema.parse(req.body).code));

  app.patch('/api/companies/:id', async (req) => fleet.rename(requireAuth(req), company.parse(req.params).id, companySchema.parse(req.body).name));

  app.delete('/api/companies/:id', async (req, reply) => {
    await fleet.remove(requireAuth(req), company.parse(req.params).id);
    return done(reply);
  });

  // ---- people ----
  app.get('/api/companies/:id/members', async (req) => fleet.members(requireAuth(req), company.parse(req.params).id));

  app.patch('/api/companies/:id/members/:userId', async (req, reply) => {
    const p = member.parse(req.params);
    await fleet.setRole(requireAuth(req), p.id, p.userId, memberRoleSchema.parse(req.body).role);
    return done(reply);
  });

  app.put('/api/companies/:id/members/:userId/vehicle', async (req, reply) => {
    const p = member.parse(req.params);
    await fleet.setMemberVehicle(requireAuth(req), p.id, p.userId, memberVehicleSchema.parse(req.body));
    return done(reply);
  });

  app.delete('/api/companies/:id/members/:userId', async (req, reply) => {
    const p = member.parse(req.params);
    await fleet.removeMember(requireAuth(req), p.id, p.userId);
    return done(reply);
  });

  app.get('/api/companies/:id/invites', async (req) => fleet.invites(requireAuth(req), company.parse(req.params).id));

  app.post('/api/companies/:id/invites', perMinute(20), async (req, reply) => {
    reply.status(201);
    return fleet.invite(requireAuth(req), company.parse(req.params).id, inviteSchema.parse(req.body ?? {}).role);
  });

  app.delete('/api/companies/:id/invites/:inviteId', async (req, reply) => {
    const p = invite.parse(req.params);
    await fleet.revokeInvite(requireAuth(req), p.id, p.inviteId);
    return done(reply);
  });

  // ---- routes (their stops use /api/routes/:id, like any other route) ----
  app.get('/api/companies/:id/routes', async (req) => fleet.listRoutes(requireAuth(req), company.parse(req.params).id, dayQuery.parse(req.query).day));

  app.post('/api/companies/:id/routes', async (req, reply) => {
    reply.status(201);
    return fleet.createRoute(requireAuth(req), company.parse(req.params).id, createCompanyRouteSchema.parse(req.body));
  });

  app.patch('/api/companies/:id/routes/:routeId', async (req) => {
    const p = route.parse(req.params);
    return fleet.updateRoute(requireAuth(req), p.id, p.routeId, updateCompanyRouteSchema.parse(req.body));
  });

  app.post('/api/companies/:id/routes/:routeId/split/preview', perMinute(12), async (req) => {
    const p = route.parse(req.params);
    return fleet.previewSplit(requireAuth(req), p.id, p.routeId, splitPreviewSchema.parse(req.body).driverIds);
  });

  app.post('/api/companies/:id/routes/:routeId/split', perMinute(6), async (req) => {
    const p = route.parse(req.params);
    return fleet.split(requireAuth(req), p.id, p.routeId, splitRouteSchema.parse(req.body).pieces);
  });

  // ---- positions ----
  app.put('/api/companies/:id/share-location', async (req) =>
    fleet.setShareLocation(requireAuth(req), company.parse(req.params).id, shareLocationSchema.parse(req.body).shareLocation),
  );

  app.get('/api/companies/:id/positions', async (req) => fleet.positions(requireAuth(req), company.parse(req.params).id));

  app.post('/api/routes/:id/position', async (req) => ({
    shared: await fleet.reportPosition(requireAuth(req), company.parse(req.params).id, latLngSchema.parse(req.body)),
  }));
}
