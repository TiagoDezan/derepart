import { Environment, SignedDataVerifier, VerificationException, type JWSTransactionDecodedPayload } from '@apple/app-store-server-library';
import { eq } from 'drizzle-orm';
import type { FastifyInstance } from 'fastify';
import { readFileSync } from 'node:fs';
import { z } from 'zod';
import { requireAuth } from '../auth/auth';
import type { AppDeps } from '../context';
import type { Db } from '../db/client';
import { users, userSettings } from '../db/schema';
import { AppError } from '../lib/errors';
import { APPLE_COMPANY_PRODUCTS, PLAY_COMPANY_PRODUCTS, savePurchase } from './fleet/plans';
import { PlayTokenInvalid, playProUntil, type PlayVerifier } from './googlePlay';

const bodySchema = z.object({ signedTransaction: z.string().min(20).max(20_000) });
const playSchema = z.object({ productId: z.string().min(1).max(200), purchaseToken: z.string().min(10).max(4_000) });

/** Rutea Pro, as last verified from an App Store or Google Play purchase. */
export async function isPro(db: Db, userId: string, now = new Date()): Promise<boolean> {
  const [s] = await db.select({ proUntil: userSettings.proUntil }).from(userSettings).where(eq(userSettings.userId, userId));
  return !!s?.proUntil && s.proUntil > now;
}

export interface AppleVerifier {
  verify(signedTransaction: string): Promise<JWSTransactionDecodedPayload>;
  /** The transaction an App Store Server Notification is about, or null when it has none. */
  notification(signedPayload: string): Promise<JWSTransactionDecodedPayload | null>;
}

/** Rutea Empresas from an App Store transaction. Only for the account that bought it: the company depends on it. */
async function saveCompanyPurchase(db: Db, userId: string, tx: JWSTransactionDecodedPayload) {
  const maxDrivers = APPLE_COMPANY_PRODUCTS.get(tx.productId ?? '');
  if (!maxDrivers || !tx.expiresDate || !tx.purchaseDate || !tx.originalTransactionId) return;
  if (tx.isUpgraded) return; // replaced by the transaction of the bigger plan
  await savePurchase(db, userId, {
    store: 'apple',
    reference: tx.originalTransactionId,
    maxDrivers,
    until: new Date(tx.revocationDate ?? tx.expiresDate),
    purchasedAt: new Date(tx.purchaseDate),
    checkedAt: new Date(tx.signedDate ?? tx.purchaseDate),
  });
}

/**
 * Verifies App Store signed transactions (JWS) with Apple's official library: certificate chain
 * up to Apple's root, bundle id and environment. Sandbox purchases (TestFlight, App Review) are
 * accepted; Xcode StoreKit-testing transactions are accepted only outside production, because
 * they are not signed by Apple.
 */
export class AppStoreVerifier implements AppleVerifier {
  private readonly verifiers = new Map<Environment, SignedDataVerifier>();

  constructor(private readonly deps: AppDeps) {
    const { config } = deps;
    const roots = (config.APPLE_ROOT_CA_PATHS ?? '')
      .split(',')
      .map((p) => p.trim())
      .filter(Boolean)
      .map((p) => readFileSync(p));
    if (roots.length) {
      this.verifiers.set(Environment.SANDBOX, new SignedDataVerifier(roots, true, Environment.SANDBOX, config.APPLE_BUNDLE_ID));
      if (config.APPLE_APP_ID) {
        this.verifiers.set(
          Environment.PRODUCTION,
          new SignedDataVerifier(roots, true, Environment.PRODUCTION, config.APPLE_BUNDLE_ID, config.APPLE_APP_ID),
        );
      }
    }
    if (!config.isProd) {
      this.verifiers.set(Environment.XCODE, new SignedDataVerifier([], false, Environment.XCODE, config.APPLE_BUNDLE_ID));
    }
  }

  verify(signedTransaction: string) {
    return this.checked(claims(signedTransaction).environment, (v) => v.verifyAndDecodeTransaction(signedTransaction));
  }

  async notification(signedPayload: string) {
    const body = await this.checked(claims(signedPayload).data?.environment, (v) => v.verifyAndDecodeNotification(signedPayload));
    return body.data?.signedTransactionInfo ? this.verify(body.data.signedTransactionInfo) : null;
  }

  private async checked<T>(env: string | undefined, decode: (v: SignedDataVerifier) => Promise<T>): Promise<T> {
    const verifier = this.verifiers.get(env as Environment);
    if (!verifier) throw new AppError('FORBIDDEN', undefined, { message: 'Compra não verificável neste servidor.' });
    try {
      return await decode(verifier);
    } catch (err) {
      if (err instanceof VerificationException) throw new AppError('FORBIDDEN', undefined, { message: 'Compra inválida.', cause: err });
      throw err;
    }
  }
}

/** Reads the claimed environment only to pick the verifier; the verifier then checks everything. */
function claims(jws: string): { environment?: string; data?: { environment?: string } } {
  try {
    return (JSON.parse(Buffer.from(jws.split('.')[1] ?? '', 'base64url').toString('utf8')) ?? {}) as ReturnType<typeof claims>;
  } catch {
    return {};
  }
}

