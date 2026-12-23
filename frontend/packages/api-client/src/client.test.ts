import { http, HttpResponse } from 'msw';
import { setupServer } from 'msw/node';
import { afterAll, afterEach, beforeAll, describe, expect, it } from 'vitest';
import {
  ApiProblemError,
  createApiClient,
  type CatalogProductPage,
  type JurisdictionPack,
  type Problem,
  type ReferentialItemPage,
  type ReferentialPage,
  type ReferentialScope,
  type RegressionReport,
  type ScheduleInstalment,
  type SimulationResult,
  type TestResults,
  XLSX_MEDIA_TYPE,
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
      termMonths: 12,
      schedule: [
        {
          number: 1,
          dueDate: '2026-12-19',
          netPremium: { amount: '120000', currency: 'GNF' },
          policyFee: { amount: '5000', currency: 'GNF' },
          taxes: { amount: '12500', currency: 'GNF' },
          rounding: { amount: '0', currency: 'GNF' },
          amount: { amount: '137500', currency: 'GNF' },
        },
      ],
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
    const instalment: ScheduleInstalment | undefined = simulated.schedule[0];
    expect(simulated.termMonths).toBe(12);
    expect(instalment?.dueDate).toBe('2026-12-19');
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

  it('exporte une table de décision en classeur Excel', async () => {
    let request: Request | undefined;
    server.use(
      http.get(`${BASE}/api/v1/product-studio/products/AUTO-PART-GN/versions/0.1/pricing/tables/RC_BASE`, (info) => {
        request = info.request;
        return new HttpResponse(new Uint8Array([80, 75, 3, 4]), { headers: { 'Content-Type': XLSX_MEDIA_TYPE } });
      }),
    );
    const client = createApiClient({ baseUrl: BASE, getAccessToken: async () => 'jeton', locale: 'en' });

    const workbook = await client.exportDecisionTable('AUTO-PART-GN', '0.1', 'RC_BASE');

    expect(request?.headers.get('accept')).toBe(XLSX_MEDIA_TYPE);
    expect(request?.headers.get('accept-language')).toBe('en');
    expect(workbook.size).toBe(4);
    expect(Array.from(new Uint8Array(await workbook.arrayBuffer()))).toEqual([80, 75, 3, 4]);
  });

  it('importe un classeur Excel avec If-Match et renvoie la version et son ETag', async () => {
    let request: Request | undefined;
    let body: number[] = [];
    server.use(
      http.put(`${BASE}/api/v1/product-studio/products/AUTO-TEST-GN/versions/1.0/pricing/tables/RC_BASE`, async (info) => {
        request = info.request;
        body = Array.from(new Uint8Array(await info.request.arrayBuffer()));
        return HttpResponse.json(studioVersion(), { headers: { ETag: '"8"' } });
      }),
    );
    const client = createApiClient({ baseUrl: BASE, getAccessToken: async () => 'jeton', locale: 'fr' });

    const { version, etag } = await client.importDecisionTable(
      'AUTO-TEST-GN',
      '1.0',
      'RC_BASE',
      new Blob([new Uint8Array([80, 75, 5, 6])]),
      '"7"',
    );

    expect(request?.method).toBe('PUT');
    expect(request?.headers.get('content-type')).toBe(XLSX_MEDIA_TYPE);
    expect(request?.headers.get('if-match')).toBe('"7"');
    expect(request?.headers.get('accept')).toBe('application/json');
    expect(body).toEqual([80, 75, 5, 6]);
    expect(version.code).toBe('AUTO-TEST-GN');
    expect(etag).toBe('"8"');
  });

  it('rend les erreurs de cellules d’un classeur refusé', async () => {
    const refused: Problem = {
      type: 'https://api.skyrocket.example/problems/validation-failed',
      title: 'Requête invalide',
      status: 400,
      code: 'VALIDATION_FAILED',
      retryable: false,
      errors: [{ pointer: '/workbook/0/B3', code: 'REQUIRED', message: 'Feuille « RC_BASE », cellule B3 : cellule vide.' }],
    };
    server.use(
      http.put(`${BASE}/api/v1/product-studio/products/AUTO-TEST-GN/versions/1.0/pricing/tables/RC_BASE`, () =>
        HttpResponse.json(refused, { status: 400, headers: { 'Content-Type': 'application/problem+json' } }),
      ),
    );
    const client = createApiClient({ baseUrl: BASE, getAccessToken: async () => 'jeton', locale: 'fr' });

    const error = await client
      .importDecisionTable('AUTO-TEST-GN', '1.0', 'RC_BASE', new Blob(['x']), '"1"')
      .catch((caught: unknown) => caught);

    expect(error).toBeInstanceOf(ApiProblemError);
    expect((error as ApiProblemError).problem.errors?.[0]?.pointer).toBe('/workbook/0/B3');
  });

  it('compare deux versions d’un produit', async () => {
    const report: RegressionReport = {
      version: '0.2',
      against: '0.1',
      date: '2026-12-19',
      summary: { cases: 0, unchanged: 0, increased: 0, decreased: 0, changed: 0, notComparable: 0 },
      cases: [],
      findings: [],
    };
    let url: URL | undefined;
    server.use(
      http.get(`${BASE}/api/v1/product-studio/products/AUTO-PART-GN/versions/0.2/regression`, ({ request }) => {
        url = new URL(request.url);
        return HttpResponse.json(report);
      }),
    );
    const client = createApiClient({ baseUrl: BASE, getAccessToken: async () => 'jeton', locale: 'fr' });

    expect((await client.compareProductVersions('AUTO-PART-GN', '0.2', '0.1')).against).toBe('0.1');
    expect(url?.searchParams.get('against')).toBe('0.1');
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
  it('liste les référentiels et leurs éléments filtrés, sans jeton', async () => {
    const lists: ReferentialPage = {
      items: [
        {
          code: 'ADMIN_DIVISION',
          label: 'Découpage administratif',
          labels: { fr: 'Découpage administratif', en: 'Administrative divisions' },
          description: null,
          parentList: 'ADMIN_DIVISION',
          hierarchical: true,
          attributes: [],
          scopes: [{ jurisdiction: 'GN', status: 'TO_VALIDATE', source: null, revision: 1, itemCount: 46 }],
          _links: { self: { href: '/api/v1/referentials/ADMIN_DIVISION' } },
        },
      ],
      nextCursor: null,
      _links: { self: { href: '/api/v1/referentials' } },
    };
    const items: ReferentialItemPage = {
      items: [
        {
          code: 'C-KALOUM',
          parent: 'R-CONAKRY',
          label: 'Kaloum',
          labels: { fr: 'Kaloum', en: 'Kaloum' },
          attributes: { level: 'COMMUNE' },
          validFrom: null,
          validTo: null,
        },
      ],
      nextCursor: null,
      _links: { self: { href: '/api/v1/referentials/ADMIN_DIVISION/items' } },
    };
    const urls: string[] = [];
    let authorization: string | null = 'absent';
    server.use(
      http.get(`${BASE}/api/v1/referentials`, ({ request }) => {
        urls.push(request.url);
        authorization = request.headers.get('authorization');
        return HttpResponse.json(lists);
      }),
      http.get(`${BASE}/api/v1/referentials/ADMIN_DIVISION`, ({ request }) => {
        urls.push(request.url);
        return HttpResponse.json(lists.items[0]);
      }),
      http.get(`${BASE}/api/v1/referentials/ADMIN_DIVISION/items`, ({ request }) => {
        urls.push(request.url);
        return HttpResponse.json(items);
      }),
    );
    const client = createApiClient({ baseUrl: BASE, getAccessToken: async () => undefined, locale: 'fr' });

    expect((await client.listReferentials()).items[0]?.scopes[0]?.itemCount).toBe(46);
    expect((await client.getReferential('ADMIN_DIVISION')).hierarchical).toBe(true);
    expect(
      (await client.listReferentialItems('ADMIN_DIVISION', { jurisdiction: 'GN', parent: 'R-CONAKRY', q: 'kal', limit: 50 }))
        .items[0]?.label,
    ).toBe('Kaloum');
    await client.listReferentialItems('ADMIN_DIVISION', { jurisdiction: '*', roots: true, cursor: 'QQ' });

    expect(authorization).toBeNull();
    expect(urls).toEqual([
      `${BASE}/api/v1/referentials`,
      `${BASE}/api/v1/referentials/ADMIN_DIVISION`,
      `${BASE}/api/v1/referentials/ADMIN_DIVISION/items?jurisdiction=GN&parent=R-CONAKRY&q=kal&limit=50`,
      `${BASE}/api/v1/referentials/ADMIN_DIVISION/items?jurisdiction=*&roots=true&cursor=QQ`,
    ]);
  });

  it('exporte et importe le classeur d’un référentiel avec la révision en If-Match', async () => {
    let exported: Request | undefined;
    let imported: Request | undefined;
    let body: number[] = [];
    const scope: ReferentialScope = { jurisdiction: 'GN', status: 'TO_VALIDATE', source: null, revision: 2, itemCount: 46 };
    server.use(
      http.get(`${BASE}/api/v1/referentials/ADMIN_DIVISION/workbook`, ({ request }) => {
        exported = request;
        return new HttpResponse(new Uint8Array([80, 75, 3, 4]), {
          headers: { 'Content-Type': XLSX_MEDIA_TYPE, ETag: '"1"' },
        });
      }),
      http.put(`${BASE}/api/v1/referentials/ADMIN_DIVISION/workbook`, async ({ request }) => {
        imported = request;
        body = Array.from(new Uint8Array(await request.arrayBuffer()));
        return HttpResponse.json(scope, { headers: { ETag: '"2"' } });
      }),
    );
    const client = createApiClient({ baseUrl: BASE, getAccessToken: async () => 'jeton', locale: 'en' });

    const workbook = await client.exportReferential('ADMIN_DIVISION', 'GN');
    const result = await client.importReferential('ADMIN_DIVISION', 'GN', new Blob([new Uint8Array([80, 75, 5, 6])]), 1);

    expect(exported?.url).toBe(`${BASE}/api/v1/referentials/ADMIN_DIVISION/workbook?jurisdiction=GN`);
    expect(exported?.headers.get('accept')).toBe(XLSX_MEDIA_TYPE);
    expect(exported?.headers.get('accept-language')).toBe('en');
    expect(workbook.size).toBe(4);
    expect(imported?.url).toBe(`${BASE}/api/v1/referentials/ADMIN_DIVISION/workbook?jurisdiction=GN`);
    expect(imported?.method).toBe('PUT');
    expect(imported?.headers.get('content-type')).toBe(XLSX_MEDIA_TYPE);
    expect(imported?.headers.get('if-match')).toBe('"1"');
    expect(imported?.headers.get('authorization')).toBe('Bearer jeton');
    expect(body).toEqual([80, 75, 5, 6]);
    expect(result.revision).toBe(2);
  });
});
