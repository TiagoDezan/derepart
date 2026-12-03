import { and, between, eq, sql } from 'drizzle-orm';
import type { AppConfig } from '../config';
import type { Db } from '../db/client';
import { aiUsage } from '../db/schema';
import type { AiUsage } from '../providers/ai/types';

/** USD per million tokens (Claude API, first-party). Unknown models are priced high on purpose. */
const PRICES: Record<string, { input: number; output: number; cacheRead: number; cacheWrite: number; longFactor?: number }> = {
  // Haiku 5.5: prompts above 100K tokens cost 5× (labels are ~1K).
  'claude-haiku-5-5': { input: 0.1, output: 0.5, cacheRead: 0.01, cacheWrite: 0.125, longFactor: 5 },
  'claude-sonnet-5-5': { input: 2, output: 10, cacheRead: 0.1, cacheWrite: 2.5 },
  'claude-opus-5-5': { input: 4, output: 20, cacheRead: 0.2, cacheWrite: 5 },
};
const UNKNOWN = { input: 10, output: 50, cacheRead: 1, cacheWrite: 12.5 };
/** Charged when a provider reports no usage (other providers): about ten Haiku readings. */
const FALLBACK_COST_USD = 0.002;
/** Kept free below the cap so readings already in flight cannot push spend over it. */
const SAFETY_MARGIN_USD = 0.25;

export function costUsd(usage: AiUsage | undefined): number {
  if (!usage) return FALLBACK_COST_USD;
  const p = PRICES[usage.model] ?? UNKNOWN;
  const promptTokens = usage.inputTokens + usage.cacheReadTokens + usage.cacheWriteTokens;
  const f = p.longFactor && promptTokens > 100_000 ? p.longFactor : 1;
  return (
    (usage.inputTokens * p.input + usage.outputTokens * p.output + usage.cacheReadTokens * p.cacheRead + usage.cacheWriteTokens * p.cacheWrite) *
    f /
    1_000_000
  );
}

/** Usage rows are per user per UTC day ('YYYY-MM-DD'); the spend cap sums the whole month. */
export const currentDay = (now = new Date()) => now.toISOString().slice(0, 10);
export const currentMonth = (now = new Date()) => now.toISOString().slice(0, 7);

/**
 * Two limits on AI label reading: a daily quota per user and a monthly spend cap for the
 * whole service. When either is reached the reading falls back to the on-device/rule-based
 * result and the app says AI is unavailable for now.
 */
export class AiBudget {
  constructor(
    private readonly db: Db,
    private readonly config: Pick<AppConfig, 'AI_MONTHLY_BUDGET_USD' | 'AI_DAILY_READS_PER_USER'>,
  ) {}

  async spentUsd(month = currentMonth()): Promise<number> {
    const [row] = await this.db
      .select({ total: sql<string>`coalesce(sum(${aiUsage.costMicroUsd}), 0)` })
      .from(aiUsage)
      .where(between(aiUsage.period, `${month}-01`, `${month}-31`));
    return Number(row?.total ?? 0) / 1_000_000;
  }

  /**
   * Takes one reading from the user's daily quota (atomic, so parallel requests cannot
   * exceed it). Returns false when the quota or the monthly spend cap is reached.
   */
  async reserve(userId: string): Promise<boolean> {
    const limit = this.config.AI_DAILY_READS_PER_USER;
    if (limit <= 0) return false;
    const now = new Date();
    const period = currentDay(now);
    if ((await this.spentUsd(currentMonth(now))) >= this.config.AI_MONTHLY_BUDGET_USD - SAFETY_MARGIN_USD) return false;
    const rows = await this.db
      .insert(aiUsage)
      .values({ userId, period, reads: 1 })
      .onConflictDoUpdate({
        target: [aiUsage.userId, aiUsage.period],
        set: { reads: sql`${aiUsage.reads} + 1`, updatedAt: new Date() },
        setWhere: sql`${aiUsage.reads} < ${limit}`,
      })
      .returning({ reads: aiUsage.reads });
    return rows.length > 0;
  }

  /** Gives the reading back when the AI call did not happen (provider error). */
  async release(userId: string): Promise<void> {
    await this.db
      .update(aiUsage)
      .set({ reads: sql`greatest(${aiUsage.reads} - 1, 0)` })
      .where(and(eq(aiUsage.userId, userId), eq(aiUsage.period, currentDay())));
  }

  async record(userId: string, usage: AiUsage | undefined): Promise<void> {
    const micro = Math.ceil(costUsd(usage) * 1_000_000);
    await this.db
      .update(aiUsage)
      .set({ costMicroUsd: sql`${aiUsage.costMicroUsd} + ${micro}` })
      .where(and(eq(aiUsage.userId, userId), eq(aiUsage.period, currentDay())));
  }
}
