import type { CompanyDto, CompanyInviteDto, MeDto, RouteDto } from '@derepart/shared';
import type { JWSTransactionDecodedPayload } from '@apple/app-store-server-library';
import type { FastifyInstance } from 'fastify';
import { eq } from 'drizzle-orm';
import { afterAll, beforeAll, describe, expect, it } from 'vitest';
import { buildApp } from '../app';
import { companyPlans } from '../db/schema';
import { AppError } from '../lib/errors';
import { PlayTokenInvalid, type PlaySubscription } from '../modules/googlePlay';
import { dayInZone } from '../modules/routes/timeWindows';
import { testDeps } from './fakes';

const DAY = 86_400_000;
const start = { label: 'Almacén', lat: 36.62226, lng: -4.49986 };

describe('Rutea Empresas plans', () => {
  let deps: Awaited<ReturnType<typeof testDeps>>;
  let app: FastifyInstance;
  let ip = 0;
  const apple: Record<string, JWSTransactionDecodedPayload> = {};
  const google: Record<string, PlaySubscription> = {};

  const client = async (name: string) => {
    const headers = { 'x-derepart-client': 'native' };
    const payload = { name, email: `${name.toLowerCase()}@example.com`, password: 'segredo-123' };
    const reg = await app.inject({ method: 'POST', url: '/api/auth/register', headers, payload, remoteAddress: `10.1.0.${++ip}` });
    const auth = { ...headers, authorization: `Bearer ${reg.json().token}` };
    const call = async <T>(method: 'GET' | 'POST' | 'PATCH' | 'DELETE', url: string, body?: object) => {
      const r = await app.inject({ method, url, payload: body, headers: auth });
      return { status: r.statusCode, body: (r.body ? r.json() : null) as T };
    };
    return Object.assign(call, { id: (reg.json() as MeDto).user.id });
  };
  type Client = Awaited<ReturnType<typeof client>>;

  const found = <T>(from: Record<string, T>, key: string, err: Error): T => {
    if (!from[key]) throw err;
    return from[key];
  };
  /** One purchase as Apple signs it; the "signature" is its key in `apple`. */
  let n = 0;
  const signed = (who: Client, extra: JWSTransactionDecodedPayload = {}) => {
    const key = `signed-transaction-${++n}`;
    const now = Date.now();
    apple[key] = { productId: 'app.rutea.ios.company5.monthly', originalTransactionId: '100', appAccountToken: who.id, purchaseDate: now, signedDate: now, expiresDate: now + 14 * DAY, ...extra };
    return key;
  };
  const send = (who: Client, key: string) => who('POST', '/api/billing/appstore', { signedTransaction: key });
  const notify = (key: string) => app.inject({ method: 'POST', url: '/api/billing/appstore/notifications', payload: { signedPayload: key } });
  const company = async (who: Client) => (await who<CompanyDto[]>('GET', '/api/companies')).body[0];
  const newRoute = (who: Client, id: string) => who<RouteDto & { error?: { code: string } }>('POST', `/api/companies/${id}/routes`, { start, scheduledOn: dayInZone(new Date()) });
  const join = async (owner: Client, id: string, who: Client) => {
    const invite = await owner<CompanyInviteDto>('POST', `/api/companies/${id}/invites`, { role: 'driver' });
    return invite.status === 201 ? who('POST', '/api/companies/join', { code: invite.body.code }) : invite;
  };

  beforeAll(async () => {
    const fail = new AppError('FORBIDDEN');
    deps = await testDeps({ env: { FLEET_ENABLED: 'true' } });
    app = await buildApp({
      ...deps,
      appleVerifier: { verify: async (k) => found(apple, k, fail), notification: async (k) => found(apple, k, fail) },
      playVerifier: { subscription: async (k) => found(google, k, new PlayTokenInvalid()) },
    });
  });
  afterAll(async () => {
    await app.close();
    await deps.close();
  });

  it('asks for a plan before anyone is invited or any route is planned', async () => {
    const owner = await client('Rosa');
    const c = (await owner<CompanyDto>('POST', '/api/companies', { name: 'Norte' })).body;
    expect(c.plan).toEqual({ active: false, maxDrivers: 0, drivers: 0, until: null, store: null });
    expect(await newRoute(owner, c.id)).toMatchObject({ status: 402, body: { error: { code: 'COMPANY_PLAN_REQUIRED' } } });
    expect((await owner('POST', `/api/companies/${c.id}/invites`, { role: 'dispatcher' })).status).toBe(402);

    const other = await client('Pepe');
    expect((await send(owner, signed(other))).status).toBe(403); // someone else's purchase
    expect((await send(owner, signed(owner, { appAccountToken: undefined }))).status).toBe(403);
    expect((await send(owner, 'forged-transaction-key')).status).toBe(403);
    expect((await company(owner)).plan?.active).toBe(false);

    expect((await send(owner, signed(owner))).status).toBe(200);
    expect((await company(owner)).plan).toMatchObject({ active: true, maxDrivers: 5, drivers: 0 });
    expect((await newRoute(owner, c.id)).status).toBe(201);
    expect((await owner<MeDto>('GET', '/api/me')).status).toBe(200);
  });

  it('counts the drivers of the owner, also when two arrive at once', async () => {
    const owner = await client('Nuria');
    await send(owner, signed(owner));
    const one = (await owner<CompanyDto>('POST', '/api/companies', { name: 'Uno' })).body;
    const two = (await owner<CompanyDto>('POST', '/api/companies', { name: 'Dos' })).body;
    const drivers: Client[] = [];
    for (let i = 0; i < 7; i++) drivers.push(await client(`Driver${i}`));
    for (const d of drivers.slice(0, 4)) expect((await join(owner, one.id, d)).status).toBe(200);
    expect((await join(owner, two.id, drivers[0])).status).toBe(200); // the same person in both: one place
    expect((await company(owner)).plan).toMatchObject({ maxDrivers: 5, drivers: 4 });
    expect((await company(drivers[0])).plan).toBeNull();

    const codes = await Promise.all([1, 2].map(() => owner<CompanyInviteDto>('POST', `/api/companies/${two.id}/invites`, { role: 'driver' })));
    const both = await Promise.all(codes.map((c, i) => drivers[4 + i]('POST', '/api/companies/join', { code: c.body.code })));
    expect(both.map((r) => r.status).sort()).toEqual([200, 402]);
    const late = both[0].status === 402 ? 0 : 1;
    expect((await owner('POST', `/api/companies/${one.id}/invites`, { role: 'driver' })).status).toBe(402);
    expect((await owner('POST', `/api/companies/${one.id}/invites`, { role: 'dispatcher' })).status).toBe(201); // managers don't count

    // the bigger plan: the same code works, because being left out didn't spend it
    await send(owner, signed(owner, { productId: 'app.rutea.ios.company15.monthly' }));
    expect((await drivers[4 + late]('POST', '/api/companies/join', { code: codes[late].body.code })).status).toBe(200);

    // back to the small one with 6 drivers: nothing is lost, but no new work until it fits
    await send(owner, signed(owner, { purchaseDate: Date.now() + 1000 }));
    expect(await newRoute(owner, one.id)).toMatchObject({ status: 402, body: { error: { code: 'COMPANY_PLAN_FULL' } } });
    await owner('DELETE', `/api/companies/${one.id}/members/${drivers[1].id}`);
    expect((await newRoute(owner, one.id)).status).toBe(201);
  });

  it('follows renewals and refunds that Apple announces, in any order', async () => {
    const owner = await client('Iker');
    const c = (await owner<CompanyDto>('POST', '/api/companies', { name: 'Este' })).body;
    const now = Date.now();
    const first = signed(owner, { purchaseDate: now - 20 * DAY, signedDate: now - 20 * DAY, expiresDate: now - 6 * DAY });
    await send(owner, first);
    expect((await company(owner)).plan?.active).toBe(false); // the trial is over

    const renewal = signed(owner, { purchaseDate: now - 6 * DAY, signedDate: now - 6 * DAY, expiresDate: now + 24 * DAY });
    expect((await notify(renewal)).statusCode).toBe(200);
    expect((await company(owner)).plan?.active).toBe(true);
    await notify(first);
    expect((await company(owner)).plan?.active).toBe(true);

    await notify(signed(owner, { purchaseDate: now - 6 * DAY, signedDate: now, expiresDate: now + 24 * DAY, revocationDate: now - 1000 }));
    expect((await company(owner)).plan?.active).toBe(false);
    await send(owner, renewal); // signed before the refund
    expect((await company(owner)).plan?.active).toBe(false);
    expect((await newRoute(owner, c.id)).status).toBe(402);

    expect((await notify('forged-notification-key')).statusCode).toBe(403);
    expect((await notify(signed({ id: crypto.randomUUID() } as Client))).statusCode).toBe(200); // an account already deleted
  });

  it('takes a Google Play plan and asks again when its time is over', async () => {
    const owner = await client('Olga');
    const c = (await owner<CompanyDto>('POST', '/api/companies', { name: 'Oeste' })).body;
    const sub = (expires: number, state = 'ACTIVE', account: string | undefined = owner.id): PlaySubscription => ({
      subscriptionState: `SUBSCRIPTION_STATE_${state}`,
      lineItems: [{ productId: 'rutea_company15', expiryTime: new Date(expires).toISOString() }],
      externalAccountIdentifiers: account ? { obfuscatedExternalAccountId: account } : {},
    });
    const buy = (purchaseToken: string, productId = 'rutea_company15') => owner('POST', '/api/billing/play', { productId, purchaseToken });
    google['token-of-other'] = sub(Date.now() + DAY, 'ACTIVE', 'someone-else');
    google['token-nobody-1'] = { ...sub(Date.now() + DAY), externalAccountIdentifiers: {} };
    expect((await buy('token-of-other')).status).toBe(403);
    expect((await buy('token-nobody-1')).status).toBe(403);
    google['token-olga-001'] = sub(Date.now() + DAY);
    expect((await buy('token-olga-001', 'rutea_company5')).body).toEqual({ ok: false }); // not what was bought
    expect((await company(owner)).plan?.active).toBe(false);
    expect((await buy('token-olga-001')).body).toEqual({ ok: true });
    expect((await company(owner)).plan).toMatchObject({ active: true, maxDrivers: 15, store: 'google' });

    const lapse = () => deps.db.update(companyPlans).set({ until: new Date(Date.now() - 1000), checkedAt: new Date(Date.now() - DAY) }).where(eq(companyPlans.userId, owner.id));
    await lapse();
    google['token-olga-001'] = sub(Date.now() + 30 * DAY); // renewed, and the app was never opened
    expect((await newRoute(owner, c.id)).status).toBe(201);
    await lapse();
    google['token-olga-001'] = sub(Date.now() - 1000, 'EXPIRED');
    expect((await newRoute(owner, c.id)).status).toBe(402);
  });
});
