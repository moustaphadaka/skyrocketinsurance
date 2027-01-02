import { http, HttpResponse } from 'msw';
import { setupServer } from 'msw/node';
import { afterAll, afterEach, beforeAll, describe, expect, it } from 'vitest';
import {
  ApiProblemError,
  createApiClient,
  type AdminCodeInput,
  type AdminCodeStatus,
  type OnBehalf,
  type AcceptanceChannel,
  type Attestation,
  type CheckPreview,
  type Claim,
  type ClaimDeclarationInput,
  type DocumentPiece,
  type DocumentReview,
  type PieceAudit,
  type QuoteDocuments,
  type AttestationStatus,
  type EvidenceDocument,
  type EvidenceFile,
  type CashSession,
  type Policy,
  type PolicyAnnulmentSimulation,
  type PolicyCancellationSimulation,
  type PolicyCoverage,
  type PolicyTransaction,
  type PolicyStatus,
  type PolicyInvoice,
  type ReceivablePage,
  type CommissionStatement,
  type PolicyCommissions,
  type PolicyDocument,
  type PolicySummary,
  type PaymentRequest,
  type PaymentRequestList,
  type EvidenceIntegrity,
  type EvidenceStep,
  type QuoteAcceptance,
  type QuotePendingAcceptance,
  type QuoteTransfer,
  type QuoteTransferExchange,
  type CatalogProductPage,
  type CreatedUser,
  type Delegation,
  type DelegationAgreement,
  type Me,
  type Organization,
  type Party,
  type PartyMessage,
  type PermissionDecision,
  type JurisdictionPack,
  type Problem,
  type ProductOffer,
  type ProductOfferCondition,
  type ProductOfferQuestion,
  type ProductOfferQuestionnaire,
  type ProductOfferStep,
  type QuoteDeclaration,
  type QuoteDeclaredAnswer,
  type QuoteInput,
  type Quote,
  type ReferentialItemPage,
  type ReferentialPage,
  type ReferentialScope,
  type RegressionReport,
  type ScheduleInstalment,
  type SimulationResult,
  type Task,
  type TestResults,
  XLSX_MEDIA_TYPE,
} from './index';
import { offerQuestionnaire, party as partyFixture, quote as quoteFixture, studioVersion } from './testing';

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
      rules: [],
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
    const results: TestResults = { status: 'PASSED', outcomes: [], findings: [], uncovered: [], properties: [] };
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

  it('exporte et importe les jeux de tests sous If-Match', async () => {
    let exported: Request | undefined;
    let imported: Request | undefined;
    server.use(
      http.get(`${BASE}/api/v1/product-studio/products/AUTO-TEST-GN/versions/1.0/pricing/tests/workbook`, (info) => {
        exported = info.request;
        return new HttpResponse(new Uint8Array([80, 75, 3, 4]), { headers: { 'Content-Type': XLSX_MEDIA_TYPE } });
      }),
      http.put(`${BASE}/api/v1/product-studio/products/AUTO-TEST-GN/versions/1.0/pricing/tests/workbook`, (info) => {
        imported = info.request;
        return HttpResponse.json(studioVersion(), { headers: { ETag: '"3"' } });
      }),
    );
    const client = createApiClient({ baseUrl: BASE, getAccessToken: async () => 'jeton', locale: 'fr' });

    const workbook = await client.exportPricingTests('AUTO-TEST-GN', '1.0');
    const { etag } = await client.importPricingTests('AUTO-TEST-GN', '1.0', workbook, '"2"');

    expect(exported?.headers.get('accept')).toBe(XLSX_MEDIA_TYPE);
    expect(workbook.size).toBe(4);
    expect(imported?.method).toBe('PUT');
    expect(imported?.headers.get('content-type')).toBe(XLSX_MEDIA_TYPE);
    expect(imported?.headers.get('if-match')).toBe('"2"');
    expect(etag).toBe('"3"');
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
      commissionCaps: [],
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

describe('organisation, utilisateurs et délégations', () => {
  const client = () => createApiClient({ baseUrl: BASE, getAccessToken: async () => 'jeton', locale: 'fr' });

  it('lit une organisation avec son ETag et la modifie sous If-Match', async () => {
    const organization: Organization = {
      code: 'AG-KALOUM',
      name: 'Agence générale de Kaloum',
      kind: 'GENERAL_AGENT',
      legalEntity: 'SKYROCKET-GN',
      parent: 'SIEGE',
      status: 'ACTIVE',
      depth: 1,
      version: 3,
      _links: { self: { href: '/api/v1/organizations/AG-KALOUM' } },
    };
    let ifMatch: string | null = null;
    server.use(
      http.get(`${BASE}/api/v1/organizations/AG-KALOUM`, () =>
        HttpResponse.json(organization, { headers: { ETag: '"3"' } }),
      ),
      http.put(`${BASE}/api/v1/organizations/AG-KALOUM`, async ({ request }) => {
        ifMatch = request.headers.get('If-Match');
        return HttpResponse.json({ ...organization, name: 'Kaloum', version: 4 }, { headers: { ETag: '"4"' } });
      }),
    );

    const read = await client().getOrganization('AG-KALOUM');
    const updated = await client().updateOrganization('AG-KALOUM', { name: 'Kaloum', parent: 'SIEGE', status: 'ACTIVE' }, read.etag);

    expect(read).toEqual({ organization, etag: '"3"' });
    expect(ifMatch).toBe('"3"');
    expect(updated.etag).toBe('"4"');
    expect(updated.organization.name).toBe('Kaloum');
  });

  it('envoie une clé d’idempotence sur chaque POST et lit le mot de passe temporaire', async () => {
    const keys: (string | null)[] = [];
    const paths: string[] = [];
    const created: CreatedUser = {
      user: { username: 'agent.matoto', enabled: true, roles: ['UNDERWRITER'], organization: 'AG-MATOTO' },
      temporaryPassword: 'Xk7pQ2mNa9vRt4Lc',
    };
    const delegation: Delegation = {
      id: '0194a1b2-0000-7000-8000-0000000000d1',
      holderType: 'USER',
      holder: 'agent.matoto',
      validFrom: '2026-12-23',
      powers: { products: ['AUTO-PART-GN'], referralLevel: 1, canIssue: true, canCancel: false },
      status: 'PENDING',
      proposedBy: 'adm',
      proposedAt: '2026-12-23T09:00:00Z',
      _links: { self: { href: '/api/v1/delegations/0194a1b2-0000-7000-8000-0000000000d1' } },
    };
    const record = ({ request }: { request: Request }) => {
      keys.push(request.headers.get('Idempotency-Key'));
      paths.push(new URL(request.url).pathname);
    };
    server.use(
      http.post(`${BASE}/api/v1/users`, (info) => {
        record(info);
        return HttpResponse.json(created, { status: 201 });
      }),
      http.post(`${BASE}/api/v1/organizations`, (info) => {
        record(info);
        return HttpResponse.json({}, { status: 201, headers: { ETag: '"1"' } });
      }),
      http.post(`${BASE}/api/v1/delegations`, (info) => {
        record(info);
        return HttpResponse.json(delegation, { status: 201 });
      }),
      http.post(`${BASE}/api/v1/delegations/:id/approve`, (info) => {
        record(info);
        return HttpResponse.json({ ...delegation, status: 'APPROVED' });
      }),
      http.post(`${BASE}/api/v1/delegations/:id/reject`, async (info) => {
        record(info);
        const body = (await info.request.json()) as { reason: string };
        return HttpResponse.json({ ...delegation, status: 'REJECTED', reason: body.reason });
      }),
    );

    const user = await client().createUser({
      username: 'agent.matoto',
      firstName: 'Mariama',
      lastName: 'Camara',
      email: 'mariama@skyrocket.example',
      organization: 'AG-MATOTO',
      roles: ['UNDERWRITER'],
    });
    await client().createOrganization({ code: 'AG-MATOTO', name: 'Matoto', kind: 'AGENCY', legalEntity: 'SKYROCKET-GN', parent: 'SIEGE' });
    await client().submitDelegation({ holderType: 'USER', holder: 'agent.matoto', validFrom: '2026-12-23', powers: delegation.powers });
    await client().approveDelegation(delegation.id);
    const rejected = await client().rejectDelegation(delegation.id, 'Trop large');

    expect(user.temporaryPassword).toBe('Xk7pQ2mNa9vRt4Lc');
    expect(rejected.reason).toBe('Trop large');
    expect(paths).toEqual([
      '/api/v1/users',
      '/api/v1/organizations',
      '/api/v1/delegations',
      `/api/v1/delegations/${delegation.id}/approve`,
      `/api/v1/delegations/${delegation.id}/reject`,
    ]);
    expect(keys.every((key) => key !== null && key.length > 0)).toBe(true);
    expect(new Set(keys).size).toBe(keys.length);
  });

  it('modifie l’accès d’un utilisateur et la marque sous If-Match', async () => {
    let access: unknown;
    let brandIfMatch: string | null = null;
    server.use(
      http.put(`${BASE}/api/v1/users/agent.un/access`, async ({ request }) => {
        access = await request.json();
        return HttpResponse.json({ username: 'agent.un', enabled: false, roles: ['BROKER'], organization: 'AG-1' });
      }),
      http.put(`${BASE}/api/v1/brand`, ({ request }) => {
        brandIfMatch = request.headers.get('If-Match');
        return HttpResponse.json({ displayName: 'SkyRocket', primaryColor: '#0B3D91', version: 2 }, { headers: { ETag: '"2"' } });
      }),
    );

    const user = await client().updateUserAccess('agent.un', { organization: 'AG-1', roles: ['BROKER'], enabled: false });
    const brand = await client().updateBrand({ displayName: 'SkyRocket', primaryColor: '#0B3D91' }, '"1"');

    expect(access).toEqual({ organization: 'AG-1', roles: ['BROKER'], enabled: false });
    expect(user.enabled).toBe(false);
    expect(brandIfMatch).toBe('"1"');
    expect(brand).toEqual({ brand: { displayName: 'SkyRocket', primaryColor: '#0B3D91', version: 2 }, etag: '"2"' });
  });

  it('sérialise la vérification sans paramètres vides et filtre les délégations par titulaire', async () => {
    let check: URL | undefined;
    let list: URL | undefined;
    const decision: PermissionDecision = {
      action: 'GRANT_DISCOUNT',
      allowed: false,
      source: 'AGREEMENT',
      limit: '15',
      reason: 'Remise de 18 % au-delà de votre délégation (15 %, convention CONV-PORTEUR-GN).',
      user: 'agent',
      product: 'AUTO-PART-GN',
      value: '18',
      date: '2026-12-23',
    };
    server.use(
      http.get(`${BASE}/api/v1/permissions/check`, ({ request }) => {
        check = new URL(request.url);
        return HttpResponse.json(decision);
      }),
      http.get(`${BASE}/api/v1/delegations`, ({ request }) => {
        list = new URL(request.url);
        return HttpResponse.json({ items: [], _links: { self: { href: '/api/v1/delegations' } } });
      }),
    );

    const answer = await client().checkPermission({ action: 'GRANT_DISCOUNT', product: 'AUTO-PART-GN', value: '18', user: '', date: undefined });
    await client().listDelegations('ORGANIZATION', 'AG-KALOUM');

    expect(answer).toEqual(decision);
    expect([...check!.searchParams.entries()]).toEqual([
      ['action', 'GRANT_DISCOUNT'],
      ['product', 'AUTO-PART-GN'],
      ['value', '18'],
    ]);
    expect(list!.searchParams.get('holderType')).toBe('ORGANIZATION');
    expect(list!.searchParams.get('holder')).toBe('AG-KALOUM');
  });

  it('lit les listes, la convention et le profil courant', async () => {
    const paths: string[] = [];
    const empty = { items: [], _links: { self: { href: '/' } } };
    server.use(
      http.get(`${BASE}/api/v1/*`, ({ request }) => {
        const path = new URL(request.url).pathname;
        paths.push(path);
        if (path === '/api/v1/me') {
          return HttpResponse.json({ username: 'agent', roles: ['UNDERWRITER'] } satisfies Me);
        }
        if (path === '/api/v1/brand') {
          return HttpResponse.json({ displayName: 'SkyRocket', primaryColor: '#0B3D91', version: 0 }, { headers: { ETag: '"0"' } });
        }
        if (path === '/api/v1/delegation-agreements/CONV-1') {
          return HttpResponse.json({ code: 'CONV-1' });
        }
        return HttpResponse.json(empty);
      }),
    );

    await client().listLegalEntities();
    await client().listOrganizations();
    await client().listUsers();
    await client().listDelegationAgreements();
    const agreement: DelegationAgreement = await client().getDelegationAgreement('CONV-1');
    const me = await client().getMe();
    const brand = await client().getBrand();

    expect(paths).toEqual([
      '/api/v1/legal-entities',
      '/api/v1/organizations',
      '/api/v1/users',
      '/api/v1/delegation-agreements',
      '/api/v1/delegation-agreements/CONV-1',
      '/api/v1/me',
      '/api/v1/brand',
    ]);
    expect(agreement.code).toBe('CONV-1');
    expect(me.username).toBe('agent');
    expect(brand.etag).toBe('"0"');
  });
});

describe('code de validation de l’administrateur', () => {
  const client = () => createApiClient({ baseUrl: BASE, getAccessToken: async () => 'jeton', locale: 'fr' });

  it('lit, définit et remet à zéro le code par les bons chemins', async () => {
    const calls: string[] = [];
    let body: unknown;
    server.use(
      http.get(`${BASE}/api/v1/me/validation-code`, () => {
        calls.push('GET /api/v1/me/validation-code');
        return HttpResponse.json({ defined: false } satisfies AdminCodeStatus);
      }),
      http.put(`${BASE}/api/v1/me/validation-code`, async ({ request }) => {
        calls.push('PUT /api/v1/me/validation-code');
        body = await request.json();
        return HttpResponse.json({ defined: true, updatedAt: '2026-12-31T09:15:00Z' } satisfies AdminCodeStatus);
      }),
      http.delete(`${BASE}/api/v1/users/:username/validation-code`, ({ params }) => {
        calls.push(`DELETE /api/v1/users/${String(params.username)}/validation-code`);
        return new HttpResponse(null, { status: 204 });
      }),
    );

    const before = await client().getMyValidationCode();
    const input: AdminCodeInput = { code: '48213907', currentCode: '61537204' };
    const after = await client().setMyValidationCode(input);
    const reset: void = await client().resetValidationCode('awa.diallo');

    expect(before.defined).toBe(false);
    expect(after).toEqual({ defined: true, updatedAt: '2026-12-31T09:15:00Z' });
    expect(body).toEqual({ code: '48213907', currentCode: '61537204' });
    expect(reset).toBeUndefined();
    expect(calls).toEqual([
      'GET /api/v1/me/validation-code',
      'PUT /api/v1/me/validation-code',
      'DELETE /api/v1/users/awa.diallo/validation-code',
    ]);
  });

  it('expose le type de la demande au nom d’un autre', () => {
    const onBehalf: OnBehalf = { reason: 'DJ en congé, visa par téléphone', code: '48213907' };
    expect(Object.keys(onBehalf)).toEqual(['reason', 'code']);
  });
});

describe('tâches', () => {
  const client = () => createApiClient({ baseUrl: BASE, getAccessToken: async () => 'jeton', locale: 'fr' });
  const task: Task = {
    id: '0194a1b2-0000-7000-8000-0000000000f1',
    kind: 'MANUAL',
    title: 'Vérifier la notice',
    queue: 'LEGAL_REVIEWER',
    status: 'OPEN',
    createdAt: '2026-12-23T10:00:00Z',
    createdBy: 'adm',
    dueAt: '2026-12-26T10:00:00Z',
    overdue: false,
    _links: { self: { href: '/api/v1/tasks/0194a1b2-0000-7000-8000-0000000000f1' } },
  };

  it('liste la corbeille avec sa portée, son statut et sa page, et lit le compteur', async () => {
    const queries: string[] = [];
    server.use(
      http.get(`${BASE}/api/v1/tasks`, ({ request }) => {
        queries.push(new URL(request.url).search);
        return HttpResponse.json({ items: [task], nextCursor: null, _links: { self: { href: '/api/v1/tasks' } } });
      }),
      http.get(`${BASE}/api/v1/tasks/summary`, () =>
        HttpResponse.json({ open: 3, overdue: 1, assignedToMe: 1, _links: { self: { href: '/api/v1/tasks/summary' }, inbox: { href: '/api/v1/tasks' } } }),
      ),
      http.get(`${BASE}/api/v1/tasks/:id`, () => HttpResponse.json(task)),
    );

    const inbox = await client().listTasks();
    await client().listTasks({ assignee: 'all', status: 'COMPLETED' }, { cursor: 'Mg', limit: 20 });
    const summary = await client().getTaskSummary();
    const read = await client().getTask(task.id);

    expect(inbox.items).toEqual([task]);
    expect(queries).toEqual(['', '?assignee=all&status=COMPLETED&cursor=Mg&limit=20']);
    expect(summary.open).toBe(3);
    expect(read.title).toBe('Vérifier la notice');
  });

  it('prend, rend, termine et crée une tâche avec une clé d’idempotence par POST', async () => {
    const calls: { path: string; key: string | null; body: unknown }[] = [];
    const record = async ({ request }: { request: Request }) => {
      const text = await request.text();
      calls.push({ path: new URL(request.url).pathname, key: request.headers.get('Idempotency-Key'), body: text ? JSON.parse(text) : null });
    };
    server.use(
      http.post(`${BASE}/api/v1/tasks`, async (info) => {
        await record(info);
        return HttpResponse.json(task, { status: 201 });
      }),
      http.post(`${BASE}/api/v1/tasks/:id/:action`, async (info) => {
        await record(info);
        return HttpResponse.json(task);
      }),
    );

    await client().createTask({ title: 'Vérifier la notice', queue: 'LEGAL_REVIEWER', dueDate: '2026-12-30' });
    await client().claimTask(task.id);
    await client().releaseTask(task.id);
    await client().completeTask(task.id, 'Conforme.');
    await client().completeTask(task.id);

    expect(calls.map((call) => call.path)).toEqual([
      '/api/v1/tasks',
      `/api/v1/tasks/${task.id}/claim`,
      `/api/v1/tasks/${task.id}/release`,
      `/api/v1/tasks/${task.id}/complete`,
      `/api/v1/tasks/${task.id}/complete`,
    ]);
    expect(calls[0]?.body).toEqual({ title: 'Vérifier la notice', queue: 'LEGAL_REVIEWER', dueDate: '2026-12-30' });
    expect(calls[3]?.body).toEqual({ comment: 'Conforme.' });
    expect(calls[4]?.body).toEqual({});
    expect(calls.every((call) => call.key !== null && call.key.length > 0)).toBe(true);
    expect(new Set(calls.map((call) => call.key)).size).toBe(calls.length);
  });

  it('cherche, crée, lit et modifie un client sous If-Match', async () => {
    const party: Party = partyFixture();
    const calls: { method: string; path: string; body: unknown; key: string | null; ifMatch: string | null }[] = [];
    const record = async ({ request }: { request: Request }) => {
      calls.push({
        method: request.method,
        path: new URL(request.url).pathname,
        body: request.method === 'GET' ? undefined : await request.json(),
        key: request.headers.get('Idempotency-Key'),
        ifMatch: request.headers.get('If-Match'),
      });
    };
    const summary = {
      id: party.id, kind: party.kind, displayName: party.displayName, primaryPhone: '+224622123456',
      kycLevel: party.kycLevel, score: 0.8, matchedOn: ['NAME', 'PHONETIC'] as const,
      _links: { self: { href: `/api/v1/parties/${party.id}` } },
    };
    server.use(
      http.post(`${BASE}/api/v1/parties/search`, async (info) => {
        await record(info);
        return HttpResponse.json({ items: [summary], _links: { self: { href: '/api/v1/parties/search' } } });
      }),
      http.post(`${BASE}/api/v1/parties/duplicate-checks`, async (info) => {
        await record(info);
        return HttpResponse.json({ items: [], _links: { self: { href: '/api/v1/parties/duplicate-checks' } } });
      }),
      http.post(`${BASE}/api/v1/parties`, async (info) => {
        await record(info);
        return HttpResponse.json(party, { status: 201, headers: { ETag: '"0"', Location: `/api/v1/parties/${party.id}` } });
      }),
      http.get(`${BASE}/api/v1/parties/:id`, async (info) => {
        await record(info);
        return HttpResponse.json(party, { headers: { ETag: '"0"' } });
      }),
      http.put(`${BASE}/api/v1/parties/:id`, async (info) => {
        await record(info);
        return HttpResponse.json({ ...party, preferredLanguage: 'en' }, { headers: { ETag: '"1"' } });
      }),
      http.post(`${BASE}/api/v1/parties/:id/consents`, async (info) => {
        await record(info);
        return HttpResponse.json(party, { headers: { ETag: '"2"' } });
      }),
    );
    const input = {
      kind: 'PERSON' as const,
      person: { firstName: 'Mamadou', lastName: 'Diallo' },
      contacts: [{ kind: 'PHONE' as const, value: '622 12 34 56' }],
    };

    const found = await client().searchParties({ text: 'Mamadou Dialo' });
    const duplicates = await client().checkPartyDuplicates(input);
    const created = await client().createParty({
      ...input,
      consents: [{ purpose: 'DATA_PROCESSING', granted: true, channel: 'ASSISTED' }],
      acknowledgedDuplicates: [],
    });
    const read = await client().getParty(party.id);
    const updated = await client().updateParty(party.id, { ...input, preferredLanguage: 'en' }, read.etag);
    const consented = await client().addPartyConsent(
      party.id,
      { purpose: 'MARKETING', granted: false, channel: 'PAPER' },
      updated.etag,
    );

    expect(found.items[0]?.matchedOn).toEqual(['NAME', 'PHONETIC']);
    expect(duplicates.items).toEqual([]);
    expect(created).toEqual({ party, etag: '"0"' });
    expect(read.etag).toBe('"0"');
    expect(updated).toEqual({ party: { ...party, preferredLanguage: 'en' }, etag: '"1"' });
    expect(consented.etag).toBe('"2"');
    expect(calls.map((call) => `${call.method} ${call.path}`)).toEqual([
      'POST /api/v1/parties/search',
      'POST /api/v1/parties/duplicate-checks',
      'POST /api/v1/parties',
      `GET /api/v1/parties/${party.id}`,
      `PUT /api/v1/parties/${party.id}`,
      `POST /api/v1/parties/${party.id}/consents`,
    ]);
    expect(calls[0]?.body).toEqual({ text: 'Mamadou Dialo' });
    expect(calls[4]?.ifMatch).toBe('"0"');
    expect(calls[5]?.ifMatch).toBe('"1"');
    expect(calls.filter((call) => call.method === 'POST').every((call) => (call.key ?? '').length > 0)).toBe(true);
  });
});

describe('devis', () => {
  const client = () => createApiClient({ baseUrl: BASE, getAccessToken: async () => 'jeton', locale: 'fr' });

  it('lit_le_questionnaire_de_l_offre', async () => {
    const questionnaire: ProductOfferQuestionnaire = offerQuestionnaire();
    server.use(
      http.get(`${BASE}/api/v1/catalog/products/:code/versions/:version/offer`, () =>
        HttpResponse.json({
          productCode: 'AUTO-PART-GN', productName: 'Auto Particulier Guinée', versionNumber: '0.1',
          jurisdiction: 'GN', currency: 'GNF', plans: [], variables: [], questionnaire,
          _links: { self: { href: '/x' }, version: { href: '/y' } },
        }),
      ),
    );

    const offer = await client().getProductOffer('AUTO-PART-GN', '0.1');

    const antivolMarque: ProductOfferQuestion | undefined =
      offer.questionnaire?.questions.find((question) => question.code === 'antivolMarque');
    const condition: ProductOfferCondition | undefined = antivolMarque?.showIf?.[0];
    const step: ProductOfferStep | undefined = offer.questionnaire?.steps[0];
    expect(step?.purpose).toBe('NEED');
    expect(condition).toEqual({ question: 'antivol', values: [true] });
    expect(offer.questionnaire?.questions.map((question) => question.code)).toEqual([
      'usage', 'puissanceFiscale', 'energie', 'valeurVenale', 'antivol', 'antivolMarque', 'zone', 'transportRemunere',
    ]);
  });

  it('envoie_les_reponses_du_questionnaire', async () => {
    const declaredAnswer: QuoteDeclaredAnswer = {
      code: 'usage', purpose: 'NEED', label: 'Usage du véhicule', answer: 'PRIVE', answerLabel: 'Usage privé',
      contractual: false,
    };
    const declaration: QuoteDeclaration = { declaredAt: '2027-01-09T10:00:00Z', answers: [declaredAnswer] };
    const bodies: unknown[] = [];
    server.use(
      http.post(`${BASE}/api/v1/quotes`, async ({ request }) => {
        bodies.push(await request.json());
        return HttpResponse.json(quoteFixture({ answers: { usage: 'PRIVE' }, inputs: {} }), {
          status: 201, headers: { ETag: '"0"' },
        });
      }),
      http.post(`${BASE}/api/v1/quotes/:id/issue`, () =>
        HttpResponse.json(quoteFixture({ status: 'ISSUED', declaration }), { headers: { ETag: '"3"' } }),
      ),
    );
    const input: QuoteInput = {
      partyId: '0194a1b2-0000-7000-8000-0000000000c1', productCode: 'AUTO-PART-GN', versionNumber: '0.1',
      plan: 'TIERS', options: [], answers: { usage: 'PRIVE', antivolMarque: null }, effectiveDate: '2027-01-15',
    };

    const created = await client().createQuote(input);
    const issued = await client().issueQuote(created.quote.id, '"2"');

    expect(bodies).toEqual([input]);
    expect(created.quote.answers).toEqual({ usage: 'PRIVE' });
    expect(issued.quote.declaration?.answers[0]?.answerLabel).toBe('Usage privé');
  });

  it('cree_tarife_emet_et_revise_un_devis_sous_if_match', async () => {
    const quote: Quote = quoteFixture();
    const priced: Quote = quoteFixture({ status: 'PRICED' });
    const offer: ProductOffer = {
      productCode: 'AUTO-PART-GN', productName: 'Auto Particulier Guinée', versionNumber: '0.1', jurisdiction: 'GN',
      currency: 'GNF', plans: [], variables: [],
      _links: {
        self: { href: '/api/v1/catalog/products/AUTO-PART-GN/versions/0.1/offer' },
        version: { href: '/api/v1/catalog/products/AUTO-PART-GN/versions/0.1' },
      },
    };
    const calls: { method: string; path: string; search: string; body: unknown; key: string | null; ifMatch: string | null }[] = [];
    const record = async ({ request }: { request: Request }) => {
      const url = new URL(request.url);
      const text = request.method === 'GET' ? '' : await request.text();
      calls.push({
        method: request.method,
        path: url.pathname,
        search: url.search,
        body: text ? JSON.parse(text) : undefined,
        key: request.headers.get('Idempotency-Key'),
        ifMatch: request.headers.get('If-Match'),
      });
    };
    const reply = (body: unknown, etag: string, status = 200) =>
      HttpResponse.json(body as object, { status, headers: { ETag: etag } });
    server.use(
      http.get(`${BASE}/api/v1/catalog/products/:code/versions/:version/offer`, async (info) => {
        await record(info);
        return HttpResponse.json(offer);
      }),
      http.get(`${BASE}/api/v1/quotes`, async (info) => {
        await record(info);
        return HttpResponse.json({ items: [], nextCursor: null, _links: { self: { href: '/api/v1/quotes' } } });
      }),
      http.post(`${BASE}/api/v1/quotes`, async (info) => {
        await record(info);
        return reply(quote, '"0"', 201);
      }),
      http.get(`${BASE}/api/v1/quotes/:id`, async (info) => {
        await record(info);
        return reply(quote, '"0"');
      }),
      http.put(`${BASE}/api/v1/quotes/:id`, async (info) => {
        await record(info);
        return reply(quote, '"1"');
      }),
      http.post(`${BASE}/api/v1/quotes/:id/pricing`, async (info) => {
        await record(info);
        return reply(priced, '"2"');
      }),
      http.post(`${BASE}/api/v1/quotes/:id/plan-comparisons`, async (info) => {
        await record(info);
        return HttpResponse.json({ items: [{ plan: 'TIERS', name: 'Tiers' }], _links: { self: { href: '/x' } } });
      }),
      http.post(`${BASE}/api/v1/quotes/:id/issue`, async (info) => {
        await record(info);
        return reply({ ...priced, status: 'ISSUED' }, '"3"');
      }),
      http.post(`${BASE}/api/v1/quotes/:id/revisions`, async (info) => {
        await record(info);
        return reply({ ...quote, revision: 2 }, '"0"', 201);
      }),
      http.get(`${BASE}/api/v1/quotes/:id/revisions`, async (info) => {
        await record(info);
        return HttpResponse.json({ items: [], _links: { self: { href: '/x' } } });
      }),
      http.post(`${BASE}/api/v1/quotes/:id/cancellation`, async (info) => {
        await record(info);
        return reply({ ...quote, status: 'CANCELLED' }, '"1"');
      }),
      http.get(`${BASE}/api/v1/quotes/:id/history`, async (info) => {
        await record(info);
        return HttpResponse.json({ items: [], _links: { self: { href: '/x' } } });
      }),
    );
    const input = {
      partyId: quote.party.id, productCode: 'AUTO-PART-GN', versionNumber: '0.1', plan: 'TIERS',
      options: [], inputs: { puissanceFiscale: 7 }, effectiveDate: '2027-01-15',
    };

    const read = await client().getProductOffer('AUTO-PART-GN', '0.1');
    await client().listQuotes({ party: quote.party.id, mine: true, status: ['PRICED', 'ISSUED'] }, { limit: 2 });
    const created = await client().createQuote(input);
    const fetched = await client().getQuote(quote.id);
    const updated = await client().updateQuote(quote.id, { ...input, plan: 'TIERS_PLUS' }, fetched.etag);
    const pricing = await client().priceQuote(quote.id, updated.etag);
    const comparisons = await client().compareQuotePlans(quote.id);
    const issued = await client().issueQuote(quote.id, pricing.etag);
    const revision = await client().createQuoteRevision(quote.id, issued.etag);
    await client().getQuoteRevisions(quote.id);
    const cancelled = await client().cancelQuote(revision.quote.id, revision.etag);
    await client().getQuoteHistory(quote.id);

    expect(read.productName).toBe('Auto Particulier Guinée');
    expect(created).toEqual({ quote, etag: '"0"' });
    expect(pricing).toEqual({ quote: priced, etag: '"2"' });
    expect(comparisons.items[0]?.plan).toBe('TIERS');
    expect(issued.quote.status).toBe('ISSUED');
    expect(revision).toEqual({ quote: { ...quote, revision: 2 }, etag: '"0"' });
    expect(cancelled.quote.status).toBe('CANCELLED');
    expect(calls.map((call) => `${call.method} ${call.path}`)).toEqual([
      'GET /api/v1/catalog/products/AUTO-PART-GN/versions/0.1/offer',
      'GET /api/v1/quotes',
      'POST /api/v1/quotes',
      `GET /api/v1/quotes/${quote.id}`,
      `PUT /api/v1/quotes/${quote.id}`,
      `POST /api/v1/quotes/${quote.id}/pricing`,
      `POST /api/v1/quotes/${quote.id}/plan-comparisons`,
      `POST /api/v1/quotes/${quote.id}/issue`,
      `POST /api/v1/quotes/${quote.id}/revisions`,
      `GET /api/v1/quotes/${quote.id}/revisions`,
      `POST /api/v1/quotes/${quote.id}/cancellation`,
      `GET /api/v1/quotes/${quote.id}/history`,
    ]);
    expect(calls[1]?.search).toBe(`?party=${quote.party.id}&mine=true&status=PRICED&status=ISSUED&limit=2`);
    expect(calls[2]?.body).toEqual(input);
    expect(calls[4]?.ifMatch).toBe('"0"');
    expect(calls[5]?.ifMatch).toBe('"1"');
    expect(calls[6]?.ifMatch).toBeNull();
    expect(calls[7]?.ifMatch).toBe('"2"');
    expect(calls[8]?.ifMatch).toBe('"3"');
    expect(calls[10]?.ifMatch).toBe('"0"');
    expect(calls.filter((call) => call.method === 'POST').every((call) => (call.key ?? '').length > 0)).toBe(true);
  });

  it('accorde_et_refuse_un_renvoi', async () => {
    const referred = quoteFixture({ status: 'REFERRED', referral: { level: 2 } });
    const calls: { path: string; body: unknown; key: string | null; ifMatch: string | null; type: string | null }[] = [];
    const record = async ({ request }: { request: Request }) => {
      const text = await request.text();
      calls.push({
        path: new URL(request.url).pathname,
        body: text ? JSON.parse(text) : undefined,
        key: request.headers.get('Idempotency-Key'),
        ifMatch: request.headers.get('If-Match'),
        type: request.headers.get('Content-Type'),
      });
    };
    server.use(
      http.post(`${BASE}/api/v1/quotes/:id/referral-approval`, async (info) => {
        await record(info);
        return HttpResponse.json(
          { ...referred, status: 'PRICED', referral: { level: 2, decidedBy: 'souscripteur' } },
          { headers: { ETag: '"2"' } },
        );
      }),
      http.post(`${BASE}/api/v1/quotes/:id/referral-rejection`, async (info) => {
        await record(info);
        return HttpResponse.json({ ...referred, status: 'DECLINED' }, { headers: { ETag: '"3"' } });
      }),
    );

    const approved = await client().approveQuoteReferral(referred.id, '"1"');
    const commented = await client().approveQuoteReferral(referred.id, '"1"', 'Véhicule expertisé.');
    const rejected = await client().rejectQuoteReferral(referred.id, '"2"', 'Risque trop élevé.');

    expect(approved).toEqual({
      quote: { ...referred, status: 'PRICED', referral: { level: 2, decidedBy: 'souscripteur' } },
      etag: '"2"',
    });
    expect(commented.quote.status).toBe('PRICED');
    expect(rejected).toEqual({ quote: { ...referred, status: 'DECLINED' }, etag: '"3"' });
    expect(calls.map((call) => call.path)).toEqual([
      `/api/v1/quotes/${referred.id}/referral-approval`,
      `/api/v1/quotes/${referred.id}/referral-approval`,
      `/api/v1/quotes/${referred.id}/referral-rejection`,
    ]);
    expect(calls.map((call) => call.body)).toEqual([{}, { comment: 'Véhicule expertisé.' }, { comment: 'Risque trop élevé.' }]);
    expect(calls.map((call) => call.ifMatch)).toEqual(['"1"', '"1"', '"2"']);
    expect(calls.every((call) => (call.key ?? '').length > 0 && call.type === 'application/json')).toBe(true);
  });

  it('demande_et_valide_l_acceptation', async () => {
    const issued = quoteFixture({ status: 'ISSUED', acceptanceChannels: ['SMS', 'WHATSAPP'] });
    const pending: QuotePendingAcceptance = {
      channel: 'SMS',
      recipient: '+224621000012',
      sentAt: '2027-01-11T09:00:00Z',
      expiresAt: '2027-01-11T09:10:00Z',
      resendAfter: '2027-01-11T09:01:00Z',
      attemptsLeft: 5,
    };
    const acceptance: QuoteAcceptance = {
      method: 'CODE',
      channel: 'SMS',
      recipient: '+224621000012',
      codeSentAt: '2027-01-11T09:00:00Z',
      acceptedAt: '2027-01-11T09:03:00Z',
      acceptedBy: 'agent',
    };
    const calls: { path: string; body: unknown; key: string | null; ifMatch: string | null }[] = [];
    const record = async ({ request }: { request: Request }) => {
      calls.push({
        path: new URL(request.url).pathname,
        body: JSON.parse(await request.text()),
        key: request.headers.get('Idempotency-Key'),
        ifMatch: request.headers.get('If-Match'),
      });
    };
    server.use(
      http.post(`${BASE}/api/v1/quotes/:id/acceptance-request`, async (info) => {
        await record(info);
        return HttpResponse.json({ ...issued, pendingAcceptance: pending }, { headers: { ETag: '"4"' } });
      }),
      http.post(`${BASE}/api/v1/quotes/:id/acceptance`, async (info) => {
        await record(info);
        return HttpResponse.json({ ...issued, status: 'ACCEPTED', acceptance }, { headers: { ETag: '"5"' } });
      }),
    );

    const requested = await client().requestQuoteAcceptance(issued.id, '"3"', { channel: 'SMS' });
    const accepted = await client().acceptQuote(issued.id, requested.etag, { code: '482915' });

    expect(requested).toEqual({ quote: { ...issued, pendingAcceptance: pending }, etag: '"4"' });
    expect(accepted.quote.status).toBe('ACCEPTED');
    expect(accepted.quote.acceptance).toEqual(acceptance);
    expect(accepted.etag).toBe('"5"');
    expect(calls).toEqual([
      expect.objectContaining({ path: `/api/v1/quotes/${issued.id}/acceptance-request`, body: { channel: 'SMS' }, ifMatch: '"3"' }),
      expect.objectContaining({ path: `/api/v1/quotes/${issued.id}/acceptance`, body: { code: '482915' }, ifMatch: '"4"' }),
    ]);
    expect(calls.every((call) => (call.key ?? '').length > 0)).toBe(true);
  });

  it('transmet_complete_et_prend_en_charge_un_devis', async () => {
    const accepted = quoteFixture({ status: 'ACCEPTED' });
    const request: QuoteTransferExchange = {
      kind: 'REQUEST',
      at: '2027-01-11T10:00:00Z',
      by: 'agent',
      message: 'Carte grise ?',
    };
    const transfer: QuoteTransfer = {
      transferredAt: '2027-01-11T09:05:00Z',
      transferredBy: 'courtier',
      comment: 'Client pressé.',
      exchanges: [],
      complementRequested: false,
    };
    const calls: { path: string; body: string; key: string | null; ifMatch: string | null }[] = [];
    let etag = 5;
    const reply = (quote: Quote) => HttpResponse.json(quote, { headers: { ETag: `"${++etag}"` } });
    server.use(
      http.post(`${BASE}/api/v1/quotes/:id/:action`, async ({ request: sent, params }) => {
        calls.push({
          path: new URL(sent.url).pathname,
          body: await sent.text(),
          key: sent.headers.get('Idempotency-Key'),
          ifMatch: sent.headers.get('If-Match'),
        });
        switch (params.action) {
          case 'transfer':
            return reply({ ...accepted, status: 'TRANSFERRED', transfer });
          case 'complement-request':
            return reply({
              ...accepted,
              status: 'TRANSFERRED',
              transfer: { ...transfer, exchanges: [request], complementRequested: true },
            });
          case 'complement':
            return reply({ ...accepted, status: 'TRANSFERRED', transfer });
          case 'transfer-claim':
            return reply({ ...accepted, status: 'READY_TO_BIND', transfer: { ...transfer, claimedBy: 'agent' } });
          default:
            return reply({ ...accepted, status: 'DECLINED', transfer: { ...transfer, reason: 'Hors délégation.' } });
        }
      }),
    );

    const sent = await client().transferQuote(accepted.id, '"5"', 'Client pressé.');
    const asked = await client().requestQuoteComplement(accepted.id, sent.etag, 'Carte grise ?');
    const answered = await client().sendQuoteComplement(accepted.id, asked.etag, 'Envoyée.');
    const claimed = await client().claimQuoteTransfer(accepted.id, answered.etag);
    const rejected = await client().rejectQuoteTransfer(accepted.id, '"9"', 'Hors délégation.');
    const silent = await client().transferQuote(accepted.id, '"10"');

    expect(sent.quote.status).toBe('TRANSFERRED');
    expect(sent.etag).toBe('"6"');
    expect(asked.quote.transfer?.exchanges).toEqual([request]);
    expect(claimed.quote.status).toBe('READY_TO_BIND');
    expect(rejected.quote.transfer?.reason).toBe('Hors délégation.');
    expect(silent.quote.status).toBe('TRANSFERRED');
    const base = `/api/v1/quotes/${accepted.id}`;
    expect(calls.map(({ path, body, ifMatch }) => ({ path, body, ifMatch }))).toEqual([
      { path: `${base}/transfer`, body: '{"comment":"Client pressé."}', ifMatch: '"5"' },
      { path: `${base}/complement-request`, body: '{"message":"Carte grise ?"}', ifMatch: '"6"' },
      { path: `${base}/complement`, body: '{"message":"Envoyée."}', ifMatch: '"7"' },
      { path: `${base}/transfer-claim`, body: '', ifMatch: '"8"' },
      { path: `${base}/transfer-rejection`, body: '{"reason":"Hors délégation."}', ifMatch: '"9"' },
      { path: `${base}/transfer`, body: '{}', ifMatch: '"10"' },
    ]);
    expect(calls.every((call) => (call.key ?? '').length > 0)).toBe(true);
  });

  it('decide_au_nom_de_la_souscription_avec_le_motif_et_le_code', async () => {
    const quote = quoteFixture({ status: 'REFERRED', referral: { level: 2 } });
    const onBehalf = { reason: 'Souscripteur du siège absent', code: '48213907' };
    const calls: { path: string; body: unknown }[] = [];
    server.use(
      http.post(`${BASE}/api/v1/quotes/:id/:action`, async ({ request }) => {
        const text = await request.text();
        calls.push({ path: new URL(request.url).pathname, body: text ? JSON.parse(text) : undefined });
        return HttpResponse.json(quote, { headers: { ETag: '"4"' } });
      }),
    );

    await client().approveQuoteReferral(quote.id, '"1"', 'Véhicule expertisé.', onBehalf);
    await client().rejectQuoteReferral(quote.id, '"1"', 'Risque trop élevé.', onBehalf);
    await client().claimQuoteTransfer(quote.id, '"2"', onBehalf);
    await client().rejectQuoteTransfer(quote.id, '"3"', 'Pièces illisibles.', onBehalf);

    const base = `/api/v1/quotes/${quote.id}`;
    expect(calls).toEqual([
      { path: `${base}/referral-approval`, body: { comment: 'Véhicule expertisé.', onBehalf } },
      { path: `${base}/referral-rejection`, body: { comment: 'Risque trop élevé.', onBehalf } },
      { path: `${base}/transfer-claim`, body: { onBehalf } },
      { path: `${base}/transfer-rejection`, body: { reason: 'Pièces illisibles.', onBehalf } },
    ]);
  });

  it('fait_le_controle_final', async () => {
    const accepted = quoteFixture({ status: 'ACCEPTED' });
    const calls: { path: string; ifMatch: string | null; key: string | null }[] = [];
    server.use(
      http.post(`${BASE}/api/v1/quotes/:id/final-check`, ({ request }) => {
        calls.push({
          path: new URL(request.url).pathname,
          ifMatch: request.headers.get('If-Match'),
          key: request.headers.get('Idempotency-Key'),
        });
        return HttpResponse.json({ ...accepted, status: 'READY_TO_BIND' }, { headers: { ETag: '"8"' } });
      }),
    );

    const ready = await client().completeQuoteFinalCheck(accepted.id, '"7"');

    expect(ready.quote.status).toBe('READY_TO_BIND');
    expect(ready.etag).toBe('"8"');
    expect(calls).toEqual([
      { path: `/api/v1/quotes/${accepted.id}/final-check`, ifMatch: '"7"', key: expect.any(String) },
    ]);
  });

  it('demande_suit_et_annule_un_paiement', async () => {
    const quoteId = '0194b2c3-0000-7000-8000-0000000000d1';
    const id = '0194c3d4-0000-7000-8000-0000000000e1';
    const pending: PaymentRequest = {
      id,
      reference: 'PAI-7K2M9QX4TB',
      subjectType: 'QUOTE',
      quote: { id: quoteId, reference: 'DEV-2027-000001 R1' },
      method: 'ORANGE_MONEY',
      provider: 'simulator',
      amount: 437500,
      currency: 'GNF',
      instalment: 1,
      instalments: 4,
      payerPhone: '+224622123456',
      merchant: { holderKind: 'DISTRIBUTOR', holderName: 'SkyRocket Insurance', accountCode: 'OM-1' },
      status: 'PENDING',
      createdAt: '2027-01-10T09:30:00Z',
      createdBy: 'agent',
      expiresAt: '2027-01-10T09:45:00Z',
      version: 1,
      _links: {
        self: { href: `/api/v1/payment-requests/${id}` },
        quote: { href: `/api/v1/quotes/${quoteId}` },
        cancel: { href: `/api/v1/payment-requests/${id}/cancellation` },
        check: { href: `/api/v1/payment-requests/${id}/status-check` },
      },
    };
    const calls: { method: string; path: string; search: string; ifMatch: string | null; key: string | null; body: unknown }[] =
      [];
    const record = async (request: Request) => {
      const url = new URL(request.url);
      calls.push({
        method: request.method,
        path: url.pathname,
        search: url.search,
        ifMatch: request.headers.get('If-Match'),
        key: request.headers.get('Idempotency-Key'),
        body: request.method === 'POST' && request.headers.get('Content-Type') ? await request.json() : undefined,
      });
    };
    server.use(
      http.get(`${BASE}/api/v1/payment-requests`, async ({ request }) => {
        await record(request);
        const list: PaymentRequestList = {
          items: [],
          proposal: {
            amount: 437500,
            currency: 'GNF',
            instalment: 1,
            instalments: 4,
            payerPhone: '+224622123456',
            methods: [{ method: 'ORANGE_MONEY', merchant: pending.merchant }],
          },
          _links: { self: { href: `/api/v1/payment-requests?quoteId=${quoteId}` }, request: { href: '/api/v1/payment-requests' } },
        };
        return HttpResponse.json(list);
      }),
      http.post(`${BASE}/api/v1/payment-requests`, async ({ request }) => {
        await record(request);
        return HttpResponse.json(pending, { status: 201, headers: { ETag: '"1"' } });
      }),
      http.get(`${BASE}/api/v1/payment-requests/:id`, async ({ request }) => {
        await record(request);
        return HttpResponse.json(pending, { headers: { ETag: '"1"' } });
      }),
      http.post(`${BASE}/api/v1/payment-requests/:id/status-check`, async ({ request }) => {
        await record(request);
        return HttpResponse.json({ ...pending, lastCheckedAt: '2027-01-10T09:31:00Z' }, { headers: { ETag: '"1"' } });
      }),
      http.post(`${BASE}/api/v1/payment-requests/:id/cancellation`, async ({ request }) => {
        await record(request);
        return HttpResponse.json({ ...pending, status: 'CANCELLED', version: 2 }, { headers: { ETag: '"2"' } });
      }),
    );

    const list = await client().getQuotePaymentRequests(quoteId);
    const created = await client().requestPayment({ quoteId, method: 'ORANGE_MONEY', payerPhone: '+224622123456' });
    const read = await client().getPaymentRequest(id);
    const checked = await client().checkPaymentRequest(id);
    const cancelled = await client().cancelPaymentRequest(id, read.etag);

    expect(list.proposal?.amount).toBe(437500);
    expect(created.payment.reference).toBe('PAI-7K2M9QX4TB');
    expect(created.etag).toBe('"1"');
    expect(read.payment.status).toBe('PENDING');
    expect(checked.payment.lastCheckedAt).toBe('2027-01-10T09:31:00Z');
    expect(cancelled.payment.status).toBe('CANCELLED');
    expect(cancelled.etag).toBe('"2"');
    expect(calls).toEqual([
      { method: 'GET', path: '/api/v1/payment-requests', search: `?quoteId=${quoteId}`, ifMatch: null, key: null, body: undefined },
      {
        method: 'POST',
        path: '/api/v1/payment-requests',
        search: '',
        ifMatch: null,
        key: expect.any(String),
        body: { quoteId, method: 'ORANGE_MONEY', payerPhone: '+224622123456' },
      },
      { method: 'GET', path: `/api/v1/payment-requests/${id}`, search: '', ifMatch: null, key: null, body: undefined },
      {
        method: 'POST',
        path: `/api/v1/payment-requests/${id}/status-check`,
        search: '',
        ifMatch: null,
        key: expect.any(String),
        body: undefined,
      },
      {
        method: 'POST',
        path: `/api/v1/payment-requests/${id}/cancellation`,
        search: '',
        ifMatch: '"1"',
        key: expect.any(String),
        body: undefined,
      },
    ]);
  });

  it('encaisse_en_especes_et_cloture_la_caisse', async () => {
    const id = '0194d4e5-0000-7000-8000-0000000000f1';
    const open: CashSession = {
      id,
      cashier: 'agent',
      status: 'OPEN',
      currency: 'GNF',
      openingFloat: 50000,
      openedAt: '2027-01-10T08:00:00Z',
      cashTotal: 0,
      receiptCount: 0,
      expectedAmount: 50000,
      version: 0,
      _links: { self: { href: `/api/v1/cash-sessions/${id}` }, close: { href: `/api/v1/cash-sessions/${id}/closure` } },
    };
    const calls: { method: string; path: string; search: string; ifMatch: string | null; body: unknown }[] = [];
    const record = async (request: Request) => {
      const url = new URL(request.url);
      calls.push({
        method: request.method,
        path: url.pathname,
        search: url.search,
        ifMatch: request.headers.get('If-Match'),
        body: request.method === 'POST' ? await request.json() : undefined,
      });
    };
    server.use(
      http.post(`${BASE}/api/v1/cash-sessions`, async ({ request }) => {
        await record(request);
        return HttpResponse.json(open, { status: 201, headers: { ETag: '"0"' } });
      }),
      http.get(`${BASE}/api/v1/cash-sessions`, async ({ request }) => {
        await record(request);
        return HttpResponse.json({ items: [open], nextCursor: null, _links: { self: { href: '/api/v1/cash-sessions' } } });
      }),
      http.get(`${BASE}/api/v1/cash-sessions/:id`, async ({ request }) => {
        await record(request);
        return HttpResponse.json({ ...open, receipts: [] }, { headers: { ETag: '"0"' } });
      }),
      http.post(`${BASE}/api/v1/cash-sessions/:id/closure`, async ({ request }) => {
        await record(request);
        return HttpResponse.json({ ...open, status: 'CLOSED', discrepancy: -1000, version: 1 }, { headers: { ETag: '"1"' } });
      }),
      http.post(`${BASE}/api/v1/cash-sessions/:id/approval`, async ({ request }) => {
        await record(request);
        return HttpResponse.json({ ...open, status: 'APPROVED', approvedBy: 'adm', version: 2 }, { headers: { ETag: '"2"' } });
      }),
    );

    const created = await client().createCashSession(50000);
    const page = await client().listCashSessions({ status: 'OPEN', mine: true }, { limit: 10 });
    const read = await client().getCashSession(id);
    const closed = await client().closeCashSession(id, read.etag, {
      countedAmount: 49000,
      justification: 'Billet rendu en trop.',
      depositReference: 'BRD-1',
    });
    const approved = await client().approveCashSession(id, closed.etag, 'Conforme.');

    expect(created.etag).toBe('"0"');
    expect(created.session.status).toBe('OPEN');
    expect(page.items[0]?.id).toBe(id);
    expect(read.session.receipts).toEqual([]);
    expect(closed.session.discrepancy).toBe(-1000);
    expect(approved.session.approvedBy).toBe('adm');
    expect(calls).toEqual([
      { method: 'POST', path: '/api/v1/cash-sessions', search: '', ifMatch: null, body: { openingFloat: 50000 } },
      { method: 'GET', path: '/api/v1/cash-sessions', search: '?status=OPEN&mine=true&limit=10', ifMatch: null, body: undefined },
      { method: 'GET', path: `/api/v1/cash-sessions/${id}`, search: '', ifMatch: null, body: undefined },
      {
        method: 'POST',
        path: `/api/v1/cash-sessions/${id}/closure`,
        search: '',
        ifMatch: '"0"',
        body: { countedAmount: 49000, justification: 'Billet rendu en trop.', depositReference: 'BRD-1' },
      },
      { method: 'POST', path: `/api/v1/cash-sessions/${id}/approval`, search: '', ifMatch: '"1"', body: { comment: 'Conforme.' } },
    ]);
  });

  it('confirme_et_rejette_un_paiement_hors_ligne', async () => {
    const id = '0194c3d4-0000-7000-8000-0000000000e2';
    const cheque: PaymentRequest = {
      id,
      reference: 'PAI-9H3N2RW5VC',
      subjectType: 'QUOTE',
      quote: { id: '0194b2c3-0000-7000-8000-0000000000d1', reference: 'DEV-2027-000001 R1' },
      method: 'CHEQUE',
      provider: 'bank',
      amount: 437500,
      currency: 'GNF',
      instalment: 1,
      instalments: 4,
      merchant: { holderKind: 'DISTRIBUTOR', holderName: 'SkyRocket Insurance', accountCode: 'GN-ECOBANK-0001' },
      externalReference: '0012345',
      bankName: 'Ecobank Guinée',
      status: 'PENDING',
      createdAt: '2027-01-10T09:30:00Z',
      createdBy: 'agent',
      version: 0,
      _links: { self: { href: `/api/v1/payment-requests/${id}` }, quote: { href: '/api/v1/quotes/q' } },
    };
    const bodies: { path: string; ifMatch: string | null; body: unknown }[] = [];
    server.use(
      http.post(`${BASE}/api/v1/payment-requests/:id/confirmation`, async ({ request }) => {
        bodies.push({ path: new URL(request.url).pathname, ifMatch: request.headers.get('If-Match'), body: await request.json() });
        return HttpResponse.json({ ...cheque, status: 'CONFIRMED', confirmedBy: 'adm', version: 1 }, { headers: { ETag: '"1"' } });
      }),
      http.post(`${BASE}/api/v1/payment-requests/:id/rejection`, async ({ request }) => {
        bodies.push({ path: new URL(request.url).pathname, ifMatch: request.headers.get('If-Match'), body: await request.json() });
        return HttpResponse.json({ ...cheque, status: 'FAILED', failureReason: 'Chèque sans provision', version: 1 }, { headers: { ETag: '"1"' } });
      }),
    );

    const confirmed = await client().confirmPaymentRequest(id, '"0"', 'REL-1');
    const rejected = await client().rejectPaymentRequest(id, '"0"', 'Chèque sans provision');
    const bare = await client().confirmPaymentRequest(id, '"0"');

    expect(confirmed.payment.confirmedBy).toBe('adm');
    expect(rejected.payment.failureReason).toBe('Chèque sans provision');
    expect(bare.etag).toBe('"1"');
    expect(bodies).toEqual([
      { path: `/api/v1/payment-requests/${id}/confirmation`, ifMatch: '"0"', body: { statementReference: 'REL-1' } },
      { path: `/api/v1/payment-requests/${id}/rejection`, ifMatch: '"0"', body: { reason: 'Chèque sans provision' } },
      { path: `/api/v1/payment-requests/${id}/confirmation`, ifMatch: '"0"', body: {} },
    ]);
  });

  it('valide_au_nom_d_un_autre_administrateur_avec_le_motif_et_le_code', async () => {
    const onBehalf: OnBehalf = { reason: 'Seul administrateur en poste cette semaine', code: '48213907' };
    const calls: { path: string; ifMatch: string | null; body: unknown }[] = [];
    const record = async (request: Request) =>
      calls.push({ path: new URL(request.url).pathname, ifMatch: request.headers.get('If-Match'), body: await request.json() });
    server.use(
      http.post(`${BASE}/api/v1/delegations/:id/:decision`, async ({ request }) => {
        await record(request);
        return HttpResponse.json({ id: 'd1', status: 'APPROVED', _links: { self: { href: '/api/v1/delegations/d1' } } });
      }),
      http.post(`${BASE}/api/v1/payment-requests/:id/:decision`, async ({ request }) => {
        await record(request);
        return HttpResponse.json({ id: 'p1', status: 'CONFIRMED', version: 1 }, { headers: { ETag: '"1"' } });
      }),
      http.post(`${BASE}/api/v1/cash-sessions/:id/approval`, async ({ request }) => {
        await record(request);
        return HttpResponse.json({ id: 'c1', status: 'APPROVED', version: 2 }, { headers: { ETag: '"2"' } });
      }),
    );

    await client().approveDelegation('d1', undefined, onBehalf);
    await client().rejectDelegation('d1', 'Remise trop large', onBehalf);
    await client().confirmPaymentRequest('p1', '"0"', undefined, onBehalf);
    await client().rejectPaymentRequest('p1', '"0"', 'Chèque sans provision', onBehalf);
    const approved = await client().approveCashSession('c1', '"1"', 'Écart nul.', onBehalf);

    expect(approved.etag).toBe('"2"');
    expect(calls).toEqual([
      { path: '/api/v1/delegations/d1/approve', ifMatch: null, body: { onBehalf } },
      { path: '/api/v1/delegations/d1/reject', ifMatch: null, body: { reason: 'Remise trop large', onBehalf } },
      { path: '/api/v1/payment-requests/p1/confirmation', ifMatch: '"0"', body: { onBehalf } },
      { path: '/api/v1/payment-requests/p1/rejection', ifMatch: '"0"', body: { reason: 'Chèque sans provision', onBehalf } },
      { path: '/api/v1/cash-sessions/c1/approval', ifMatch: '"1"', body: { comment: 'Écart nul.', onBehalf } },
    ]);
  });

  it('lit_le_dossier_de_preuve', async () => {
    const id = quoteFixture().id;
    const file: EvidenceFile = {
      subjectType: 'QUOTE',
      subjectId: id,
      steps: [
        {
          sequence: 1,
          occurredAt: '2027-01-11T09:00:00Z',
          step: 'DOCUMENTS_PRESENTED',
          actorName: 'agent',
          ip: '203.0.113.7',
          documents: [{ kind: 'QUOTE', title: 'Devis DEV-2027-000001 R1', sha256: 'a'.repeat(64) }],
          details: { partyName: 'Mamadou DIALLO' },
          hash: 'b'.repeat(64),
          seal: 'c2lnbmF0dXJl',
        },
      ],
      integrity: { verified: true },
      seal: { algorithm: 'Ed25519', keyId: '4f1c2a9b8e7d6c5b', publicKey: 'MCowBQYDK2VwAyEA' },
    };
    server.use(http.get(`${BASE}/api/v1/quotes/:id/evidence`, () => HttpResponse.json(file)));

    const read = await client().getQuoteEvidence(id);

    expect(read).toEqual(file);
    const step: EvidenceStep | undefined = read.steps[0];
    const document: EvidenceDocument | undefined = step?.documents[0];
    const integrity: EvidenceIntegrity = read.integrity;
    const channel: AcceptanceChannel = 'WHATSAPP';
    expect([document?.kind, integrity.verified, channel]).toEqual(['QUOTE', true, 'WHATSAPP']);
  });

  it('emet_un_contrat_et_telecharge_ses_documents', async () => {
    const quoteId = '0194b2c3-0000-7000-8000-0000000000d1';
    const id = '0194e5f6-0000-7000-8000-0000000000a1';
    const documentId = '0194e5f6-0000-7000-8000-0000000000b1';
    const amount = { amount: '162000', currency: 'GNF' };
    const invoice: PolicyInvoice = {
      id: '0194e5f6-0000-7000-8000-0000000000c1',
      number: 'QUI-2027-000001',
      kind: 'PREMIUM',
      instalment: 1,
      instalments: 1,
      dueDate: '2027-01-15',
      status: 'PAID',
      overdue: false,
      netPremium: { amount: '135000', currency: 'GNF' },
      policyFee: { amount: '2000', currency: 'GNF' },
      taxes: { amount: '24660', currency: 'GNF' },
      rounding: { amount: '340', currency: 'GNF' },
      total: amount,
      paymentReference: 'PAI-7K2M9QX4TB',
      paymentMethod: 'CASH',
      issuedAt: '2027-01-11T10:00:00Z',
      version: 1,
      _links: {
        self: { href: `/api/v1/policies/${id}/invoices/0194e5f6-0000-7000-8000-0000000000c1` },
        policy: { href: `/api/v1/policies/${id}` },
      },
    };
    const document: PolicyDocument = {
      id: documentId,
      kind: 'POLICY_SCHEDULE',
      fileName: 'POL-2027-000001-conditions-particulieres.pdf',
      mediaType: 'application/pdf',
      size: 4,
      sha256: '0'.repeat(64),
      createdAt: '2027-01-11T10:00:00Z',
      _links: { download: { href: `/api/v1/policies/${id}/documents/${documentId}` } },
    };
    const status: PolicyStatus = 'IN_FORCE';
    const policy: Policy = {
      id,
      number: 'POL-2027-000001',
      status,
      quote: { id: quoteId, reference: 'DEV-2027-000001 R1' },
      party: { id: '0194a1b2-0000-7000-8000-0000000000c1', displayName: 'Mamadou DIALLO' },
      product: { code: 'AUTO-PART-GN', name: 'Auto Particulier Guinée', version: '0.1' },
      plan: 'TIERS',
      options: [],
      inputs: {},
      startsAt: '2027-01-15T00:00:00Z',
      term: 1,
      termStartsOn: '2027-01-15',
      endsOn: '2028-01-14',
      termMonths: 12,
      total: amount,
      premium: { netPremium: invoice.netPremium, policyFee: invoice.policyFee, taxes: invoice.taxes, rounding: invoice.rounding, total: amount },
      issuedAt: '2027-01-11T10:00:00Z',
      issuedBy: 'agent',
      invoices: [invoice],
      documents: [document],
      version: 0,
      _links: {
        self: { href: `/api/v1/policies/${id}` },
        quote: { href: `/api/v1/quotes/${quoteId}` },
        party: { href: '/api/v1/parties/0194a1b2-0000-7000-8000-0000000000c1' },
      },
    };
    const summary: PolicySummary = {
      id,
      number: policy.number,
      status,
      quote: policy.quote,
      party: policy.party,
      product: policy.product,
      plan: 'TIERS',
      startsAt: policy.startsAt,
      endsOn: policy.endsOn,
      total: amount,
      issuedAt: policy.issuedAt,
      issuedBy: 'agent',
      _links: { self: { href: `/api/v1/policies/${id}` } },
    };
    const calls: { method: string; path: string; search: string; ifMatch: string | null; key: string | null; accept: string | null }[] =
      [];
    const record = (request: Request) => {
      const url = new URL(request.url);
      calls.push({
        method: request.method,
        path: url.pathname,
        search: url.search,
        ifMatch: request.headers.get('If-Match'),
        key: request.headers.get('Idempotency-Key'),
        accept: request.headers.get('Accept'),
      });
    };
    server.use(
      http.post(`${BASE}/api/v1/quotes/:id/bind`, ({ request }) => {
        record(request);
        return HttpResponse.json(policy, { status: 201, headers: { ETag: '"0"', Location: `/api/v1/policies/${id}` } });
      }),
      http.get(`${BASE}/api/v1/policies`, ({ request }) => {
        record(request);
        return HttpResponse.json({ items: [summary], nextCursor: null, _links: { self: { href: '/api/v1/policies' } } });
      }),
      http.get(`${BASE}/api/v1/policies/:id`, ({ request }) => {
        record(request);
        return HttpResponse.json(policy, { headers: { ETag: '"0"' } });
      }),
      http.get(`${BASE}/api/v1/policies/:id/documents/:documentId`, ({ request }) => {
        record(request);
        return new HttpResponse(new Uint8Array([37, 80, 68, 70]), {
          headers: { 'Content-Type': 'application/pdf', 'Content-Disposition': `attachment; filename="${document.fileName}"` },
        });
      }),
    );

    const bound = await client().bindQuote(quoteId, '"6"');
    const page = await client().listPolicies({ partyId: policy.party.id }, { limit: 20 });
    const read = await client().getPolicy(id);
    const pdf = await client().policyDocument(id, documentId);

    expect(bound.etag).toBe('"0"');
    expect(bound.policy.number).toBe('POL-2027-000001');
    expect(bound.policy.invoices[0]?.status).toBe('PAID');
    expect(page.items[0]?.number).toBe('POL-2027-000001');
    expect(read.policy.documents[0]?.kind).toBe('POLICY_SCHEDULE');
    expect(Array.from(new Uint8Array(await pdf.arrayBuffer()))).toEqual([37, 80, 68, 70]);
    expect(calls.map(({ key, ...call }) => ({ ...call, key: key === null ? null : 'set' }))).toEqual([
      { method: 'POST', path: `/api/v1/quotes/${quoteId}/bind`, search: '', ifMatch: '"6"', key: 'set', accept: 'application/json' },
      { method: 'GET', path: '/api/v1/policies', search: `?partyId=${policy.party.id}&limit=20`, ifMatch: null, key: null, accept: 'application/json' },
      { method: 'GET', path: `/api/v1/policies/${id}`, search: '', ifMatch: null, key: null, accept: 'application/json' },
      { method: 'GET', path: `/api/v1/policies/${id}/documents/${documentId}`, search: '', ifMatch: null, key: null, accept: 'application/pdf' },
    ]);
  });
  it('gere_le_contrat_resiliation_suspension_et_historique', async () => {
    const id = '0194e5f6-0000-7000-8000-0000000000a1';
    const simulation: PolicyCancellationSimulation = {
      effectiveOn: '2027-04-11',
      reason: 'VEHICLE_SOLD',
      refund: { amount: '100635', currency: 'GNF' },
      unexpiredDays: 279,
      termDays: 365,
      attestationRevokedFrom: '2027-04-11T00:00:00Z',
      statusAfter: 'CANCELLED',
      cancelledInvoices: 0,
    };
    const transaction: PolicyTransaction = {
      id: '0194e5f6-0000-7000-8000-0000000000e2',
      sequence: 2,
      type: 'CANCELLATION',
      effectiveOn: '2027-04-11',
      recordedAt: '2027-04-02T09:30:00Z',
      recordedBy: 'agent',
      reason: 'VEHICLE_SOLD',
      refund: { amount: '100635', currency: 'GNF' },
      endsOn: '2028-01-14',
      _links: { endorsement: { href: `/api/v1/policies/${id}/documents/0194e5f6-0000-7000-8000-0000000000b4` } },
    };
    const coverage: PolicyCoverage = {
      on: '2027-05-01',
      asOf: '2027-04-02T09:00:00Z',
      status: 'IN_FORCE',
      endsOn: '2028-01-14',
      periods: [{ status: 'IN_FORCE', from: '2027-01-15', through: '2028-01-14' }],
      _links: { self: { href: `/api/v1/policies/${id}/coverage` } },
    };
    const policy = { id, status: 'SUSPENDED', version: 1 } as unknown as Policy;
    const calls: { method: string; path: string; search: string; ifMatch: string | null; key: boolean; body: unknown }[] = [];
    const record = async (request: Request) => {
      const url = new URL(request.url);
      calls.push({
        method: request.method,
        path: url.pathname,
        search: url.search,
        ifMatch: request.headers.get('If-Match'),
        key: request.headers.get('Idempotency-Key') !== null,
        body: request.method === 'POST' ? await request.json() : null,
      });
    };
    server.use(
      http.get(`${BASE}/api/v1/policies/:id/transactions`, async ({ request }) => {
        await record(request);
        return HttpResponse.json({ items: [transaction], nextCursor: null, _links: { self: { href: '' } } });
      }),
      http.get(`${BASE}/api/v1/policies/:id/coverage`, async ({ request }) => {
        await record(request);
        return HttpResponse.json(coverage);
      }),
      http.post(`${BASE}/api/v1/policies/:id/cancellation-simulations`, async ({ request }) => {
        await record(request);
        return HttpResponse.json(simulation);
      }),
      ...['cancellations', 'suspensions', 'reinstatements'].map((action) =>
        http.post(`${BASE}/api/v1/policies/:id/${action}`, async ({ request }) => {
          await record(request);
          return HttpResponse.json(policy, { headers: { ETag: '"1"' } });
        }),
      ),
    );

    const history = await client().listPolicyTransactions(id, { limit: 50 });
    const covered = await client().getPolicyCoverage(id, { on: '2027-05-01', asOf: '2027-04-02T09:00:00Z' });
    const simulated = await client().simulatePolicyCancellation(id, { effectiveOn: '2027-04-11', reason: 'VEHICLE_SOLD' });
    const cancelled = await client().cancelPolicy(id, '"0"', { effectiveOn: '2027-04-11', reason: 'VEHICLE_SOLD', note: 'Vendu' });
    const suspended = await client().suspendPolicy(id, '"0"', { effectiveOn: '2027-03-01', reason: 'VEHICLE_IMMOBILISED' });
    const reinstated = await client().reinstatePolicy(id, '"1"', { effectiveOn: '2027-03-21', extendTerm: true });

    expect(history.items[0]?.reason).toBe('VEHICLE_SOLD');
    expect(covered.periods[0]?.through).toBe('2028-01-14');
    expect(simulated.refund.amount).toBe('100635');
    expect([cancelled.etag, suspended.etag, reinstated.etag]).toEqual(['"1"', '"1"', '"1"']);
    expect(reinstated.policy.status).toBe('SUSPENDED');
    const path = `/api/v1/policies/${id}`;
    expect(calls).toEqual([
      { method: 'GET', path: `${path}/transactions`, search: '?limit=50', ifMatch: null, key: false, body: null },
      {
        method: 'GET',
        path: `${path}/coverage`,
        search: '?on=2027-05-01&asOf=2027-04-02T09%3A00%3A00Z',
        ifMatch: null,
        key: false,
        body: null,
      },
      {
        method: 'POST',
        path: `${path}/cancellation-simulations`,
        search: '',
        ifMatch: null,
        key: true,
        body: { effectiveOn: '2027-04-11', reason: 'VEHICLE_SOLD' },
      },
      {
        method: 'POST',
        path: `${path}/cancellations`,
        search: '',
        ifMatch: '"0"',
        key: true,
        body: { effectiveOn: '2027-04-11', reason: 'VEHICLE_SOLD', note: 'Vendu' },
      },
      {
        method: 'POST',
        path: `${path}/suspensions`,
        search: '',
        ifMatch: '"0"',
        key: true,
        body: { effectiveOn: '2027-03-01', reason: 'VEHICLE_IMMOBILISED' },
      },
      {
        method: 'POST',
        path: `${path}/reinstatements`,
        search: '',
        ifMatch: '"1"',
        key: true,
        body: { effectiveOn: '2027-03-21', extendTerm: true },
      },
    ]);
  });
  it('annule_le_contrat_et_delivre_un_duplicata', async () => {
    const id = '0194e5f6-0000-7000-8000-0000000000a1';
    const simulation: PolicyAnnulmentSimulation = {
      reason: 'ISSUANCE_ERROR',
      refund: { amount: '142000', currency: 'GNF' },
      attestationRevokedAt: '2027-01-02T09:14:00Z',
      statusAfter: 'VOID',
      cancelledInvoices: 0,
    };
    const duplicate: PolicyTransaction = {
      id: '0194e5f6-0000-7000-8000-0000000000d2',
      sequence: 2,
      type: 'DUPLICATE',
      effectiveOn: '2027-01-02',
      recordedAt: '2027-01-02T09:14:00Z',
      recordedBy: 'agent',
      reason: 'LOST',
      duplicateOf: 'ATTESTATION',
      endsOn: '2027-12-31',
      _links: { document: { href: `/api/v1/policies/${id}/documents/0194e5f6-0000-7000-8000-0000000000d3` } },
    };
    const policy = { id, status: 'VOID', version: 1 } as unknown as Policy;
    const calls: { method: string; path: string; ifMatch: string | null; key: boolean; body: unknown }[] = [];
    const record = async (request: Request) => {
      calls.push({
        method: request.method,
        path: new URL(request.url).pathname,
        ifMatch: request.headers.get('If-Match'),
        key: request.headers.get('Idempotency-Key') !== null,
        body: await request.json(),
      });
    };
    server.use(
      http.post(`${BASE}/api/v1/policies/:id/annulment-simulations`, async ({ request }) => {
        await record(request);
        return HttpResponse.json(simulation);
      }),
      http.post(`${BASE}/api/v1/policies/:id/annulments`, async ({ request }) => {
        await record(request);
        return HttpResponse.json(policy, { headers: { ETag: '"1"' } });
      }),
      http.post(`${BASE}/api/v1/policies/:id/duplicates`, async ({ request }) => {
        await record(request);
        return HttpResponse.json(duplicate, { status: 201, headers: { Location: duplicate._links.document?.href ?? '' } });
      }),
    );

    const simulated = await client().simulatePolicyAnnulment(id, { reason: 'ISSUANCE_ERROR' });
    const annulled = await client().annulPolicy(id, '"0"', { reason: 'ISSUANCE_ERROR', note: 'Mauvais véhicule' });
    const issued = await client().issuePolicyDuplicate(id, { document: 'ATTESTATION', reason: 'LOST' });

    expect(simulated.refund.amount).toBe('142000');
    expect(annulled).toEqual({ policy, etag: '"1"' });
    expect(issued.duplicateOf).toBe('ATTESTATION');
    const path = `/api/v1/policies/${id}`;
    expect(calls).toEqual([
      { method: 'POST', path: `${path}/annulment-simulations`, ifMatch: null, key: true, body: { reason: 'ISSUANCE_ERROR' } },
      {
        method: 'POST',
        path: `${path}/annulments`,
        ifMatch: '"0"',
        key: true,
        body: { reason: 'ISSUANCE_ERROR', note: 'Mauvais véhicule' },
      },
      { method: 'POST', path: `${path}/duplicates`, ifMatch: null, key: true, body: { document: 'ATTESTATION', reason: 'LOST' } },
    ]);
  });
  it('simulatePolicyEndorsement_et_endorsePolicy_suivent_le_contrat', async () => {
    const id = '0194e5f6-0000-7000-8000-0000000000a1';
    const gnf = (amount: string) => ({ amount, currency: 'GNF' });
    const simulation = {
      effectiveOn: '2027-04-11',
      reason: 'RISK_CHANGE',
      changes: [{ question: 'puissanceFiscale', label: 'Puissance fiscale', before: 7, after: 9 }],
      planBefore: 'TIERS',
      planAfter: 'TIERS',
      optionsBefore: [],
      optionsAfter: [],
      annualPremiumBefore: gnf('118000'),
      annualPremiumAfter: gnf('177000'),
      premiumChange: {
        netPremium: gnf('37500'),
        policyFee: gnf('0'),
        taxes: gnf('6750'),
        rounding: gnf('-250'),
        total: gnf('44000'),
      },
      warnings: [],
      newAttestation: false,
    };
    const policy = { id, status: 'IN_FORCE', version: 1 } as unknown as Policy;
    const calls: { method: string; path: string; ifMatch: string | null; key: boolean; body: unknown }[] = [];
    const record = async (request: Request) => {
      calls.push({
        method: request.method,
        path: new URL(request.url).pathname,
        ifMatch: request.headers.get('If-Match'),
        key: request.headers.get('Idempotency-Key') !== null,
        body: await request.json(),
      });
    };
    server.use(
      http.post(`${BASE}/api/v1/policies/:id/endorsement-simulations`, async ({ request }) => {
        await record(request);
        return HttpResponse.json(simulation);
      }),
      http.post(`${BASE}/api/v1/policies/:id/endorsements`, async ({ request }) => {
        await record(request);
        return HttpResponse.json(policy, { headers: { ETag: '"1"' } });
      }),
    );
    const input = {
      effectiveOn: '2027-04-11',
      reason: 'RISK_CHANGE' as const,
      answers: { puissanceFiscale: 9 },
      note: 'Nouveau moteur',
    };

    const simulated = await client().simulatePolicyEndorsement(id, input);
    const endorsed = await client().endorsePolicy(id, '"0"', input);

    expect(simulated.premiumChange.total.amount).toBe('44000');
    expect(simulated.changes[0]?.label).toBe('Puissance fiscale');
    expect(endorsed).toEqual({ policy, etag: '"1"' });
    const path = `/api/v1/policies/${id}`;
    expect(calls).toEqual([
      { method: 'POST', path: `${path}/endorsement-simulations`, ifMatch: null, key: true, body: input },
      { method: 'POST', path: `${path}/endorsements`, ifMatch: '"0"', key: true, body: input },
    ]);
  });
  it('les_renouvellements_suivent_le_contrat', async () => {
    const id = '0194e5f6-0000-7000-8000-0000000000a1';
    const path = `/api/v1/policies/${id}`;
    const gnf = (amount: string) => ({ amount, currency: 'GNF' });
    const premium = {
      netPremium: gnf('135000'),
      policyFee: gnf('2000'),
      taxes: gnf('24660'),
      rounding: gnf('340'),
      total: gnf('162000'),
    };
    const simulation = {
      term: 2,
      mode: 'TACIT',
      startsOn: '2028-01-15',
      endsOn: '2029-01-14',
      versionBefore: '0.1',
      versionAfter: '0.1',
      premiumBefore: gnf('162000'),
      premiumAfter: gnf('162000'),
      premium,
      changes: [{ question: 'usage', label: 'Usage du véhicule', before: 'PRIVE', after: 'PROFESSIONNEL' }],
      warnings: [],
    };
    const renewal = {
      id: '0194e5f6-0000-7000-8000-0000000000e1',
      term: 2,
      state: 'PROPOSED',
      mode: 'TACIT',
      startsOn: '2028-01-15',
      endsOn: '2029-01-14',
      versionNumber: '0.1',
      plan: 'TIERS',
      options: [],
      changes: [],
      total: gnf('162000'),
      premium,
      preparedAt: '2027-12-15T09:00:00Z',
      preparedBy: 'agent',
      _links: { self: { href: `${path}/renewal` }, policy: { href: path } },
    };
    const page = {
      items: [
        {
          id,
          number: 'POL-2027-000001',
          status: 'IN_FORCE',
          party: { id: '0194a1b2-0000-7000-8000-0000000000c1', displayName: 'Mamadou DIALLO' },
          product: { code: 'AUTO-PART-GN', name: 'Auto Particulier Guinée', version: '0.1' },
          plan: 'TIERS',
          term: 1,
          termStartsOn: '2027-01-15',
          endsOn: '2028-01-14',
          daysLeft: 21,
          total: gnf('162000'),
          _links: { self: { href: path } },
        },
      ],
      nextCursor: null,
      _links: { self: { href: '/api/v1/renewals?limit=20' } },
    };
    const policy = { id, status: 'IN_FORCE', version: 2 } as unknown as Policy;
    let proposed = false;
    const calls: { method: string; path: string; search: string; ifMatch: string | null; key: boolean; body: unknown }[] =
      [];
    const record = async (request: Request) => {
      const url = new URL(request.url);
      calls.push({
        method: request.method,
        path: url.pathname,
        search: url.search,
        ifMatch: request.headers.get('If-Match'),
        key: request.headers.get('Idempotency-Key') !== null,
        body: request.method === 'GET' ? null : await request.json(),
      });
    };
    server.use(
      http.post(`${BASE}/api/v1/policies/:id/renewal-simulations`, async ({ request }) => {
        await record(request);
        return HttpResponse.json(simulation);
      }),
      http.get(`${BASE}/api/v1/policies/:id/renewal`, async ({ request }) => {
        await record(request);
        return proposed
          ? HttpResponse.json(renewal)
          : HttpResponse.json(
              { type: 'about:blank', title: 'Ressource introuvable', status: 404, code: 'RESOURCE_NOT_FOUND' },
              { status: 404, headers: { 'Content-Type': 'application/problem+json' } },
            );
      }),
      http.post(`${BASE}/api/v1/policies/:id/renewals`, async ({ request }) => {
        await record(request);
        proposed = true;
        return HttpResponse.json(renewal, { headers: { ETag: '"1"' } });
      }),
      http.post(`${BASE}/api/v1/policies/:id/non-renewal`, async ({ request }) => {
        await record(request);
        return HttpResponse.json(policy, { headers: { ETag: '"2"' } });
      }),
      http.get(`${BASE}/api/v1/renewals`, async ({ request }) => {
        await record(request);
        return HttpResponse.json(page);
      }),
    );

    const simulated = await client().simulatePolicyRenewal(id, { answers: { usage: 'PROFESSIONNEL' } });
    const before = await client().getPolicyRenewal(id);
    const prepared = await client().preparePolicyRenewal(id, '"0"', { note: 'Proposé par téléphone' });
    const after = await client().getPolicyRenewal(id);
    const declined = await client().declinePolicyRenewal(id, '"1"', { reason: 'INSURED_REQUEST', note: 'Vend le véhicule' });
    const portfolio = await client().listRenewals({ limit: 20 });

    expect(simulated.mode).toBe('TACIT');
    expect(simulated.changes[0]?.label).toBe('Usage du véhicule');
    expect(before).toBeNull();
    expect(prepared).toEqual({ renewal, etag: '"1"' });
    expect(after?.state).toBe('PROPOSED');
    expect(declined).toEqual({ policy, etag: '"2"' });
    expect(portfolio.items[0]?.daysLeft).toBe(21);
    expect(calls).toEqual([
      {
        method: 'POST',
        path: `${path}/renewal-simulations`,
        search: '',
        ifMatch: null,
        key: true,
        body: { answers: { usage: 'PROFESSIONNEL' } },
      },
      { method: 'GET', path: `${path}/renewal`, search: '', ifMatch: null, key: false, body: null },
      {
        method: 'POST',
        path: `${path}/renewals`,
        search: '',
        ifMatch: '"0"',
        key: true,
        body: { note: 'Proposé par téléphone' },
      },
      { method: 'GET', path: `${path}/renewal`, search: '', ifMatch: null, key: false, body: null },
      {
        method: 'POST',
        path: `${path}/non-renewal`,
        search: '',
        ifMatch: '"1"',
        key: true,
        body: { reason: 'INSURED_REQUEST', note: 'Vend le véhicule' },
      },
      { method: 'GET', path: '/api/v1/renewals', search: '?limit=20', ifMatch: null, key: false, body: null },
    ]);
  });
  it('lit_une_quittance_paie_une_echeance_et_enregistre_un_remboursement', async () => {
    const policyId = '0194e5f6-0000-7000-8000-0000000000a1';
    const invoiceId = '0194e5f6-0000-7000-8000-0000000000c2';
    const path = `/api/v1/policies/${policyId}/invoices/${invoiceId}`;
    const gnf = (amount: string) => ({ amount, currency: 'GNF' });
    const invoice: PolicyInvoice = {
      id: invoiceId,
      number: 'QUI-2027-000005',
      kind: 'REFUND',
      dueDate: '2027-01-18',
      status: 'ISSUED',
      overdue: false,
      netPremium: gnf('135000'),
      policyFee: gnf('2000'),
      taxes: gnf('24660'),
      rounding: gnf('340'),
      total: gnf('162000'),
      refundOf: 'ANNULMENT',
      issuedAt: '2027-01-18T15:30:00Z',
      version: 0,
      payments: [],
      _links: { self: { href: path }, policy: { href: `/api/v1/policies/${policyId}` } },
    };
    const refunded: PolicyInvoice = {
      ...invoice,
      status: 'REFUNDED',
      refundMethod: 'BANK_TRANSFER',
      refundReference: 'VIR-REMB-0042',
      refundedAt: '2027-01-20T11:02:00Z',
      refundedBy: 'adm',
      version: 1,
    };
    const calls: { method: string; path: string; ifMatch: string | null; key: boolean; body: unknown }[] = [];
    server.use(
      http.get(`${BASE}${path}`, ({ request }) => {
        calls.push({ method: 'GET', path: new URL(request.url).pathname, ifMatch: null, key: false, body: null });
        return HttpResponse.json(invoice, { headers: { ETag: '"0"' } });
      }),
      http.post(`${BASE}${path}/refund`, async ({ request }) => {
        calls.push({
          method: 'POST',
          path: new URL(request.url).pathname,
          ifMatch: request.headers.get('If-Match'),
          key: request.headers.get('Idempotency-Key') !== null,
          body: await request.json(),
        });
        return HttpResponse.json(refunded, { headers: { ETag: '"1"' } });
      }),
      http.post(`${BASE}/api/v1/payment-requests`, async ({ request }) => {
        calls.push({
          method: 'POST',
          path: new URL(request.url).pathname,
          ifMatch: null,
          key: request.headers.get('Idempotency-Key') !== null,
          body: await request.json(),
        });
        return HttpResponse.json(
          { id: 'p1', subjectType: 'INVOICE', invoice: { id: invoiceId, number: 'QUI-2027-000002' } },
          { status: 201, headers: { ETag: '"0"' } },
        );
      }),
    );

    const read = await client().getPolicyInvoice(policyId, invoiceId);
    const done = await client().recordInvoiceRefund(policyId, invoiceId, '"0"', {
      method: 'BANK_TRANSFER',
      reference: 'VIR-REMB-0042',
    });
    const paid = await client().requestPayment({ invoiceId, method: 'CASH', payerName: 'Mamadou Diallo' });

    expect(read).toEqual({ invoice, etag: '"0"' });
    expect(done).toEqual({ invoice: refunded, etag: '"1"' });
    expect(paid.payment.subjectType).toBe('INVOICE');
    expect(paid.payment.invoice?.number).toBe('QUI-2027-000002');
    expect(calls).toEqual([
      { method: 'GET', path, ifMatch: null, key: false, body: null },
      {
        method: 'POST',
        path: `${path}/refund`,
        ifMatch: '"0"',
        key: true,
        body: { method: 'BANK_TRANSFER', reference: 'VIR-REMB-0042' },
      },
      {
        method: 'POST',
        path: '/api/v1/payment-requests',
        ifMatch: null,
        key: true,
        body: { invoiceId, method: 'CASH', payerName: 'Mamadou Diallo' },
      },
    ]);
  });
  it('lit_et_revoque_l_attestation', async () => {
    const policyId = '0194e5f6-0000-7000-8000-0000000000a1';
    const id = '0194f7a8-0000-7000-8000-0000000000a1';
    const url = `http://localhost:8080/verify/attestations/${id}?s=q3J9cT0pXnV2a1R4eWlQZw`;
    const status: AttestationStatus = 'VALID';
    const attestation: Attestation = {
      id,
      number: 'ATT-2027-000001',
      status,
      policy: { id: policyId, number: 'POL-2027-000001' },
      holder: 'Mamadou DIALLO',
      plate: 'RC-4521-AB',
      product: 'Auto Particulier Guinée',
      startsAt: '2027-01-15T00:00:00Z',
      endsOn: '2028-01-14',
      insurer: 'SkyRocket Guinée',
      issuedAt: '2027-01-11T10:00:00Z',
      issuedBy: 'agent',
      verificationUrl: url,
      version: 0,
      _links: {
        self: { href: `/api/v1/attestations/${id}` },
        policy: { href: `/api/v1/policies/${policyId}` },
        verification: { href: url },
        revoke: { href: `/api/v1/attestations/${id}/revocation` },
      },
    };
    const revoked: Attestation = {
      ...attestation,
      status: 'REVOKED',
      revokedAt: '2027-01-12T08:30:00Z',
      revokedBy: 'adm',
      revocationReason: 'Émise sur le mauvais véhicule',
      version: 1,
      _links: { self: attestation._links.self, policy: attestation._links.policy, verification: attestation._links.verification },
    };
    const calls: { method: string; path: string; ifMatch: string | null; key: string | null; body: unknown }[] = [];
    const record = async (request: Request) => {
      const url = new URL(request.url);
      calls.push({
        method: request.method,
        path: url.pathname,
        ifMatch: request.headers.get('If-Match'),
        key: request.headers.get('Idempotency-Key') === null ? null : 'set',
        body: request.method === 'POST' ? await request.json() : null,
      });
    };
    server.use(
      http.get(`${BASE}/api/v1/policies/:id/attestation`, async ({ request }) => {
        await record(request);
        return HttpResponse.json(attestation, { headers: { ETag: '"0"' } });
      }),
      http.get(`${BASE}/api/v1/attestations/:id`, async ({ request }) => {
        await record(request);
        return HttpResponse.json(attestation, { headers: { ETag: '"0"' } });
      }),
      http.post(`${BASE}/api/v1/attestations/:id/revocation`, async ({ request }) => {
        await record(request);
        return HttpResponse.json(revoked, { headers: { ETag: '"1"' } });
      }),
    );

    const ofPolicy = await client().getPolicyAttestation(policyId);
    const read = await client().getAttestation(id);
    const done = await client().revokeAttestation(id, '"0"', 'Émise sur le mauvais véhicule');

    expect(ofPolicy).toEqual({ attestation, etag: '"0"' });
    expect(read.attestation.verificationUrl).toBe(url);
    expect(done.etag).toBe('"1"');
    expect(done.attestation.status).toBe('REVOKED');
    expect(calls).toEqual([
      { method: 'GET', path: `/api/v1/policies/${policyId}/attestation`, ifMatch: null, key: null, body: null },
      { method: 'GET', path: `/api/v1/attestations/${id}`, ifMatch: null, key: null, body: null },
      {
        method: 'POST',
        path: `/api/v1/attestations/${id}/revocation`,
        ifMatch: '"0"',
        key: 'set',
        body: { reason: 'Émise sur le mauvais véhicule' },
      },
    ]);
  });
});

describe('pièces du dossier', () => {
  it('depose_lit_et_decide_une_piece', async () => {
    const client = createApiClient({ baseUrl: BASE, getAccessToken: async () => 't', locale: 'fr' });
    const quoteId = '0194e1c2-0000-7000-8000-0000000000a1';
    const pieceId = '0194e9d1-0000-7000-8000-0000000000b1';
    const self = `/api/v1/quotes/${quoteId}/documents/${pieceId}`;
    const piece: DocumentPiece = {
      id: pieceId,
      type: 'IDENTITY',
      label: "Pièce d'identité",
      status: 'TO_REVIEW',
      fileName: 'cni.jpg',
      mediaType: 'image/jpeg',
      size: 4,
      uploadedAt: '2026-12-25T09:12:04Z',
      uploadedBy: 'agent',
      checks: [{ code: 'CONSENT', outcome: 'FAILED', message: 'Sans consentement' }],
      fields: [],
      version: 1,
      _links: { self: { href: self }, decide: { href: `${self}/decision` } },
    };
    const documents: QuoteDocuments = {
      policy: { code: 'AUTO-PART-GN', version: '2026.1' },
      complete: false,
      requirements: [{ type: 'IDENTITY', label: "Pièce d'identité", required: true, piece }],
    };
    const seen: { method: string; path: string; ifMatch: string | null; key: string | null; type: string | null; file: string | null; body: unknown }[] = [];
    server.use(
      http.get(`${BASE}/api/v1/quotes/:id/documents`, ({ request }) => {
        seen.push({ method: 'GET', path: new URL(request.url).pathname, ifMatch: null, key: null, type: null, file: null, body: null });
        return HttpResponse.json(documents);
      }),
      http.post(`${BASE}/api/v1/quotes/:id/documents`, async ({ request }) => {
        const form = await request.formData();
        const file = form.get('file') as File;
        seen.push({
          method: 'POST',
          path: new URL(request.url).pathname,
          ifMatch: request.headers.get('If-Match'),
          key: request.headers.get('Idempotency-Key') === null ? null : 'set',
          type: form.get('type') as string,
          file: `${file.name} ${file.type} ${file.size}`,
          body: null,
        });
        return HttpResponse.json({ ...piece, status: 'PENDING', version: 0 }, { status: 202, headers: { ETag: '"0"', Location: self } });
      }),
      http.get(`${BASE}/api/v1/quotes/:id/documents/:pieceId`, () => HttpResponse.json(piece, { headers: { ETag: '"1"' } })),
      http.post(`${BASE}/api/v1/quotes/:id/documents/:pieceId/decision`, async ({ request }) => {
        seen.push({
          method: 'POST',
          path: new URL(request.url).pathname,
          ifMatch: request.headers.get('If-Match'),
          key: request.headers.get('Idempotency-Key') === null ? null : 'set',
          type: null,
          file: null,
          body: await request.json(),
        });
        return HttpResponse.json({ ...piece, status: 'VALIDATED', version: 2, _links: { self: { href: self } } }, { headers: { ETag: '"2"' } });
      }),
    );

    const listed = await client.getQuoteDocuments(quoteId);
    const uploaded = await client.uploadQuoteDocument(quoteId, 'IDENTITY', new Blob([new Uint8Array([1, 2, 3, 4])], { type: 'image/jpeg' }), 'cni.jpg');
    const read = await client.getQuoteDocument(quoteId, pieceId);
    const decided = await client.decideQuoteDocument(quoteId, pieceId, read.etag, 'VALIDATED', 'Vérifiée sur original');

    expect(listed.requirements[0]?.piece?.status).toBe('TO_REVIEW');
    expect(uploaded).toEqual({ piece: { ...piece, status: 'PENDING', version: 0 }, etag: '"0"' });
    expect(read.etag).toBe('"1"');
    expect(decided.piece.status).toBe('VALIDATED');
    expect(decided.etag).toBe('"2"');
    expect(seen).toEqual([
      { method: 'GET', path: `/api/v1/quotes/${quoteId}/documents`, ifMatch: null, key: null, type: null, file: null, body: null },
      { method: 'POST', path: `/api/v1/quotes/${quoteId}/documents`, ifMatch: null, key: 'set', type: 'IDENTITY', file: 'cni.jpg image/jpeg 4', body: null },
      {
        method: 'POST',
        path: `${self}/decision`,
        ifMatch: '"1"',
        key: 'set',
        type: null,
        file: null,
        body: { decision: 'VALIDATED', reason: 'Vérifiée sur original' },
      },
    ]);
  });
});

describe('console de revue des pièces', () => {
  const quoteId = '0194e1c2-0000-7000-8000-0000000000a1';
  const pieceId = '0194e9d1-0000-7000-8000-0000000000b1';
  const self = `/api/v1/quotes/${quoteId}/documents/${pieceId}`;
  const client = () => createApiClient({ baseUrl: BASE, getAccessToken: async () => 't', locale: 'fr' });
  const review: DocumentReview = {
    pieceId,
    quoteId,
    quoteReference: 'DEV-2026-000001-1',
    partyName: 'DIALLO Mamadou',
    type: 'VEHICLE_REGISTRATION',
    label: 'Carte grise',
    status: 'TO_REVIEW',
    instruction: 'Le VIN lu ne correspond pas au devis.',
    uploadedAt: '2026-12-26T09:00:00Z',
    queuedAt: '2026-12-26T09:00:05Z',
    dueAt: '2026-12-29T09:00:05Z',
    overdue: false,
    _links: {
      self: { href: self },
      image: { href: `${self}/image` },
      review: { href: `/revue-pieces/devis/${quoteId}/pieces/${pieceId}` },
    },
  };

  it('lit_l_historique_des_messages_d_un_client_et_envoie_le_canal_prefere', async () => {
    const party: Party = partyFixture();
    const queries: string[] = [];
    let sent: unknown;
    const message: PartyMessage = {
      id: '0194f0a1-0000-7000-8000-0000000000d2',
      channel: 'WHATSAPP',
      template: 'QUOTE_ISSUED',
      purpose: 'CLIENT_NOTIFICATION',
      status: 'DELIVERED',
      recipient: '•••••••••3456',
      text: 'SkyRocket : votre devis est prêt.',
      createdAt: '2026-12-26T09:00:00Z',
    };
    server.use(
      http.get(`${BASE}/api/v1/parties/:id/messages`, ({ request }) => {
        queries.push(new URL(request.url).search);
        return HttpResponse.json({ items: [message], nextCursor: null, _links: { self: { href: '/' } } });
      }),
      http.put(`${BASE}/api/v1/parties/:id`, async ({ request }) => {
        sent = await request.json();
        return HttpResponse.json({ ...party, preferredChannel: 'SMS' }, { headers: { ETag: '"1"' } });
      }),
    );

    const page = await client().listPartyMessages(party.id, { limit: 10, cursor: 'abc' });
    await client().listPartyMessages(party.id);
    const updated = await client().updateParty(
      party.id,
      { kind: 'PERSON', contacts: [{ kind: 'PHONE', value: '622 12 34 56' }], preferredChannel: 'SMS' },
      '"0"',
    );

    expect(page.items[0]?.recipient).toBe('•••••••••3456');
    expect(queries).toEqual(['?cursor=abc&limit=10', '']);
    expect(sent).toMatchObject({ preferredChannel: 'SMS' });
    expect(updated.party.preferredChannel).toBe('SMS');
  });

  it('lit_la_file_de_revue', async () => {
    const queries: string[] = [];
    server.use(
      http.get(`${BASE}/api/v1/document-reviews`, ({ request }) => {
        queries.push(new URL(request.url).search);
        return HttpResponse.json({ items: [review], nextCursor: null });
      }),
    );

    const page = await client().listDocumentReviews('AUDIT', { limit: 20 });
    await client().listDocumentReviews();

    expect(page.items[0]?.partyName).toBe('DIALLO Mamadou');
    expect(queries).toEqual(['?kind=AUDIT&limit=20', '']);
  });

  it('lit_l_image_en_blob', async () => {
    let accept: string | null = null;
    server.use(
      http.get(`${BASE}${self}/image`, ({ request }) => {
        accept = request.headers.get('Accept');
        return new HttpResponse(new Uint8Array([0xff, 0xd8, 0xff]), { headers: { 'Content-Type': 'image/jpeg' } });
      }),
    );

    const image = await client().getQuoteDocumentImage(quoteId, pieceId);

    expect(accept).toBe('image/jpeg');
    expect(image.size).toBe(3);
  });

  it('verifie_une_correction', async () => {
    const bodies: unknown[] = [];
    const keys: (string | null)[] = [];
    const preview: CheckPreview = { status: 'VALIDATED', checks: [{ code: 'VIN', outcome: 'PASSED' }] };
    server.use(
      http.post(`${BASE}${self}/checks`, async ({ request }) => {
        bodies.push(await request.json());
        keys.push(request.headers.get('Idempotency-Key') === null ? null : 'set');
        return HttpResponse.json(preview);
      }),
      http.post(`${BASE}${self}/decision`, async ({ request }) => {
        bodies.push(await request.json());
        return HttpResponse.json({ id: pieceId, version: 2 }, { headers: { ETag: '"2"' } });
      }),
    );

    const checked = await client().checkQuoteDocument(quoteId, pieceId, { vin: 'VF1RFB00X56789012' });
    await client().decideQuoteDocument(quoteId, pieceId, '"1"', 'VALIDATED', 'VIN relu', { vin: 'VF1RFB00X56789012' });

    expect(checked).toEqual(preview);
    expect(keys).toEqual(['set']);
    expect(bodies).toEqual([
      { corrections: { vin: 'VF1RFB00X56789012' } },
      { decision: 'VALIDATED', reason: 'VIN relu', corrections: { vin: 'VF1RFB00X56789012' } },
    ]);
  });

  it('audite_une_piece', async () => {
    const seen: { ifMatch: string | null; body: unknown }[] = [];
    const audit: PieceAudit = { status: 'OVERTURNED', reason: 'Photo d’une autre personne', auditedBy: 'agent', afterIssue: false };
    server.use(
      http.post(`${BASE}${self}/audit`, async ({ request }) => {
        seen.push({ ifMatch: request.headers.get('If-Match'), body: await request.json() });
        return HttpResponse.json({ id: pieceId, status: 'REJECTED', audit, version: 2 }, { headers: { ETag: '"2"' } });
      }),
    );

    const audited = await client().auditQuoteDocument(quoteId, pieceId, '"1"', 'OVERTURNED', 'Photo d’une autre personne');

    expect(audited.piece.audit).toEqual(audit);
    expect(audited.etag).toBe('"2"');
    expect(seen).toEqual([{ ifMatch: '"1"', body: { outcome: 'OVERTURNED', reason: 'Photo d’une autre personne' } }]);
  });
});

describe('impayés', () => {
  const client = () => createApiClient({ baseUrl: BASE, getAccessToken: async () => 'jeton', locale: 'fr' });

  it('listReceivables_passe_le_curseur', async () => {
    const searches: string[] = [];
    const receivables: ReceivablePage = {
      items: [
        {
          invoice: { id: '0194e5f6-0000-7000-8000-0000000000c2', number: 'QUI-2027-000002', instalment: 2, instalments: 4 },
          policy: { id: '0194e5f6-0000-7000-8000-0000000000a1', number: 'POL-2027-000001', status: 'IN_FORCE' },
          party: { id: '0194a1b2-0000-7000-8000-0000000000c1', displayName: 'Mamadou DIALLO' },
          dueDate: '2027-04-15',
          daysOverdue: 12,
          total: { amount: '40000', currency: 'GNF' },
          stage: 'FORMAL_NOTICE',
          nextStep: 'SUSPENSION',
          nextStepOn: '2027-05-25',
          _links: {
            self: { href: '/api/v1/policies/0194e5f6-0000-7000-8000-0000000000a1/invoices/0194e5f6-0000-7000-8000-0000000000c2' },
            policy: { href: '/api/v1/policies/0194e5f6-0000-7000-8000-0000000000a1' },
          },
        },
      ],
      nextCursor: 'c2',
      _links: { self: { href: '/api/v1/receivables' }, next: { href: '/api/v1/receivables?cursor=c2' } },
    };
    server.use(
      http.get(`${BASE}/api/v1/receivables`, ({ request }) => {
        searches.push(new URL(request.url).search);
        return HttpResponse.json(receivables);
      }),
    );

    const first = await client().listReceivables({ limit: 50 });
    await client().listReceivables({ cursor: first.nextCursor ?? '', limit: 50 });

    expect(first.items[0]?.stage).toBe('FORMAL_NOTICE');
    expect(first.items[0]?.nextStep).toBe('SUSPENSION');
    expect(searches).toEqual(['?limit=50', '?cursor=c2&limit=50']);
  });
});

describe('commissions', () => {
  const client = () => createApiClient({ baseUrl: BASE, getAccessToken: async () => 'jeton', locale: 'fr' });
  const line = {
    id: '0194e5f6-0000-7000-8000-0000000000d1',
    policy: { id: '0194e5f6-0000-7000-8000-0000000000a1', number: 'POL-2027-000001' },
    invoice: { id: '0194e5f6-0000-7000-8000-0000000000c1', number: 'QUI-2027-000001' },
    intermediary: { code: 'AG-KALOUM', name: 'Agence générale Kaloum' },
    channel: 'GENERAL_AGENT' as const,
    base: { amount: '33750', currency: 'GNF' },
    rate: '11.2500',
    amount: { amount: '3797', currency: 'GNF' },
    status: 'ACQUIRED' as const,
    acquisition: 'COLLECTION' as const,
    acquiredOn: '2027-01-11',
  };

  it('getPolicyCommissions_lit_les_lignes_du_contrat', async () => {
    const paths: string[] = [];
    const commissions: PolicyCommissions = {
      items: [line],
      _links: { self: { href: '/api/v1/policies/0194e5f6-0000-7000-8000-0000000000a1/commissions' } },
    };
    server.use(
      http.get(`${BASE}/api/v1/policies/:id/commissions`, ({ request }) => {
        paths.push(new URL(request.url).pathname);
        return HttpResponse.json(commissions);
      }),
    );

    const read = await client().getPolicyCommissions('0194e5f6-0000-7000-8000-0000000000a1');

    expect(paths).toEqual(['/api/v1/policies/0194e5f6-0000-7000-8000-0000000000a1/commissions']);
    expect(read.items[0]?.rate).toBe('11.2500');
    expect(read.items[0]?.intermediary.name).toBe('Agence générale Kaloum');
  });

  it('getCommissionStatement_passe_la_periode_et_l_organisation', async () => {
    const searches: string[] = [];
    const statement: CommissionStatement = {
      organization: { code: 'AG-KALOUM', name: 'Agence générale Kaloum', kind: 'GENERAL_AGENT' },
      period: '2027-01',
      lines: [line],
      totals: [{ amount: '3797', currency: 'GNF' }],
      _links: { self: { href: '/api/v1/commission-statements?period=2027-01&organization=AG-KALOUM' } },
    };
    server.use(
      http.get(`${BASE}/api/v1/commission-statements`, ({ request }) => {
        searches.push(new URL(request.url).search);
        return HttpResponse.json(statement);
      }),
    );

    const read = await client().getCommissionStatement({ period: '2027-01', organization: 'AG-KALOUM' });
    await client().getCommissionStatement();

    expect(searches).toEqual(['?period=2027-01&organization=AG-KALOUM', '']);
    expect(read.totals[0]?.amount).toBe('3797');
    expect(read.organization.kind).toBe('GENERAL_AGENT');
  });

  it('declare_lit_liste_ouvre_et_refuse_un_sinistre', async () => {
    const id = '0194e5f6-0000-7000-8000-000000000101';
    const claim: Claim = {
      id,
      number: 'SIN-2027-000001',
      status: 'COVERAGE_REVIEW',
      policy: { id: 'p1', number: 'POL-2027-000001' },
      party: { id: 'c1', name: 'Mamadou Diallo' },
      product: { code: 'AUTO-PART-GN', version: '0.1' },
      nature: 'COLLISION',
      natureLabel: 'Collision, accident',
      occurredAt: '2027-01-20T16:30:00Z',
      declaredAt: '2027-01-21T09:00:00Z',
      declaredBy: 'agent',
      channel: 'BACK_OFFICE',
      place: 'Carrefour de la Tannerie, Conakry',
      circumstances: 'Choc arrière au feu rouge.',
      amicableReport: true,
      thirdParties: [],
      victims: [],
      witnesses: [],
      checks: [{ code: 'EARLY_CLAIM', outcome: 'WARNING', message: 'Sinistre précoce.' }],
      version: 0,
      _links: { self: { href: `/api/v1/claims/${id}` }, policy: { href: '/api/v1/policies/p1' } },
    };
    const calls: { method: string; path: string; search: string; ifMatch: string | null; key: string | null; body: unknown }[] = [];
    const record = async (request: Request) => {
      const url = new URL(request.url);
      calls.push({
        method: request.method,
        path: url.pathname,
        search: url.search,
        ifMatch: request.headers.get('If-Match'),
        key: request.headers.get('Idempotency-Key'),
        body: request.method === 'POST' ? await request.json() : undefined,
      });
    };
    server.use(
      http.post(`${BASE}/api/v1/claims`, async ({ request }) => {
        await record(request);
        return HttpResponse.json(claim, { status: 201, headers: { ETag: '"0"' } });
      }),
      http.get(`${BASE}/api/v1/claims`, async ({ request }) => {
        await record(request);
        return HttpResponse.json({ items: [claim], nextCursor: null, _links: { self: { href: '/api/v1/claims' } } });
      }),
      http.get(`${BASE}/api/v1/claims/:id`, async ({ request }) => {
        await record(request);
        return HttpResponse.json({ ...claim, history: [] }, { headers: { ETag: '"0"' } });
      }),
      http.post(`${BASE}/api/v1/claims/:id/opening`, async ({ request }) => {
        await record(request);
        return HttpResponse.json({ ...claim, status: 'OPEN', version: 1 }, { headers: { ETag: '"1"' } });
      }),
      http.post(`${BASE}/api/v1/claims/:id/rejection`, async ({ request }) => {
        await record(request);
        return HttpResponse.json({ ...claim, status: 'REJECTED', version: 1 }, { headers: { ETag: '"1"' } });
      }),
    );
    const input: ClaimDeclarationInput = {
      policyId: 'p1',
      occurredAt: '2027-01-20T16:30:00Z',
      place: 'Carrefour de la Tannerie, Conakry',
      nature: 'COLLISION',
      circumstances: 'Choc arrière au feu rouge.',
      amicableReport: true,
    };

    const declared = await client().declareClaim(input, 'cle-1');
    const page = await client().listClaims({ status: 'COVERAGE_REVIEW', policyId: 'p1', number: 'sin-2027-000001' }, { limit: 10 });
    const read = await client().getClaim(id);
    const opened = await client().openClaim(id, read.etag, { reason: 'Vérifié par téléphone.' });
    const bare = await client().openClaim(id, read.etag);
    const rejected = await client().rejectClaim(id, read.etag, { reason: 'NOT_COVERED', motive: 'Vol non souscrit.' });

    expect(declared.etag).toBe('"0"');
    expect(declared.claim.number).toBe('SIN-2027-000001');
    expect(page.items[0]?.checks[0]?.outcome).toBe('WARNING');
    expect(read.claim.history).toEqual([]);
    expect(opened.claim.status).toBe('OPEN');
    expect(bare.etag).toBe('"1"');
    expect(rejected.claim.status).toBe('REJECTED');
    expect(calls.map(({ key, ...call }) => ({ ...call, keyed: key !== null }))).toEqual([
      { method: 'POST', path: '/api/v1/claims', search: '', ifMatch: null, keyed: true, body: input },
      {
        method: 'GET',
        path: '/api/v1/claims',
        search: '?status=COVERAGE_REVIEW&policyId=p1&number=sin-2027-000001&limit=10',
        ifMatch: null,
        keyed: false,
        body: undefined,
      },
      { method: 'GET', path: `/api/v1/claims/${id}`, search: '', ifMatch: null, keyed: false, body: undefined },
      {
        method: 'POST',
        path: `/api/v1/claims/${id}/opening`,
        search: '',
        ifMatch: '"0"',
        keyed: true,
        body: { reason: 'Vérifié par téléphone.' },
      },
      { method: 'POST', path: `/api/v1/claims/${id}/opening`, search: '', ifMatch: '"0"', keyed: true, body: {} },
      {
        method: 'POST',
        path: `/api/v1/claims/${id}/rejection`,
        search: '',
        ifMatch: '"0"',
        keyed: true,
        body: { reason: 'NOT_COVERED', motive: 'Vol non souscrit.' },
      },
    ]);
    expect(calls[0]?.key).toBe('cle-1');
  });
});
