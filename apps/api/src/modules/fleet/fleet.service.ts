import {
  isManager,
  OPTIMIZATION_PROFILES,
  type CompanyDto,
  type CompanyInviteDto,
  type CompanyMemberDto,
  type CreateCompanyRouteInput,
  type DriverPositionDto,
  type LatLng,
  type MemberVehicleInput,
  type MembershipRole,
  type OptimizationMode,
  type RouteDto,
  type RouteSummaryDto,
  type SplitPieceDto,
  type SplitRouteInput,
  type UpdateCompanyRouteInput,
  type VehicleType,
} from '@derepart/shared';
import { and, asc, eq, gt, inArray, isNull } from 'drizzle-orm';
import { randomInt } from 'node:crypto';
import type { AppDeps, AuthContext } from '../../context';
import type { Db } from '../../db/client';
import { companyInvites, deliveries, driverPositions, memberships, organizations, routes, users, userSettings, vehicles, type RouteRow } from '../../db/schema';
import { AppError } from '../../lib/errors';
import { sanitizeMatrix } from '../../optimization/evaluator';
import { solve } from '../../optimization/solver';
import type { RoutesService } from '../routes/routes.service';
import type { PlayVerifier } from '../googlePlay';
import { releaseRoutes } from './membership';
import { assertPlan, companyPlan, lockPlan } from './plans';
import { splitTour } from './split';

/** No 0/O, 1/I/L: the code is read aloud and typed on a phone. */
const CODE_ALPHABET = 'ABCDEFGHJKMNPQRSTUVWXYZ23456789';
const INVITE_DAYS = 7;
const MAX_COMPANIES = 5;
const MAX_MEMBERS = 200;
const MAX_OPEN_INVITES = 50;

const conflict = (message: string) => new AppError('CONFLICT', undefined, { message });
const forbidden = (message: string) => new AppError('FORBIDDEN', undefined, { message });

/** Companies: who is in them, and what their managers do with the routes of everyone. */
export class FleetService {
  constructor(
    private readonly deps: AppDeps,
    private readonly routes: RoutesService,
    private readonly play: PlayVerifier | null,
  ) {}

  private get db(): Db {
    return this.deps.db;
  }

  // ---- who is who ----

  private async roleIn(orgId: string, userId: string): Promise<MembershipRole | null> {
    const [m] = await this.db
      .select({ role: memberships.role })
      .from(memberships)
      .innerJoin(organizations, eq(organizations.id, memberships.orgId))
      .where(and(eq(memberships.orgId, orgId), eq(memberships.userId, userId), eq(organizations.kind, 'company')));
    return m?.role ?? null;
  }

  private async assertManager(ctx: AuthContext, orgId: string): Promise<MembershipRole> {
    const role = await this.roleIn(orgId, ctx.userId);
    if (!role) throw new AppError('NOT_FOUND');
    if (!isManager(role)) throw new AppError('FORBIDDEN');
    return role;
  }

  private async assertOwner(ctx: AuthContext, orgId: string) {
    if ((await this.assertManager(ctx, orgId)) !== 'owner') throw forbidden('Só o dono da empresa pode fazer isso.');
  }

  private assertEnabled() {
    if (!this.deps.config.FLEET_ENABLED) throw forbidden('O modo empresa ainda não está disponível.');
  }

  // ---- companies ----

  async companies(ctx: AuthContext): Promise<CompanyDto[]> {
    const rows = await this.db
      .select({ id: organizations.id, name: organizations.name, role: memberships.role, shareLocation: memberships.shareLocation })
      .from(memberships)
      .innerJoin(organizations, eq(organizations.id, memberships.orgId))
      .where(and(eq(memberships.userId, ctx.userId), eq(organizations.kind, 'company')))
      .orderBy(asc(organizations.createdAt));
    return Promise.all(rows.map(async (c) => ({ ...c, plan: isManager(c.role) ? await companyPlan(this.db, this.play, c.id) : null })));
  }

  private async company(ctx: AuthContext, orgId: string): Promise<CompanyDto> {
    const found = (await this.companies(ctx)).find((c) => c.id === orgId);
    if (!found) throw new AppError('NOT_FOUND');
    return found;
  }

