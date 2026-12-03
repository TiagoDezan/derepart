import { Environment, SignedDataVerifier, VerificationException } from '@apple/app-store-server-library';
import { eq } from 'drizzle-orm';
import type { FastifyInstance } from 'fastify';
import { readFileSync } from 'node:fs';
import { z } from 'zod';
import { requireAuth } from '../auth/auth';
import type { AppDeps } from '../context';
import type { Db } from '../db/client';
import { userSettings } from '../db/schema';
import { AppError } from '../lib/errors';
import { GooglePlayVerifier, PlayTokenInvalid, playProUntil } from './googlePlay';

const bodySchema = z.object({ signedTransaction: z.string().min(20).max(20_000) });
const playSchema = z.object({ productId: z.string().min(1).max(200), purchaseToken: z.string().min(10).max(4_000) });

/** Rutea Pro, as last verified from an App Store or Google Play purchase. */
export async function isPro(db: Db, userId: string, now = new Date()): Promise<boolean> {
  const [s] = await db.select({ proUntil: userSettings.proUntil }).from(userSettings).where(eq(userSettings.userId, userId));
  return !!s?.proUntil && s.proUntil > now;
}

/**
 * Verifies App Store signed transactions (JWS) with Apple's official library: certificate chain
 * up to Apple's root, bundle id and environment. Sandbox purchases (TestFlight, App Review) are
 * accepted; Xcode StoreKit-testing transactions are accepted only outside production, because
 * they are not signed by Apple.
 */
export class AppStoreVerifier {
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

  async verify(signedTransaction: string) {
    const env = unverifiedEnvironment(signedTransaction);
    const verifier = env ? this.verifiers.get(env) : undefined;
    if (!verifier) throw new AppError('FORBIDDEN', undefined, { message: 'Compra não verificável neste servidor.' });
    try {
      return await verifier.verifyAndDecodeTransaction(signedTransaction);
    } catch (err) {
      if (err instanceof VerificationException) throw new AppError('FORBIDDEN', undefined, { message: 'Compra inválida.', cause: err });
      throw err;
    }
  }
}

/** Reads the claimed environment only to pick the verifier; the verifier then checks everything. */
function unverifiedEnvironment(jws: string): Environment | null {
  try {
    const payload = JSON.parse(Buffer.from(jws.split('.')[1] ?? '', 'base64url').toString('utf8')) as { environment?: string };
    return Object.values(Environment).includes(payload.environment as Environment) ? (payload.environment as Environment) : null;
  } catch {
    return null;
  }
}

export function billingHttp(app: FastifyInstance, deps: AppDeps) {
  const verifier = new AppStoreVerifier(deps);
  const proProducts = new Set(deps.config.APPLE_PRO_PRODUCT_IDS.split(',').map((s) => s.trim()));

  /**
   * The app sends each current Rutea Pro transaction (after purchase, restore and at launch).
   * Pro is granted until the transaction's expiry; it must belong to this account.
   */
  app.post('/api/billing/appstore', { config: { rateLimit: { max: 20, timeWindow: '1 minute' } } }, async (req) => {
    const ctx = requireAuth(req);
    const { signedTransaction } = bodySchema.parse(req.body);
    const tx = await verifier.verify(signedTransaction);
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

  const play = deps.playVerifier !== undefined ? deps.playVerifier : GooglePlayVerifier.fromConfig(deps.config);
  const playProducts = new Set(deps.config.GOOGLE_PLAY_PRO_PRODUCT_IDS.split(',').map((s) => s.trim()));

  /**
   * Android: the app sends each Rutea Pro purchase token (after purchase, restore and at launch).
   * The token is looked up with Google, never trusted from the client; it must belong to this
   * account (obfuscatedAccountId is set to the user id at purchase).
   */
  app.post('/api/billing/play', { config: { rateLimit: { max: 20, timeWindow: '1 minute' } } }, async (req) => {
    const ctx = requireAuth(req);
    const { productId, purchaseToken } = playSchema.parse(req.body);
    if (!playProducts.has(productId)) throw new AppError('FORBIDDEN', undefined, { message: 'Produto desconhecido.' });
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
    // Test purchases come only from license testers set up in Play Console (like Apple's sandbox), so they count.
    const proUntil = playProUntil(sub, playProducts);
    await deps.db
      .update(userSettings)
      .set({ proUntil, proProductId: productId, proOriginalTransactionId: sub.latestOrderId ?? null })
      .where(eq(userSettings.userId, ctx.userId));
    return { pro: !!proUntil, proUntil: proUntil?.toISOString() ?? null };
  });
}
