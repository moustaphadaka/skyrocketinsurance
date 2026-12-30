import { http, HttpResponse } from 'msw';
import { setupServer } from 'msw/node';
import { afterAll, afterEach, beforeAll, describe, expect, it } from 'vitest';
import {
  ApiProblemError,
  createPortalClient,
  type PortalPolicyDetail,
  type PortalPolicyPage,
  type PortalSession,
} from './index';

const BASE = 'http://api.test';
const server = setupServer();

beforeAll(() => server.listen({ onUnhandledFrame: 'error' }));
afterEach(() => server.resetHandlers());
afterAll(() => server.close());

interface Call {
  method: string;
  path: string;
  search: string;
  authorization: string | null;
  language: string | null;
  accept: string | null;
  key: string | null;
  body: unknown;
}

/** Enregistre chaque appel (méthode, chemin, en-têtes, corps) et répond par {@code reply}. */
function recording(calls: Call[], reply: (path: string) => Response) {
  return http.all(`${BASE}/*`, async ({ request }) => {
    const url = new URL(request.url);
    const text = request.method === 'GET' ? '' : await request.text();
    calls.push({
      method: request.method,
      path: url.pathname,
      search: url.search,
      authorization: request.headers.get('Authorization'),
      language: request.headers.get('Accept-Language'),
      accept: request.headers.get('Accept'),
      key: request.headers.get('Idempotency-Key'),
      body: text === '' ? undefined : JSON.parse(text),
    });
    return reply(url.pathname);
  });
}

const session: PortalSession = {
  accessToken: 'jeton-portail',
  tokenType: 'Bearer',
  expiresAt: '2027-01-11T10:30:00Z',
  deviceToken: 'appareil-123',
};

const detail: PortalPolicyDetail = {
  id: '0194e5f6-0000-7000-8000-0000000000a1',
  number: 'POL-2027-000001',
  product: 'Auto Particulier Guinée',
  plan: 'TIERS',
  status: 'IN_FORCE',
  holder: 'Fatoumata CAMARA',
  plate: 'RC-4521-AB',
  startsAt: '2027-01-15T00:00:00Z',
  term: 1,
  termStartsOn: '2027-01-15',
  endsOn: '2028-01-14',
  totalPremium: '162000',
  currency: 'GNF',
  attestation: { number: 'ATT-2027-000001', status: 'VALID', verificationUrl: 'https://api.test/verify/attestations/x?s=y' },
  documents: [
    {
      id: '0194e5f6-0000-7000-8000-0000000000c1',
      kind: 'POLICY_SCHEDULE',
      title: 'Conditions particulières',
      mediaType: 'application/pdf',
      size: 4,
      href: '/api/v1/portal/policies/0194e5f6-0000-7000-8000-0000000000a1/documents/0194e5f6-0000-7000-8000-0000000000c1',
    },
  ],
  invoices: [
    {
      number: 'QUI-2027-000001',
      kind: 'PREMIUM',
      instalment: 1,
      instalments: 1,
      dueDate: '2027-01-15',
      status: 'PAID',
      overdue: false,
      total: '162000',
      currency: 'GNF',
      paidAt: '2027-01-11T09:58:00Z',
    },
  ],
  payments: [{ reference: 'PAI-2027-000001', method: 'CASH', amount: '162000', currency: 'GNF', confirmedAt: '2027-01-11T09:58:00Z' }],
};

const page: PortalPolicyPage = {
  items: [
    {
      id: detail.id,
      number: detail.number,
      product: detail.product,
      status: 'IN_FORCE',
      holder: detail.holder,
      plate: 'RC-4521-AB',
      startsAt: detail.startsAt,
      endsOn: detail.endsOn,
      totalPremium: '162000',
      currency: 'GNF',
      attestation: { number: 'ATT-2027-000001', status: 'VALID' },
      _links: { self: { href: `/api/v1/portal/policies/${detail.id}` } },
    },
  ],
  nextCursor: null,
  _links: { self: { href: '/api/v1/portal/policies' } },
};