  async create(ctx: AuthContext, name: string): Promise<CompanyDto> {
    this.assertEnabled();
    if ((await this.companies(ctx)).filter((c) => c.role === 'owner').length >= MAX_COMPANIES) throw conflict('Você já tem empresas demais.');
    const id = await this.db.transaction(async (tx) => {
      const [org] = await tx.insert(organizations).values({ name, kind: 'company' }).returning();
      await tx.insert(memberships).values({ orgId: org.id, userId: ctx.userId, role: 'owner' });
      return org.id;
    });
    return this.company(ctx, id);
  }

  async rename(ctx: AuthContext, orgId: string, name: string): Promise<CompanyDto> {
    await this.assertOwner(ctx, orgId);
    await this.db.update(organizations).set({ name }).where(eq(organizations.id, orgId));
    return this.company(ctx, orgId);
  }

  async remove(ctx: AuthContext, orgId: string) {
    await this.assertOwner(ctx, orgId);
    await this.db.delete(organizations).where(eq(organizations.id, orgId));
  }

  // ---- invites ----

  async invites(ctx: AuthContext, orgId: string): Promise<CompanyInviteDto[]> {
    await this.assertManager(ctx, orgId);
    const rows = await this.db.select().from(companyInvites).where(this.openInvites(orgId)).orderBy(asc(companyInvites.createdAt));
    return rows.map(toInviteDto);
  }

  private openInvites(orgId: string) {
    return and(eq(companyInvites.orgId, orgId), isNull(companyInvites.usedAt), gt(companyInvites.expiresAt, new Date()));
  }

  async invite(ctx: AuthContext, orgId: string, role: MembershipRole): Promise<CompanyInviteDto> {
    if (role === 'driver') await this.assertManager(ctx, orgId);
    else await this.assertOwner(ctx, orgId);
    await assertPlan(this.db, this.play, orgId, role === 'driver' ? 1 : 0);
    if ((await this.db.$count(companyInvites, this.openInvites(orgId))) >= MAX_OPEN_INVITES) throw conflict('Há convites abertos demais. Apague algum.');
    const code = Array.from({ length: 8 }, () => CODE_ALPHABET[randomInt(CODE_ALPHABET.length)]).join('');
    const [row] = await this.db
      .insert(companyInvites)
      .values({ orgId, code, role, expiresAt: new Date(Date.now() + INVITE_DAYS * 86_400_000) })
      .returning();
    return toInviteDto(row);
  }

  async revokeInvite(ctx: AuthContext, orgId: string, id: string) {
    await this.assertManager(ctx, orgId);
    await this.db.delete(companyInvites).where(and(eq(companyInvites.id, id), eq(companyInvites.orgId, orgId)));
  }

  async join(ctx: AuthContext, code: string): Promise<CompanyDto> {
    this.assertEnabled();
    const orgId = await this.db.transaction(async (tx) => {
      const [invite] = await tx
        .update(companyInvites)
        .set({ usedAt: new Date() })
        .where(and(eq(companyInvites.code, code), isNull(companyInvites.usedAt), gt(companyInvites.expiresAt, new Date())))
        .returning();
      if (!invite) throw new AppError('NOT_FOUND', undefined, { message: 'Este convite não existe, já foi usado ou venceu.' });
      const [already] = await tx
        .select({ id: memberships.id })
        .from(memberships)
        .where(and(eq(memberships.orgId, invite.orgId), eq(memberships.userId, ctx.userId)));
      if (already) throw conflict('Você já faz parte desta empresa.'); // and the invite stays unused
      if ((await tx.$count(memberships, eq(memberships.orgId, invite.orgId))) >= MAX_MEMBERS) throw conflict('Esta empresa já está completa.');
      await lockPlan(tx as unknown as Db, invite.orgId);
      await tx.insert(memberships).values({ orgId: invite.orgId, userId: ctx.userId, role: invite.role });
      await assertPlan(tx as unknown as Db, this.play, invite.orgId); // with this person already in
      return invite.orgId;
    });
    return this.company(ctx, orgId);
  }

  // ---- members ----

  async members(ctx: AuthContext, orgId: string): Promise<CompanyMemberDto[]> {
    await this.assertManager(ctx, orgId);
    const rows = await this.db
      .select({
        userId: users.id,
        name: users.name,
        email: users.email,
        role: memberships.role,
        shareLocation: memberships.shareLocation,
        type: vehicles.type,
        plate: vehicles.plate,
        brand: vehicles.brand,
        model: vehicles.model,
      })
      .from(memberships)
      .innerJoin(users, eq(users.id, memberships.userId))
      .leftJoin(vehicles, and(eq(vehicles.userId, users.id), eq(vehicles.isDefault, true)))
      .where(eq(memberships.orgId, orgId))
      .orderBy(asc(users.name));
    return rows.map(({ type, plate, brand, model, ...m }) => ({ ...m, vehicle: { type: (type ?? 'car') as VehicleType, plate, brand, model } }));
  }

