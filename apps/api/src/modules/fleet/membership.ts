import { and, asc, eq, inArray, ne } from 'drizzle-orm';
import { MANAGER_ROLES } from '@derepart/shared';
import type { Db } from '../../db/client';
import { driverPositions, memberships, organizations, routes } from '../../db/schema';

/** What the driver had not finished goes back to the company, without a driver. */
export async function releaseRoutes(db: Db, orgId: string, userId: string) {
  const open = and(eq(routes.orgId, orgId), eq(routes.userId, userId));
  const freed = await db
    .update(routes)
    .set({ status: 'planned' })
    .where(and(open, eq(routes.status, 'in_progress')))
    .returning({ id: routes.id });
  if (freed.length) await db.delete(driverPositions).where(eq(driverPositions.userId, userId));
  await db
    .update(routes)
    .set({ userId: null, vehicleId: null })
    .where(and(open, inArray(routes.status, ['draft', 'planned'])));
}

/** Before an account is deleted: its companies pass to the next manager, or go with it when there is none. */
export async function leaveCompanies(db: Db, userId: string) {
  const mine = await db
    .select({ orgId: memberships.orgId, role: memberships.role })
    .from(memberships)
    .innerJoin(organizations, eq(organizations.id, memberships.orgId))
    .where(and(eq(memberships.userId, userId), eq(organizations.kind, 'company')));
  for (const { orgId, role } of mine) {
    if (role === 'owner') {
      const [next] = await db
        .select({ id: memberships.id })
        .from(memberships)
        .where(and(eq(memberships.orgId, orgId), ne(memberships.userId, userId), inArray(memberships.role, [...MANAGER_ROLES])))
        .orderBy(asc(memberships.createdAt))
        .limit(1);
      if (!next) {
        await db.delete(organizations).where(eq(organizations.id, orgId));
        continue;
      }
      await db.update(memberships).set({ role: 'owner' }).where(eq(memberships.id, next.id));
    }
    await releaseRoutes(db, orgId, userId);
  }
}
