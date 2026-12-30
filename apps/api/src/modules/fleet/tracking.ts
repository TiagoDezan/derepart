import type { DeliveryStatus, TrackingDto } from '@derepart/shared';
import { OPEN_DELIVERY_STATUSES } from '@derepart/shared';
import { and, eq, gt } from 'drizzle-orm';
import { randomBytes } from 'node:crypto';
import type { Db } from '../../db/client';
import { deliveries, driverPositions, memberships, organizations, routes, users, type DeliveryRow } from '../../db/schema';
import { AppError } from '../../lib/errors';
import { dayInZone } from '../routes/timeWindows';

/** The link of a delivery; always the same one, however many times it is asked for. */
export async function trackToken(db: Db, d: DeliveryRow): Promise<string> {
  if (d.trackToken) return d.trackToken;
  return db.transaction(async (tx) => {
    const [now] = await tx.select({ token: deliveries.trackToken }).from(deliveries).where(eq(deliveries.id, d.id)).for('update');
    if (now?.token) return now.token;
    const token = randomBytes(16).toString('base64url');
    await tx.update(deliveries).set({ trackToken: token }).where(eq(deliveries.id, d.id));
    return token;
  });
}

const isOpen = (d: { status: string }) => OPEN_DELIVERY_STATUSES.includes(d.status as DeliveryStatus);
/** After this the page is gone: it was for that day. */
const DAYS = 2;
/** An older position says nothing about where the driver is. */
const FRESH_MS = 5 * 60_000;

/**
 * What the recipient sees. The driver's position only while they are on their way to this very
 * stop: before that it would show the doors of other people.
 */
export async function tracking(db: Db, token: string, now = new Date()): Promise<TrackingDto> {
  const [row] = await db
    .select({ d: deliveries, r: routes, company: organizations.name, driver: users.name })
    .from(deliveries)
    .innerJoin(routes, eq(routes.id, deliveries.routeId))
    .innerJoin(organizations, and(eq(organizations.id, deliveries.orgId), eq(organizations.kind, 'company')))
    .leftJoin(users, eq(users.id, routes.userId))
    .where(eq(deliveries.trackToken, token));
  if (!row) throw new AppError('NOT_FOUND');
  const { d, r } = row;
  const since = d.deliveredAt ?? r.completedAt ?? (r.scheduledOn ? new Date(`${r.scheduledOn}T23:59:59Z`) : r.createdAt);
  if (r.piiPurgedAt || now.getTime() - since.getTime() > DAYS * 86_400_000) throw new AppError('NOT_FOUND');

  const base: TrackingDto = {
    company: row.company,
    status: 'planned',
    driver: null,
    day: r.scheduledOn ?? dayInZone(r.startedAt ?? r.createdAt),
    etaAt: d.etaAt?.toISOString() ?? null,
    stopsBefore: null,
    deliveredAt: null,
    door: null,
    position: null,
  };
  if (d.status === 'delivered') return { ...base, status: 'delivered', etaAt: null, deliveredAt: d.deliveredAt?.toISOString() ?? null };
  if (!isOpen(d) || r.status === 'completed' || r.status === 'cancelled') return { ...base, status: 'failed', etaAt: null };
  if (r.status !== 'in_progress') return base;

  const all = await db.select().from(deliveries).where(eq(deliveries.routeId, r.id));
  const open = all.filter(isOpen).sort((a, b) => (a.sequence ?? 1e9) - (b.sequence ?? 1e9) || a.createdAt.getTime() - b.createdAt.getTime());
  const before = open.findIndex((x) => x.id === d.id);
  const next = before === 0;
  const [p] = next
    ? await db
        .select({ lat: driverPositions.lat, lng: driverPositions.lng, at: driverPositions.at })
        .from(driverPositions)
        .innerJoin(memberships, and(eq(memberships.userId, driverPositions.userId), eq(memberships.orgId, r.orgId), eq(memberships.shareLocation, true)))
        .where(and(eq(driverPositions.routeId, r.id), gt(driverPositions.at, new Date(now.getTime() - FRESH_MS))))
    : [];
  return {
    ...base,
    status: next ? 'next' : 'on_route',
    driver: row.driver?.trim().split(/\s+/)[0] ?? null,
    stopsBefore: before,
    etaAt: arrival(open.slice(0, before + 1), all, r.startedAt, r.plan?.serviceTimeS ?? 180, now)?.toISOString() ?? base.etaAt,
    door: next && d.lat != null && d.lng != null ? { lat: d.lat, lng: d.lng } : null,
    position: p ? { lat: p.lat, lng: p.lng, at: p.at.toISOString() } : null,
  };
}

/** The plan was made before leaving: this counts from the last stop that was closed. */
function arrival(ahead: DeliveryRow[], all: DeliveryRow[], startedAt: Date | null, serviceS: number, now: Date): Date | null {
  if (ahead.some((x) => x.legDurationS == null)) return null;
  const last = Math.max(startedAt?.getTime() ?? 0, ...all.map((x) => x.deliveredAt?.getTime() ?? 0));
  if (!last) return null;
  const [first, ...rest] = ahead;
  const atFirst = Math.max(now.getTime(), last + first.legDurationS! * 1000);
  return new Date(atFirst + rest.reduce((s, x) => s + serviceS + x.legDurationS!, 0) * 1000);
}
