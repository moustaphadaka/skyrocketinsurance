import { http, HttpResponse } from 'msw';
import { setupServer } from 'msw/node';
import { afterAll, afterEach, beforeAll, describe, expect, it } from 'vitest';
import {
  ApiProblemError,
  createApiClient,
  type CatalogProductPage,
  type JurisdictionPack,
  type Problem,
  type SimulationResult,
  type TestResults,
} from './index';
import { studioVersion } from './testing';

const BASE = 'http://api.test';
const server = setupServer();

beforeAll(() => server.listen({ onUnhandledFrame: 'error' }));
afterEach(() => server.resetHandlers());
afterAll(() => server.close());

const page: CatalogProductPage = {
  items: [
    {
      code: 'AUTO-PART-GN',
      name: 'Private Car Guinea',
      lineOfBusiness: 'AUTOMOBILE',
      jurisdiction: 'GN',
      currentVersion: { number: '0.1', status: 'PUBLISHED', commercialStart: '2027-09-01' },
      _links: { version: { href: '/api/v1/catalog/products/AUTO-PART-GN/versions/0.1' } },
    },
  ],
  nextCursor: null,
  _links: { self: { href: '/api/v1/catalog/products' } },
};

const tenantMissing: Problem = {
  type: 'https://api.skyrocket.example/problems/tenant-context-missing',
  title: 'Locataire inconnu',
  status: 403,
  code: 'TENANT_CONTEXT_MISSING',
  retryable: false,
};