  /** The vehicle of a driver, filled in by a manager. It is the same one the driver sees in their settings. */
  async setMemberVehicle(ctx: AuthContext, orgId: string, userId: string, v: MemberVehicleInput) {
    await this.assertManager(ctx, orgId);
    if (!(await this.roleIn(orgId, userId))) throw new AppError('NOT_FOUND');
    const [mine] = await this.db.update(vehicles).set(v).where(and(eq(vehicles.userId, userId), eq(vehicles.isDefault, true))).returning({ id: vehicles.id });
    if (!mine) {
      const [own] = await this.db
        .select({ id: organizations.id })
        .from(memberships)
        .innerJoin(organizations, eq(organizations.id, memberships.orgId))
        .where(and(eq(memberships.userId, userId), eq(organizations.kind, 'personal')));
      if (!own) throw new AppError('NOT_FOUND');
      await this.db.insert(vehicles).values({ ...v, name: 'Mi vehículo', orgId: own.id, userId, isDefault: true });
    }
    await this.routes.refreshVehicle(orgId, userId);
  }

  async setRole(ctx: AuthContext, orgId: string, userId: string, role: MembershipRole) {
    await this.assertOwner(ctx, orgId);
    if ((await this.roleIn(orgId, userId)) === 'owner') throw conflict('O dono da empresa não pode mudar de papel.');
    await this.db.transaction(async (txRaw) => {
      const tx = txRaw as unknown as Db;
      await lockPlan(tx, orgId);
      await tx.update(memberships).set({ role }).where(and(eq(memberships.orgId, orgId), eq(memberships.userId, userId)));
      if (role === 'driver') await assertPlan(tx, this.play, orgId);
    });
  }

  /** A manager takes a driver out, the owner takes anyone out, and anyone but the owner leaves. */
  async removeMember(ctx: AuthContext, orgId: string, userId: string) {
    const target = await this.roleIn(orgId, userId);
    if (ctx.userId !== userId) {
      if (target && target !== 'driver') await this.assertOwner(ctx, orgId);
      else await this.assertManager(ctx, orgId);
    }
    if (!target) throw new AppError('NOT_FOUND');
    if (target === 'owner') throw conflict('O dono não pode sair da empresa. Apague a empresa se ela não for mais usada.');
    await this.db.transaction(async (txRaw) => {
      const tx = txRaw as unknown as Db;
      await releaseRoutes(tx, orgId, userId);
      await tx.delete(memberships).where(and(eq(memberships.orgId, orgId), eq(memberships.userId, userId)));
    });
  }

  // ---- routes ----

  private async assertMember(orgId: string, userIds: string[]) {
    const found = await this.db.$count(memberships, and(eq(memberships.orgId, orgId), inArray(memberships.userId, userIds)));
    if (found !== userIds.length) throw new AppError('VALIDATION', { fields: { driverId: 'Este motorista não faz parte da empresa' } });
  }

  private async companyRoute(ctx: AuthContext, orgId: string, routeId: string): Promise<RouteRow> {
    await this.assertManager(ctx, orgId);
    const [route] = await this.db.select().from(routes).where(and(eq(routes.id, routeId), eq(routes.orgId, orgId)));
    if (!route) throw new AppError('NOT_FOUND');
    return route;
  }

  async listRoutes(ctx: AuthContext, orgId: string, day: string): Promise<RouteSummaryDto[]> {
    await this.assertManager(ctx, orgId);
    return this.routes.listCompanyRoutes(orgId, day);
  }

  async createRoute(ctx: AuthContext, orgId: string, input: CreateCompanyRouteInput): Promise<RouteDto> {
    await this.assertManager(ctx, orgId);
    await assertPlan(this.db, this.play, orgId);
    const driverId = input.driverId ?? null;
    if (driverId) await this.assertMember(orgId, [driverId]);
    return this.routes.createRoute(
      ctx,
      { ...input, optimizationMode: input.optimizationMode ?? 'balanced' },
      { orgId, driverId, scheduledOn: input.scheduledOn, departTime: input.departTime ?? null },
    );
  }