export function billingHttp(app: FastifyInstance, deps: AppDeps, play: PlayVerifier | null) {
  const verifier = deps.appleVerifier ?? new AppStoreVerifier(deps);
  const proProducts = new Set(deps.config.APPLE_PRO_PRODUCT_IDS.split(',').map((s) => s.trim()));

  /**
   * The app sends each current Rutea Pro transaction (after purchase, restore and at launch).
   * Pro is granted until the transaction's expiry; it must belong to this account.
   */
  app.post('/api/billing/appstore', { config: { rateLimit: { max: 20, timeWindow: '1 minute' } } }, async (req) => {
    const ctx = requireAuth(req);
    const { signedTransaction } = bodySchema.parse(req.body);
    const tx = await verifier.verify(signedTransaction);
    if (APPLE_COMPANY_PRODUCTS.has(tx.productId ?? '')) {
      if (tx.appAccountToken?.toLowerCase() !== ctx.userId.toLowerCase()) throw new AppError('FORBIDDEN', undefined, { message: 'Esta compra pertence a outra conta.' });
      await saveCompanyPurchase(deps.db, ctx.userId, tx);
      return { ok: true };
    }
    if (!tx.productId || !proProducts.has(tx.productId)) throw new AppError('FORBIDDEN', undefined, { message: 'Produto desconhecido.' });
    if (tx.appAccountToken && tx.appAccountToken.toLowerCase() !== ctx.userId.toLowerCase()) {
      throw new AppError('FORBIDDEN', undefined, { message: 'Esta compra pertence a outra conta.' });
    }
    const proUntil = tx.revocationDate || !tx.expiresDate ? null : new Date(tx.expiresDate);
    await deps.db
      .update(userSettings)
      .set({ proUntil, proProductId: tx.productId, proOriginalTransactionId: tx.originalTransactionId ?? null })
      .where(eq(userSettings.userId, ctx.userId));
    return { pro: !!proUntil && proUntil > new Date(), proUntil: proUntil?.toISOString() ?? null };
  });

  /**
   * Apple tells us here about renewals, refunds and plan changes (App Store Server Notifications V2),
   * so that a company keeps working when its owner doesn't open the app. The signature is the only access control.
   */
  app.post('/api/billing/appstore/notifications', { config: { rateLimit: { max: 300, timeWindow: '1 minute' } } }, async (req) => {
    const { signedPayload } = z.object({ signedPayload: z.string().min(20).max(100_000) }).parse(req.body);
    const tx = await verifier.notification(signedPayload);
    const userId = z.uuid().safeParse(tx?.appAccountToken);
    if (tx && userId.success) {
      const [user] = await deps.db.select({ id: users.id }).from(users).where(eq(users.id, userId.data));
      if (user) await saveCompanyPurchase(deps.db, user.id, tx);
    }
    return { ok: true };
  });

  const playProducts = new Set(deps.config.GOOGLE_PLAY_PRO_PRODUCT_IDS.split(',').map((s) => s.trim()));

  /**
   * Android: the app sends each Rutea Pro purchase token (after purchase, restore and at launch).
   * The token is looked up with Google, never trusted from the client; it must belong to this
   * account (obfuscatedAccountId is set to the user id at purchase).
   */
  app.post('/api/billing/play', { config: { rateLimit: { max: 20, timeWindow: '1 minute' } } }, async (req) => {
    const ctx = requireAuth(req);
    const { productId, purchaseToken } = playSchema.parse(req.body);
    const maxDrivers = PLAY_COMPANY_PRODUCTS.get(productId);
    if (!maxDrivers && !playProducts.has(productId)) throw new AppError('FORBIDDEN', undefined, { message: 'Produto desconhecido.' });
    if (!play) throw new AppError('FORBIDDEN', undefined, { message: 'Compra não verificável neste servidor.' });
    let sub;
    try {
      sub = await play.subscription(purchaseToken);
    } catch (err) {
      if (err instanceof PlayTokenInvalid) throw new AppError('FORBIDDEN', undefined, { message: 'Compra inválida.', cause: err });
      throw err;
    }
    const owner = sub.externalAccountIdentifiers?.obfuscatedExternalAccountId;
    if (owner && owner.toLowerCase() !== ctx.userId.toLowerCase()) {
      throw new AppError('FORBIDDEN', undefined, { message: 'Esta compra pertence a outra conta.' });
    }
    if (maxDrivers) {
      if (!owner) throw new AppError('FORBIDDEN', undefined, { message: 'Esta compra pertence a outra conta.' });
      const until = playProUntil(sub, new Set([productId]));
      const now = new Date();
      await savePurchase(deps.db, ctx.userId, { store: 'google', reference: purchaseToken, maxDrivers, until: until ?? now, purchasedAt: now, checkedAt: now });
      return { ok: !!until };
    }
    // Test purchases come only from license testers set up in Play Console (like Apple's sandbox), so they count.
    const proUntil = playProUntil(sub, playProducts);
    await deps.db
      .update(userSettings)
      .set({ proUntil, proProductId: productId, proOriginalTransactionId: sub.latestOrderId ?? null })
      .where(eq(userSettings.userId, ctx.userId));
    return { pro: !!proUntil, proUntil: proUntil?.toISOString() ?? null };
  });
}