describe('createApiClient', () => {
  it('envoie le jeton d’accès, la langue et les paramètres de pagination', async () => {
    let request: Request | undefined;
    server.use(
      http.get(`${BASE}/api/v1/catalog/products`, (info) => {
        request = info.request;
        return HttpResponse.json(page);
      }),
    );
    const client = createApiClient({ baseUrl: BASE, getAccessToken: async () => 'jeton-123', locale: 'en' });

    const result = await client.listCatalogProducts({ limit: 10, cursor: 'QVVUTw' });

    expect(result.items[0]?.code).toBe('AUTO-PART-GN');
    expect(request?.headers.get('authorization')).toBe('Bearer jeton-123');
    expect(request?.headers.get('accept-language')).toBe('en');
    const url = new URL(request?.url ?? '');
    expect(url.searchParams.get('limit')).toBe('10');
    expect(url.searchParams.get('cursor')).toBe('QVVUTw');
  });

  it('n’envoie pas d’en-tête Authorization sans jeton', async () => {
    let authorization: string | null = 'non lu';
    server.use(
      http.get(`${BASE}/api/v1/glossary`, ({ request }) => {
        authorization = request.headers.get('authorization');
        return HttpResponse.json({ items: [], nextCursor: null, _links: { self: { href: '/api/v1/glossary' } } });
      }),
    );
    const client = createApiClient({ baseUrl: BASE, getAccessToken: async () => undefined, locale: 'fr' });

    await client.listGlossaryTerms();

    expect(authorization).toBeNull();
  });

  it('encode le code et la version dans le chemin', async () => {
    let path = '';
    server.use(
      http.get(`${BASE}/api/v1/catalog/products/:code/versions/:version`, ({ request }) => {
        path = new URL(request.url).pathname;
        return HttpResponse.json({});
      }),
    );
    const client = createApiClient({ baseUrl: BASE, getAccessToken: async () => 't', locale: 'fr' });

    await client.getCatalogProductVersion('AUTO PART', '0.1');

    expect(path).toBe('/api/v1/catalog/products/AUTO%20PART/versions/0.1');
  });

  it('garde le chemin de la racine de l’API (passerelle sous un préfixe)', async () => {
    let path = '';
    server.use(
      http.get(`${BASE}/passerelle/api/v1/catalog/products`, ({ request }) => {
        path = new URL(request.url).pathname;
        return HttpResponse.json(page);
      }),
    );
    for (const baseUrl of [`${BASE}/passerelle`, `${BASE}/passerelle/`]) {
      const client = createApiClient({ baseUrl, getAccessToken: async () => 't', locale: 'fr' });

      await client.listCatalogProducts();

      expect(path).toBe('/passerelle/api/v1/catalog/products');
    }
  });

  it('transforme une réponse Problem Details en ApiProblemError', async () => {
    server.use(
      http.get(`${BASE}/api/v1/catalog/products`, () =>
        HttpResponse.json(tenantMissing, { status: 403, headers: { 'Content-Type': 'application/problem+json' } }),
      ),
    );
    const client = createApiClient({ baseUrl: BASE, getAccessToken: async () => 't', locale: 'fr' });

    const error = await client.listCatalogProducts().catch((e: unknown) => e);

    expect(error).toBeInstanceOf(ApiProblemError);
    expect((error as ApiProblemError).status).toBe(403);
    expect((error as ApiProblemError).problem.code).toBe('TENANT_CONTEXT_MISSING');
    expect((error as ApiProblemError).message).toBe('Locataire inconnu');
  });

  it('transforme une erreur sans Problem Details en problème générique', async () => {
    server.use(
      http.get(`${BASE}/api/v1/catalog/products`, () =>
        new HttpResponse('<html>Bad Gateway</html>', { status: 502, headers: { 'Content-Type': 'text/html' } }),
      ),
    );
    const client = createApiClient({ baseUrl: BASE, getAccessToken: async () => 't', locale: 'fr' });

    const error = await client.listCatalogProducts().catch((e: unknown) => e);

    expect(error).toBeInstanceOf(ApiProblemError);
    expect((error as ApiProblemError).problem).toMatchObject({ status: 502, code: 'UNEXPECTED_RESPONSE', retryable: true });
  });

  it('renvoie la version de l’atelier et son ETag', async () => {
    server.use(
      http.get(`${BASE}/api/v1/product-studio/products/AUTO-TEST-GN/versions/1.0`, () =>
        HttpResponse.json(studioVersion(), { headers: { ETag: '"7"' } }),
      ),
    );
    const client = createApiClient({ baseUrl: BASE, getAccessToken: async () => 'jeton', locale: 'fr' });

    const { version, etag } = await client.getProductVersion('AUTO-TEST-GN', '1.0');

    expect(version.code).toBe('AUTO-TEST-GN');
    expect(etag).toBe('"7"');
  });

  it('filtre la liste de l’atelier par statuts répétés', async () => {
    let url: URL | undefined;
    server.use(
      http.get(`${BASE}/api/v1/product-studio/versions`, ({ request }) => {
        url = new URL(request.url);
        return HttpResponse.json({ items: [], nextCursor: null, _links: { self: { href: '/' } }, _templates: {} });
      }),
    );
    const client = createApiClient({ baseUrl: BASE, getAccessToken: async () => 'jeton', locale: 'fr' });

    await client.listProductVersions({ status: ['DRAFT', 'SUBMITTED'], limit: 20 });

    expect(url?.searchParams.getAll('status')).toEqual(['DRAFT', 'SUBMITTED']);
    expect(url?.searchParams.get('limit')).toBe('20');
  });

  it('simule une prime avec une clé d’idempotence et le corps de la demande', async () => {
    let request: Request | undefined;
    let body: unknown;
    const result: SimulationResult = {
      currency: 'GNF',
      plan: 'TIERS',
      coverages: [{ coverage: 'RC', premium: { amount: '120000', currency: 'GNF' }, trace: [] }],
      total: { amount: '120000', currency: 'GNF' },
    };
    server.use(
      http.post(`${BASE}/api/v1/product-studio/products/AUTO-PART-GN/versions/0.1/simulations`, async (info) => {
        request = info.request;
        body = await info.request.json();
        return HttpResponse.json(result);
      }),
    );
    const client = createApiClient({ baseUrl: BASE, getAccessToken: async () => 'jeton', locale: 'fr' });

    const simulated = await client.simulateProductVersionPremium(
      'AUTO-PART-GN',
      '0.1',
      { plan: 'TIERS', options: [], inputs: { puissanceFiscale: 7, antivol: false } },
      { idempotencyKey: 'cle-1' },
    );

    expect(simulated.total.amount).toBe('120000');
    expect(request?.headers.get('idempotency-key')).toBe('cle-1');
    expect(request?.headers.get('content-type')).toBe('application/json');
    expect(body).toEqual({ plan: 'TIERS', options: [], inputs: { puissanceFiscale: 7, antivol: false } });
  });

  it('lit les résultats des jeux de tests', async () => {
    const results: TestResults = { status: 'PASSED', outcomes: [], findings: [], uncovered: [] };
    server.use(
      http.get(`${BASE}/api/v1/product-studio/products/AUTO-PART-GN/versions/0.1/test-results`, () =>
        HttpResponse.json(results),
      ),
    );
    const client = createApiClient({ baseUrl: BASE, getAccessToken: async () => 'jeton', locale: 'fr' });

    expect((await client.getProductVersionTestResults('AUTO-PART-GN', '0.1')).status).toBe('PASSED');
  });

  it('lit le pack juridictionnel en vigueur à une date', async () => {
    const pack: JurisdictionPack = {
      jurisdiction: 'GN',
      version: '2999.1',
      effectiveFrom: '2999-01-01',
      label: { fr: 'Pack Guinée' },
      legalRegime: 'GN_CODE_ASSURANCES_2016',
      currency: 'GNF',
      languages: ['fr', 'en'],
      taxCategories: [],
      taxes: [],
      policyFees: [],
      motorLiabilityMinimums: [],
      _links: { self: { href: '/api/v1/jurisdiction-packs/GN?date=2999-06-01' } },
    };
    let url = '';
    server.use(
      http.get(`${BASE}/api/v1/jurisdiction-packs/GN`, ({ request }) => {
        url = request.url;
        return HttpResponse.json(pack);
      }),
    );
    const client = createApiClient({ baseUrl: BASE, getAccessToken: async () => 'jeton', locale: 'fr' });

    expect((await client.getJurisdictionPack('GN', '2999-06-01')).version).toBe('2999.1');
    expect(url).toBe(`${BASE}/api/v1/jurisdiction-packs/GN?date=2999-06-01`);
    await client.getJurisdictionPack('GN');
    expect(url).toBe(`${BASE}/api/v1/jurisdiction-packs/GN`);
  });
});
