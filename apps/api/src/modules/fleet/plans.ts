import type { CompanyPlanDto } from '@derepart/shared';
import { and, eq, inArray, sql } from 'drizzle-orm';
import type { Db } from '../../db/client';
import { companyPlans, memberships, organizations } from '../../db/schema';
import { AppError } from '../../lib/errors';
import { PlayTokenInvalid, playProUntil, type PlayVerifier } from '../googlePlay';

/** Rutea Empresas: what each store product pays for. The owner buys it, for all their companies together. */
export const APPLE_COMPANY_PRODUCTS: ReadonlyMap<string, number> = new Map([
  ['app.rutea.ios.company5.monthly', 5],
  ['app.rutea.ios.company5.yearly', 5],
  ['app.rutea.ios.company15.monthly', 15],
  ['app.rutea.ios.company15.yearly', 15],
]);
export const PLAY_COMPANY_PRODUCTS: ReadonlyMap<string, number> = new Map([
  ['rutea_company5', 5],
  ['rutea_company15', 15],
]);

type PlanRow = typeof companyPlans.$inferSelect;
export type Purchase = Omit<PlanRow, 'userId'>;

/**
 * Keeps what the store says now. Stores repeat old news and deliver out of order: an older purchase
 * never replaces a newer one (nor an older statement about the same purchase), and the end of one subscription doesn't end another.
 */
export async function savePurchase(db: Db, userId: string, p: Purchase, now = new Date()) {
  await db.transaction(async (tx) => {
    const [old] = await tx.select().from(companyPlans).where(eq(companyPlans.userId, userId)).for('update');
    if (old) {
      const same = old.store === p.store && old.reference === p.reference;
      const older = p.purchasedAt < old.purchasedAt;
      if (same && (older || (p.purchasedAt.getTime() === old.purchasedAt.getTime() && p.checkedAt < old.checkedAt))) return;
      if (!same && old.until > now && (older || p.until <= now)) return;
    }
    await tx.insert(companyPlans).values({ userId, ...p }).onConflictDoUpdate({ target: companyPlans.userId, set: p });
  });
}

/** Google renews without telling us: when the paid time is over, it is asked again (at most every few minutes). */
const RECHECK_MS = 5 * 60_000;

async function current(db: Db, play: PlayVerifier | null, userId: string): Promise<PlanRow | null> {
  const [row] = await db.select().from(companyPlans).where(eq(companyPlans.userId, userId));
  const now = new Date();
  if (!row || row.until > now) return row ?? null;
  if (row.store !== 'google' || !play || now.getTime() - row.checkedAt.getTime() < RECHECK_MS) return null;
  let until: Date | null = null;
  try {
    until = playProUntil(await play.subscription(row.reference), new Set(PLAY_COMPANY_PRODUCTS.keys()), now);
  } catch (err) {
    if (!(err instanceof PlayTokenInvalid)) return null; // Google isn't answering: asked again next time
  }
  await db.update(companyPlans).set({ checkedAt: now, ...(until ? { until } : {}) }).where(and(eq(companyPlans.userId, userId), eq(companyPlans.reference, row.reference)));
  return until ? { ...row, until } : null;
}

const ownerOf = async (db: Db, orgId: string) => {
  const [o] = await db.select({ id: memberships.userId }).from(memberships).where(and(eq(memberships.orgId, orgId), eq(memberships.role, 'owner')));
  return o?.id ?? null;
};

/** Drivers in all the companies of an owner; someone in two of them counts once. */
async function driversOf(db: Db, ownerId: string): Promise<number> {
  const owned = db
    .select({ id: organizations.id })
    .from(organizations)
    .innerJoin(memberships, eq(memberships.orgId, organizations.id))
    .where(and(eq(memberships.userId, ownerId), eq(memberships.role, 'owner'), eq(organizations.kind, 'company')));
  const [n] = await db
    .select({ n: sql<number>`count(distinct ${memberships.userId})::int` })
    .from(memberships)
    .where(and(eq(memberships.role, 'driver'), inArray(memberships.orgId, owned)));
  return n?.n ?? 0;
}

export async function companyPlan(db: Db, play: PlayVerifier | null, orgId: string): Promise<CompanyPlanDto> {
  const owner = await ownerOf(db, orgId);
  const row = owner ? await current(db, play, owner) : null;
  return { active: !!row, maxDrivers: row?.maxDrivers ?? 0, drivers: owner ? await driversOf(db, owner) : 0, until: row?.until.toISOString() ?? null, store: row?.store ?? null };
}

/** Planning work needs a plan that covers everyone; `adding` is one driver more. */
export async function assertPlan(db: Db, play: PlayVerifier | null, orgId: string, adding = 0) {
  const plan = await companyPlan(db, play, orgId);
  if (!plan.active) throw new AppError('COMPANY_PLAN_REQUIRED');
  if (plan.drivers + adding > plan.maxDrivers) throw new AppError('COMPANY_PLAN_FULL', { maxDrivers: plan.maxDrivers, drivers: plan.drivers });
}

/** Two people joining at once must not both take the last place: they wait for each other here. */
export async function lockPlan(db: Db, orgId: string) {
  const owner = await ownerOf(db, orgId);
  if (owner) await db.select({ id: companyPlans.userId }).from(companyPlans).where(eq(companyPlans.userId, owner)).for('update');
}