describe('createPortalClient', () => {
  it('appelle la connexion sans jeton, sous le code du locataire, sans clé d’idempotence', async () => {
    const calls: Call[] = [];
    server.use(
      recording(calls, (path) => {
        if (path.endsWith('/brand')) {
          return HttpResponse.json({ code: 'SKYROCKET', name: 'SkyRocket Insurance', primaryColor: '#0B5FFF' });
        }
        if (path.endsWith('/sign-in')) {
          return HttpResponse.json(
            { challengeId: 'defi-1', expiresAt: '2027-01-11T10:10:00Z', resendAt: '2027-01-11T10:01:00Z' },
            { status: 202 },
          );
        }
        return HttpResponse.json(session);
      }),
    );
    const client = createPortalClient({ baseUrl: BASE, tenant: 'SKYROCKET', getAccessToken: async () => 'ancien', locale: 'en' });

    const brand = await client.getBrand();
    const challenge = await client.startSignIn('621 00 00 00');
    const opened = await client.verifySignIn('defi-1', '123456', true);
    const reopened = await client.openDeviceSession('appareil-123');

    expect(brand.name).toBe('SkyRocket Insurance');
    expect(challenge.challengeId).toBe('defi-1');
    expect(opened.deviceToken).toBe('appareil-123');
    expect(reopened.accessToken).toBe('jeton-portail');
    expect(calls).toEqual([
      { method: 'GET', path: '/api/v1/portal/SKYROCKET/brand', search: '', authorization: null, language: 'en', accept: 'application/json', key: null, body: undefined },
      { method: 'POST', path: '/api/v1/portal/SKYROCKET/sign-in', search: '', authorization: null, language: 'en', accept: 'application/json', key: null, body: { phone: '621 00 00 00' } },
      { method: 'POST', path: '/api/v1/portal/SKYROCKET/sign-in/defi-1/verify', search: '', authorization: null, language: 'en', accept: 'application/json', key: null, body: { code: '123456', trustDevice: true } },
      { method: 'POST', path: '/api/v1/portal/SKYROCKET/sessions/device', search: '', authorization: null, language: 'en', accept: 'application/json', key: null, body: { deviceToken: 'appareil-123' } },
    ]);
  });

  it('présente le jeton du portail aux lectures du client et à la déconnexion', async () => {
    const calls: Call[] = [];
    server.use(
      recording(calls, (path) => {
        if (path === '/api/v1/portal/sign-out') {
          return new HttpResponse(null, { status: 204 });
        }
        if (path === '/api/v1/portal/me') {
          return HttpResponse.json({ tenant: 'SKYROCKET', phone: '+224•••••••34', parties: [] });
        }
        if (path === '/api/v1/portal/policies') {
          return HttpResponse.json(page);
        }
        return HttpResponse.json(detail);
      }),
    );
    const client = createPortalClient({ baseUrl: BASE, tenant: 'SKYROCKET', getAccessToken: async () => 'jeton-portail' });

    const me = await client.getMe();
    const policies = await client.listPolicies({ limit: 20, cursor: 'c1' });
    const policy = await client.getPolicy(detail.id);
    await client.signOut('appareil-123');
    await client.signOut();

    expect(me.phone).toBe('+224•••••••34');
    expect(policies.items[0]?.attestation?.status).toBe('VALID');
    expect(policy.payments[0]?.method).toBe('CASH');
    expect(calls.map(({ method, path, search, authorization, language, body }) => ({ method, path, search, authorization, language, body }))).toEqual([
      { method: 'GET', path: '/api/v1/portal/me', search: '', authorization: 'Bearer jeton-portail', language: 'fr', body: undefined },
      { method: 'GET', path: '/api/v1/portal/policies', search: '?limit=20&cursor=c1', authorization: 'Bearer jeton-portail', language: 'fr', body: undefined },
      { method: 'GET', path: `/api/v1/portal/policies/${detail.id}`, search: '', authorization: 'Bearer jeton-portail', language: 'fr', body: undefined },
      { method: 'POST', path: '/api/v1/portal/sign-out', search: '', authorization: 'Bearer jeton-portail', language: 'fr', body: { deviceToken: 'appareil-123' } },
      { method: 'POST', path: '/api/v1/portal/sign-out', search: '', authorization: 'Bearer jeton-portail', language: 'fr', body: undefined },
    ]);
  });

  it('télécharge un document par son lien, en Blob PDF, avec le jeton', async () => {
    const calls: Call[] = [];
    server.use(
      recording(calls, () => new HttpResponse(new Uint8Array([37, 80, 68, 70]), { headers: { 'Content-Type': 'application/pdf' } })),
    );
    const client = createPortalClient({ baseUrl: `${BASE}/`, tenant: 'SKYROCKET', getAccessToken: async () => 'jeton-portail' });

    const pdf = await client.downloadDocument(detail.documents[0]!.href);

    expect(pdf).toBeInstanceOf(Blob);
    expect(Array.from(new Uint8Array(await pdf.arrayBuffer()))).toEqual([37, 80, 68, 70]);
    expect(calls[0]).toMatchObject({ method: 'GET', path: detail.documents[0]!.href, authorization: 'Bearer jeton-portail', accept: 'application/pdf' });
  });

  it('relaie le problème 429 avec le délai d’attente et le problème 400', async () => {
    server.use(
      http.post(`${BASE}/api/v1/portal/SKYROCKET/sign-in`, () =>
        HttpResponse.json(
          {
            type: 'https://api.skyrocket.example/problems/too-many-requests',
            title: 'Trop de demandes',
            status: 429,
            code: 'TOO_MANY_REQUESTS',
            retryable: true,
            retryAfterSeconds: 42,
          },
          { status: 429, headers: { 'Content-Type': 'application/problem+json', 'Retry-After': '42' } },
        ),
      ),
      http.post(`${BASE}/api/v1/portal/SKYROCKET/sign-in/defi-1/verify`, () =>
        HttpResponse.json(
          {
            type: 'https://api.skyrocket.example/problems/invalid-sign-in-code',
            title: 'Code de connexion invalide',
            status: 400,
            code: 'INVALID_SIGN_IN_CODE',
            retryable: false,
          },
          { status: 400, headers: { 'Content-Type': 'application/problem+json' } },
        ),
      ),
    );
    const client = createPortalClient({ baseUrl: BASE, tenant: 'SKYROCKET', getAccessToken: async () => undefined });

    const limited = await client.startSignIn('621000000').catch((error: unknown) => error);
    const wrong = await client.verifySignIn('defi-1', '000000', false).catch((error: unknown) => error);

    expect(limited).toBeInstanceOf(ApiProblemError);
    expect((limited as ApiProblemError).status).toBe(429);
    expect((limited as ApiProblemError).retryAfterSeconds).toBe(42);
    expect((wrong as ApiProblemError).problem.code).toBe('INVALID_SIGN_IN_CODE');
    expect((wrong as ApiProblemError).retryAfterSeconds).toBeUndefined();
  });

  it('lit le délai dans Retry-After quand le corps n’est pas un problème', async () => {
    server.use(
      http.post(`${BASE}/api/v1/portal/SKYROCKET/sign-in`, () =>
        new HttpResponse('trop', { status: 429, statusText: 'Too Many Requests', headers: { 'Retry-After': '30' } }),
      ),
    );
    const client = createPortalClient({ baseUrl: BASE, tenant: 'SKYROCKET', getAccessToken: async () => undefined });

    const limited = (await client.startSignIn('621000000').catch((error: unknown) => error)) as ApiProblemError;

    expect(limited.problem.code).toBe('UNEXPECTED_RESPONSE');
    expect(limited.retryAfterSeconds).toBe(30);
  });

  it('refuse un code de locataire mal formé avant tout appel', () => {
    expect(() => createPortalClient({ baseUrl: BASE, tenant: '../admin', getAccessToken: async () => undefined })).toThrow(
      /locataire/,
    );
  });
});