  async updateRoute(ctx: AuthContext, orgId: string, routeId: string, change: UpdateCompanyRouteInput): Promise<RouteDto> {
    const route = await this.companyRoute(ctx, orgId, routeId);
    if (change.driverId) {
      await assertPlan(this.db, this.play, orgId);
      await this.assertMember(orgId, [change.driverId]);
    }
    await this.routes.assignRoute(route, change);
    return this.routes.getRoute(ctx, routeId);
  }

  private async divisible(ctx: AuthContext, orgId: string, routeId: string, driverIds: string[]) {
    const route = await this.companyRoute(ctx, orgId, routeId);
    if (!['draft', 'planned'].includes(route.status)) throw conflict('Só dá para dividir uma rota que ainda não começou.');
    await assertPlan(this.db, this.play, orgId);
    await this.assertMember(orgId, driverIds);
    const stops = await this.db.select().from(deliveries).where(eq(deliveries.routeId, routeId)).orderBy(asc(deliveries.createdAt));
    return { route, stops };
  }

  /** How the stops of one route would be shared among several drivers. Changes nothing. */
  async previewSplit(ctx: AuthContext, orgId: string, routeId: string, driverIds: string[]): Promise<SplitPieceDto[]> {
    const { route, stops } = await this.divisible(ctx, orgId, routeId, driverIds);
    if (stops.length < driverIds.length) throw conflict('Há menos entregas do que motoristas.');
    if (route.startLat == null || route.startLng == null || stops.some((d) => d.lat == null || d.lng == null)) {
      throw new AppError('VALIDATION', { fields: { start: 'Falta a localização de alguma parada' } });
    }

    const start: LatLng = { lat: route.startLat, lng: route.startLng };
    const mode = route.optimizationMode as OptimizationMode;
    const matrix = await this.deps.maps.calculateMatrix([start, ...stops.map((d) => ({ lat: d.lat!, lng: d.lng! }))], { vehicle: 'car', mode });
    const nodes = stops.map((_, i) => i + 1);
    const clean = sanitizeMatrix(matrix.durations, matrix.distances, [0, ...nodes]);
    if (clean.unreachable.length) throw new AppError('ROUTE_IMPOSSIBLE', { deliveryIds: clean.unreachable.map((n) => stops[n - 1]?.id).filter(Boolean) });

    const [settings] = await this.db.select({ serviceS: userSettings.serviceTimeS }).from(userSettings).where(eq(userSettings.userId, ctx.userId));
    const serviceS = settings?.serviceS ?? 180;
    const profile = OPTIMIZATION_PROFILES[mode];
    // Time slots are left to each driver's own plan: here they would only tangle the areas.
    const tour = solve({
      durations: clean.durations,
      distances: clean.distances,
      stops: nodes.map((node) => ({ node, serviceS, priority: 'normal' as const, windowStartS: null, windowEndS: null })),
      end: 'origin',
      weights: { time: profile.time, distance: profile.distance },
      timeLimitMs: this.deps.config.OPTIMIZER_TIME_LIMIT_MS,
    });
    const pieces = splitTour(tour.order, clean.durations, serviceS, driverIds.length, route.returnToStart);
    return pieces.map((piece, i) => {
      const trip = [0, ...piece, ...(route.returnToStart ? [0] : [])];
      const sum = (m: number[][]) => trip.slice(1).reduce((t, node, k) => t + m[trip[k]][node], 0);
      return {
        driverId: driverIds[i],
        deliveryIds: piece.map((n) => stops[n - 1].id),
        distanceM: sum(clean.distances),
        durationS: sum(clean.durations) + piece.length * serviceS,
      };
    });
  }

