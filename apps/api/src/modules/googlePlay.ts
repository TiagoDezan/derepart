import { createSign } from 'node:crypto';
import { readFileSync } from 'node:fs';
import type { AppConfig } from '../config';

/** The part of a Google Play subscription (purchases.subscriptionsv2) that Rutea Pro needs. */
export interface PlaySubscription {
  /** e.g. SUBSCRIPTION_STATE_ACTIVE, _IN_GRACE_PERIOD, _CANCELED (still paid until expiry), _ON_HOLD, _EXPIRED. */
  subscriptionState: string;
  lineItems?: { productId: string; expiryTime?: string }[];
  externalAccountIdentifiers?: { obfuscatedExternalAccountId?: string };
  latestOrderId?: string;
  testPurchase?: object;
}

export interface PlayVerifier {
  subscription(purchaseToken: string): Promise<PlaySubscription>;
}

/** States in which the subscriber keeps access until the line item's expiry time. */
const ENTITLED = new Set(['SUBSCRIPTION_STATE_ACTIVE', 'SUBSCRIPTION_STATE_IN_GRACE_PERIOD', 'SUBSCRIPTION_STATE_CANCELED']);

/** Pro end date for a verified subscription, or null when it gives no access now. */
export function playProUntil(sub: PlaySubscription, productIds: Set<string>, now = new Date()): Date | null {
  if (!ENTITLED.has(sub.subscriptionState)) return null;
  const expiries = (sub.lineItems ?? [])
    .filter((li) => productIds.has(li.productId) && li.expiryTime)
    .map((li) => new Date(li.expiryTime!))
    .filter((d) => !Number.isNaN(d.getTime()));
  const until = expiries.length ? new Date(Math.max(...expiries.map((d) => d.getTime()))) : null;
  return until && until > now ? until : null;
}

interface ServiceAccount {
  client_email: string;
  private_key: string;
  token_uri?: string;
}

/**
 * Google Play Developer API with a service account (no SDK): a signed JWT is exchanged for an
 * access token with the androidpublisher scope, then the purchase token is looked up server-side.
 * The service account must be invited in Play Console with "View financial data".
 */
export class GooglePlayVerifier implements PlayVerifier {
  private token: { value: string; expires: number } | null = null;
  private readonly account: ServiceAccount;

  constructor(
    private readonly packageName: string,
    serviceAccountJson: string,
    private readonly timeoutMs = 15_000,
  ) {
    this.account = JSON.parse(serviceAccountJson) as ServiceAccount;
    if (!this.account.client_email || !this.account.private_key) throw new Error('Google Play service account JSON is incomplete');
  }

  static fromConfig(config: AppConfig): GooglePlayVerifier | null {
    const path = config.GOOGLE_PLAY_SERVICE_ACCOUNT_PATH;
    if (!path) return null;
    return new GooglePlayVerifier(config.GOOGLE_PLAY_PACKAGE, readFileSync(path, 'utf8'), config.PROVIDER_TIMEOUT_MS);
  }

  async subscription(purchaseToken: string): Promise<PlaySubscription> {
    const url =
      `https://androidpublisher.googleapis.com/androidpublisher/v3/applications/${encodeURIComponent(this.packageName)}` +
      `/purchases/subscriptionsv2/tokens/${encodeURIComponent(purchaseToken)}`;
    const res = await fetch(url, {
      headers: { authorization: `Bearer ${await this.accessToken()}` },
      signal: AbortSignal.timeout(this.timeoutMs),
    });
    if (res.status === 400 || res.status === 404 || res.status === 410) throw new PlayTokenInvalid();
    if (!res.ok) throw new Error(`Google Play API ${res.status}`);
    return (await res.json()) as PlaySubscription;
  }

  private async accessToken(): Promise<string> {
    const now = Math.floor(Date.now() / 1000);
    if (this.token && this.token.expires - 60 > now) return this.token.value;
    const tokenUri = this.account.token_uri ?? 'https://oauth2.googleapis.com/token';
    const b64 = (o: object) => Buffer.from(JSON.stringify(o)).toString('base64url');
    const unsigned = `${b64({ alg: 'RS256', typ: 'JWT' })}.${b64({
      iss: this.account.client_email,
      scope: 'https://www.googleapis.com/auth/androidpublisher',
      aud: tokenUri,
      iat: now,
      exp: now + 3600,
    })}`;
    const signature = createSign('RSA-SHA256').update(unsigned).sign(this.account.private_key).toString('base64url');
    const res = await fetch(tokenUri, {
      method: 'POST',
      headers: { 'content-type': 'application/x-www-form-urlencoded' },
      body: new URLSearchParams({ grant_type: 'urn:ietf:params:oauth:grant-type:jwt-bearer', assertion: `${unsigned}.${signature}` }),
      signal: AbortSignal.timeout(this.timeoutMs),
    });
    if (!res.ok) throw new Error(`Google OAuth ${res.status}`);
    const body = (await res.json()) as { access_token: string; expires_in: number };
    this.token = { value: body.access_token, expires: now + body.expires_in };
    return body.access_token;
  }
}

export class PlayTokenInvalid extends Error {}