  /** Shares the stops as in the preview: one route per driver, already ordered. */
  async split(ctx: AuthContext, orgId: string, routeId: string, pieces: SplitRouteInput['pieces']): Promise<RouteSummaryDto[]> {
    const driverIds = pieces.map((p) => p.driverId);
    const { route, stops } = await this.divisible(ctx, orgId, routeId, driverIds);
    const given = new Set(pieces.flatMap((p) => p.deliveryIds));
    if (given.size !== stops.length || stops.some((d) => !given.has(d.id))) throw conflict('As paradas da rota mudaram. Divida de novo.');

    const names = new Map((await this.db.select({ id: users.id, name: users.name }).from(users).where(inArray(users.id, driverIds))).map((u) => [u.id, u.name]));
    const created: string[] = [];
    await this.db.transaction(async (tx) => {
      // Two managers dividing at once, or a stop added meanwhile: nothing may be lost.
      const [locked] = await tx.select({ status: routes.status }).from(routes).where(eq(routes.id, routeId)).for('update');
      if (!locked || !['draft', 'planned'].includes(locked.status)) throw new AppError('CONFLICT');
      for (const piece of pieces) {
        const [r] = await tx
          .insert(routes)
          .values({
            orgId,
            userId: null,
            name: `${route.name} · ${names.get(piece.driverId)}`.slice(0, 80),
            optimizationMode: route.optimizationMode,
            returnToStart: route.returnToStart,
            startLabel: route.startLabel,
            startLat: route.startLat,
            startLng: route.startLng,
            scheduledOn: route.scheduledOn,
            departTime: route.departTime,
          })
          .returning({ id: routes.id });
        created.push(r.id);
        await tx
          .update(deliveries)
          .set({ routeId: r.id, sequence: null, legDistanceM: null, legDurationS: null, etaAt: null, windowViolated: false })
          .where(and(eq(deliveries.routeId, routeId), inArray(deliveries.id, piece.deliveryIds)));
      }
      if ((await tx.$count(deliveries, eq(deliveries.routeId, routeId))) > 0) throw new AppError('CONFLICT');
      await tx.delete(routes).where(eq(routes.id, routeId));
    });

    for (const [i, id] of created.entries()) {
      await this.routes.assignRoute(await this.companyRoute(ctx, orgId, id), { driverId: driverIds[i] });
      // The stops are shared already: if the map service fails now, the route is only left to calculate.
      await this.routes.optimize(ctx, id, {}).catch((err: unknown) => {
        if (!(err instanceof AppError)) throw err;
      });
    }
    const day = route.scheduledOn;
    const all = day ? await this.routes.listCompanyRoutes(orgId, day) : [];
    return all.filter((r) => created.includes(r.id));
  }

  // ---- where the drivers are ----

  async setShareLocation(ctx: AuthContext, orgId: string, share: boolean): Promise<CompanyDto> {
    if (!(await this.roleIn(orgId, ctx.userId))) throw new AppError('NOT_FOUND');
    await this.db
      .update(memberships)
      .set({ shareLocation: share })
      .where(and(eq(memberships.orgId, orgId), eq(memberships.userId, ctx.userId)));
    if (!share) await this.db.delete(driverPositions).where(eq(driverPositions.userId, ctx.userId));
    return this.company(ctx, orgId);
  }

  /** Kept only for a company route in progress whose driver agreed to it; otherwise it is dropped. */
  async reportPosition(ctx: AuthContext, routeId: string, p: LatLng): Promise<boolean> {
    const [ok] = await this.db
      .select({ id: routes.id })
      .from(routes)
      .innerJoin(organizations, and(eq(organizations.id, routes.orgId), eq(organizations.kind, 'company')))
      .innerJoin(memberships, and(eq(memberships.orgId, routes.orgId), eq(memberships.userId, ctx.userId), eq(memberships.shareLocation, true)))
      .where(and(eq(routes.id, routeId), eq(routes.userId, ctx.userId), eq(routes.status, 'in_progress')));
    if (!ok) return false;
    const row = { routeId, lat: p.lat, lng: p.lng, at: new Date() };
    await this.db
      .insert(driverPositions)
      .values({ userId: ctx.userId, ...row })
      .onConflictDoUpdate({ target: driverPositions.userId, set: row });
    return true;
  }

  async positions(ctx: AuthContext, orgId: string): Promise<DriverPositionDto[]> {
    await this.assertManager(ctx, orgId);
    const rows = await this.db
      .select({ driver: { id: users.id, name: users.name }, p: driverPositions })
      .from(driverPositions)
      .innerJoin(routes, and(eq(routes.id, driverPositions.routeId), eq(routes.orgId, orgId), eq(routes.status, 'in_progress')))
      .innerJoin(users, eq(users.id, driverPositions.userId));
    return rows.map(({ driver, p }) => ({ driver, routeId: p.routeId, lat: p.lat, lng: p.lng, at: p.at.toISOString() }));
  }
}

const toInviteDto = (r: typeof companyInvites.$inferSelect): CompanyInviteDto => ({ id: r.id, code: r.code, role: r.role, expiresAt: r.expiresAt.toISOString() });
