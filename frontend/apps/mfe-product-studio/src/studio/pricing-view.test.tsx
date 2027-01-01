import type { ChecksReport, Problem, ProductDefinition, SimulationResult, TestResults } from '@skyrocket/api-client';
import { studioVersion } from '@skyrocket/api-client/testing';
import { screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';
import { setupServer } from 'msw/node';
import { afterAll, afterEach, beforeAll, describe, expect, it } from 'vitest';
import { API, GUINEA_PACK, packHandler, renderStudio, VERSION_PATH } from './test-utils';

/** Le pack de développement est servi par défaut ; un test peut le remplacer (404, URL lues). */
const server = setupServer(packHandler());
beforeAll(() => server.listen({ onUnhandledFrame: 'error' }));
afterEach(() => server.resetHandlers());
afterAll(() => server.close());

const PAGE = '/produits/atelier/AUTO-TEST-GN/1.0';

/** Espaces insécables des nombres formatés remplacés par des espaces simples. */
function text(element: Element): string {
  return (element.textContent ?? '').replace(/[\u00a0\u202f]/g, ' ');
}

const DEFINITION: ProductDefinition = {
  name: { fr: 'Auto Test Guinée', en: 'Test Car Guinea' },
  coverages: [
    { code: 'RC', name: { fr: 'Responsabilité civile', en: 'Third-party liability' }, nature: 'LIABILITY' },
    { code: 'VOL', name: { fr: 'Vol', en: 'Theft' }, nature: 'THEFT' },
  ],
  plans: [
    {
      code: 'TIERS',
      name: { fr: 'Tiers', en: 'Third party' },
      coverages: [
        { coverageCode: 'RC', inclusion: 'INCLUDED' },
        { coverageCode: 'VOL', inclusion: 'OPTIONAL' },
      ],
    },
  ],
  pricing: {
    variables: [
      { code: 'puissanceFiscale', label: { fr: 'Puissance fiscale', en: 'Fiscal horsepower' }, type: 'NUMBER', minimum: '1', maximum: '50' },
      { code: 'energie', label: { fr: 'Énergie', en: 'Fuel' }, type: 'TEXT', values: ['ESSENCE', 'DIESEL'] },
      { code: 'antivol', label: { fr: 'Antivol agréé', en: 'Approved anti-theft device' }, type: 'BOOLEAN' },
    ],
    tables: [
      {
        code: 'RC_BASE',
        label: { fr: 'Prime RC de base', en: 'Base liability premium' },
        hitPolicy: 'UNIQUE',
        inputs: ['puissanceFiscale', 'energie'],
        rows: [
          { when: ['[1..8[', 'ESSENCE'], result: '100000' },
          { when: ['>= 8', '-'], result: '150000' },
        ],
      },
    ],
    coverages: [
      {
        coverage: 'RC',
        steps: [
          { type: 'TABLE', table: 'RC_BASE', into: 'base' },
          { type: 'FORMULA', into: 'premium', expression: 'base * 1.0' },
          { type: 'FLOOR', minimum: '50000' },
        ],
      },
      { coverage: 'VOL', steps: [{ type: 'FORMULA', into: 'premium', expression: '25000.0' }] },
    ],
    tests: [],
  },
};

const PASSED: TestResults = {
  status: 'PASSED',
  outcomes: [
    {
      code: 'TIERS_7CV',
      label: 'Tiers, 7 CV',
      passed: true,
      expected: { coverages: { RC: '100000' }, total: '100000' },
      actual: { coverages: { RC: '100000' }, total: '100000' },
      findings: [],
    },
    {
      code: 'TIERS_10CV',
      passed: true,
      expected: { coverages: { RC: '150000' }, total: '150000' },
      actual: { coverages: { RC: '150000' }, total: '150000' },
      findings: [],
    },
  ],
  findings: [],
  uncovered: [],
  properties: [],
};

const RESULT: SimulationResult = {
  currency: 'GNF',
  plan: 'TIERS',
  coverages: [
    {
      coverage: 'RC',
      premium: { amount: '120000', currency: 'GNF' },
      trace: [
        { index: 0, type: 'TABLE', table: 'RC_BASE', into: 'base', value: '100000', rows: [0], factors: [] },
        { index: 1, type: 'FORMULA', into: 'premium', value: '120000', rows: [], factors: [] },
      ],
    },
    {
      coverage: 'VOL',
      premium: { amount: '25000', currency: 'GNF' },
      trace: [{ index: 0, type: 'FORMULA', into: 'premium', value: '25000', rows: [], factors: [] }],
    },
  ],
  total: { amount: '145000', currency: 'GNF' },
  termMonths: 12,
  rules: [],
  schedule: [],
};

function versionHandler() {
  return http.get(`${API}${VERSION_PATH}`, () =>
    HttpResponse.json(studioVersion({ definition: DEFINITION }), { headers: { ETag: '"3"' } }),
  );
}

async function openTab(name: string) {
  await userEvent.click(await screen.findByRole('tab', { name }));
  return screen.findByRole('tabpanel', { name });
}

describe('atelier : tarification, tests et simulateur', () => {
  it('l’onglet Tarification montre les variables, la grille de chaque table et les étapes', async () => {
    server.use(versionHandler());
    renderStudio('fr', PAGE);

    const panel = await openTab('Tarification');

    const variables = within(panel).getByRole('table', { name: 'Variables tarifaires' });
    expect(within(variables).getByRole('row', { name: /puissanceFiscale/ })).toHaveTextContent('1 à 50');
    const grid = within(panel).getByRole('table', { name: /RC_BASE/ });
    expect(within(grid).getAllByRole('columnheader').map((cell) => cell.textContent)).toEqual([
      'puissanceFiscale',
      'energie',
      'Résultat',
    ]);
    expect(within(grid).getByRole('cell', { name: '[1..8[' })).toBeInTheDocument();
    expect(within(grid).getByRole('cell', { name: '150000' })).toBeInTheDocument();
    const steps = within(panel).getByRole('list', { name: 'Responsabilité civile' });
    expect(within(steps).getAllByRole('listitem').map((item) => item.textContent)).toEqual([
      'Table RC_BASE → base',
      'Formule base * 1.0 → premium',
      'Minimum 50000',
    ]);
  });

  it('l’onglet Tests donne le bilan des jeux de tests', async () => {
    server.use(
      versionHandler(),
      http.get(`${API}${VERSION_PATH}/test-results`, () => HttpResponse.json(PASSED)),
    );
    renderStudio('fr', PAGE);

    const panel = await openTab('Tests');

    expect(await within(panel).findByText('2 tests sur 2 réussis')).toBeInTheDocument();
    expect(within(panel).getByRole('table', { name: 'TIERS_7CV — Tiers, 7 CV' })).toBeInTheDocument();
  });

  it('un test en échec montre l’attendu, l’obtenu et l’écart par garantie, et ce qui n’est pas couvert', async () => {
    const failed: TestResults = {
      status: 'FAILED',
      outcomes: [
        {
          code: 'TIERS_7CV',
          passed: false,
          expected: { coverages: { RC: '125000' }, total: '125000' },
          actual: { coverages: { RC: '120000' }, total: '120000' },
          findings: [{ pointer: '/pricing/tests/0', message: 'Test TIERS_7CV : RC attendue 125000, obtenue 120000.' }],
        },
        PASSED.outcomes[1]!,
      ],
      findings: [],
      uncovered: [{ pointer: '/pricing/tables/0/rows/1', message: 'Table RC_BASE, ligne 2 : aucun test ne l’atteint.' }],
      properties: [],
    };
    server.use(
      versionHandler(),
      http.get(`${API}${VERSION_PATH}/test-results`, () => HttpResponse.json(failed)),
    );
    renderStudio('fr', PAGE);

    const panel = await openTab('Tests');

    expect(await within(panel).findByText('1 test sur 2 réussi')).toBeInTheDocument();
    const outcome = within(panel).getByRole('table', { name: 'TIERS_7CV' });
    const rc = within(outcome).getByRole('row', { name: /^RC/ });
    expect(text(rc)).toContain('125 000');
    expect(text(rc)).toContain('120 000');
    expect(text(rc)).toContain('5 000');
    expect(within(panel).getByText('Test TIERS_7CV : RC attendue 125000, obtenue 120000.')).toBeInTheDocument();
    expect(within(panel).getByText('Table RC_BASE, ligne 2 : aucun test ne l’atteint.')).toBeInTheDocument();
  });

  it('le simulateur envoie formule, options et entrées typées, une clé par calcul, et affiche les primes', async () => {
    const requests: { body: unknown; key: string | null }[] = [];
    server.use(
      versionHandler(),
      http.post(`${API}${VERSION_PATH}/simulations`, async ({ request }) => {
        requests.push({ body: await request.json(), key: request.headers.get('idempotency-key') });
        return HttpResponse.json(RESULT);
      }),
    );
    renderStudio('fr', PAGE);

    const panel = await openTab('Simulateur');
    await userEvent.click(within(panel).getByRole('checkbox', { name: 'Vol' }));
    await userEvent.type(within(panel).getByRole('textbox', { name: 'Puissance fiscale' }), '7');
    await userEvent.selectOptions(within(panel).getByRole('combobox', { name: 'Énergie' }), 'DIESEL');
    await userEvent.click(within(panel).getByRole('checkbox', { name: 'Antivol agréé' }));
    await userEvent.click(within(panel).getByRole('button', { name: 'Calculer' }));

    const result = await within(panel).findByRole('table', { name: 'Primes calculées' });
    expect(requests[0]?.body).toEqual({
      plan: 'TIERS',
      options: ['VOL'],
      inputs: { puissanceFiscale: 7, energie: 'DIESEL', antivol: true },
    });
    expect(text(within(result).getByRole('row', { name: /Responsabilité civile/ }))).toContain('120 000');
    expect(text(within(result).getByRole('row', { name: /Total/ }))).toContain('145 000');
    expect(within(panel).queryByText('Aucune règle de souscription déclenchée.')).not.toBeInTheDocument();
    await userEvent.click(within(panel).getAllByText('Détail du calcul')[0]!);
    expect(within(panel).getByText('Table RC_BASE → base = 100000 (ligne 1)')).toBeInTheDocument();

    await userEvent.click(within(panel).getByRole('button', { name: 'Calculer' }));
    await screen.findByRole('table', { name: 'Primes calculées' });
    expect(requests).toHaveLength(2);
    expect(requests[0]?.key).toBeTruthy();
    expect(requests[1]?.key).not.toBe(requests[0]?.key);
  });

  it('une erreur de saisie s’affiche sous le champ, un calcul impossible dans une alerte', async () => {
    const invalid: Problem = {
      type: 'https://api.skyrocket.example/problems/validation-failed',
      title: 'Requête invalide',
      status: 400,
      code: 'VALIDATION_FAILED',
      retryable: false,
      errors: [{ pointer: '/inputs/puissanceFiscale', code: 'OUT_OF_RANGE', message: 'Valeur attendue entre 1 et 50.' }],
    };
    const failed: Problem = {
      type: 'https://api.skyrocket.example/problems/pricing-failed',
      title: 'Tarification impossible',
      status: 422,
      code: 'PRICING_FAILED',
      detail: 'Cette étape donne une valeur non finie (Infinity) : division par zéro ?',
      retryable: false,
      errors: [],
    };
    let answer = invalid;
    server.use(
      versionHandler(),
      http.post(`${API}${VERSION_PATH}/simulations`, () =>
        HttpResponse.json(answer, { status: answer.status, headers: { 'Content-Type': 'application/problem+json' } }),
      ),
    );
    renderStudio('fr', PAGE);

    const panel = await openTab('Simulateur');
    await userEvent.type(within(panel).getByRole('textbox', { name: 'Puissance fiscale' }), '99');
    await userEvent.click(within(panel).getByRole('button', { name: 'Calculer' }));

    expect(await within(panel).findByText('Valeur attendue entre 1 et 50.')).toBeInTheDocument();
    expect(within(panel).getByRole('textbox', { name: 'Puissance fiscale' })).toHaveAttribute('aria-invalid', 'true');

    answer = failed;
    await userEvent.click(within(panel).getByRole('button', { name: 'Calculer' }));

    expect(await within(panel).findByRole('alert')).toHaveTextContent('division par zéro');
    expect(within(panel).queryByText('Valeur attendue entre 1 et 50.')).not.toBeInTheDocument();
  });

  it('en anglais, l’onglet s’intitule « Pricing »', async () => {
    server.use(versionHandler());
    renderStudio('en', PAGE);

    const panel = await openTab('Pricing');

    expect(within(panel).getByRole('table', { name: /RC_BASE/ })).toBeInTheDocument();
    expect(screen.getByRole('tab', { name: 'Simulator' })).toBeInTheDocument();
  });

  it('sans modèle tarifaire, la tarification et le simulateur le disent', async () => {
    const { pricing: _pricing, ...withoutPricing } = DEFINITION;
    server.use(
      http.get(`${API}${VERSION_PATH}`, () =>
        HttpResponse.json(studioVersion({ definition: withoutPricing }), {
          headers: { ETag: '"3"' },
        }),
      ),
    );
    renderStudio('fr', PAGE);

    expect(await openTab('Tarification')).toHaveTextContent('Aucun modèle tarifaire n’est saisi.');
    const simulator = await openTab('Simulateur');
    expect(simulator).toHaveTextContent('Aucun modèle tarifaire n’est saisi.');
    expect(within(simulator).queryByRole('button', { name: 'Calculer' })).not.toBeInTheDocument();
  });
});

/** RC 150 000 seule avec le pack de développement : coût de police 5 000, taxes 15 500 et 3 750, arrondi +50. */
const INVOICED: SimulationResult = {
  currency: 'GNF',
  plan: 'TIERS',
  coverages: [
    {
      coverage: 'RC',
      premium: { amount: '150000', currency: 'GNF' },
      trace: [
        { index: 0, type: 'TABLE', table: 'RC_BASE', into: 'base', value: '150000', rows: [1], factors: [] },
        { index: 1, type: 'FORMULA', into: 'premium', value: '150000', rows: [], factors: [] },
        {
          index: 2,
          type: 'FLOOR',
          table: 'RC_MIN_AUTO',
          into: 'premium',
          value: '150000',
          rows: [1],
          factors: [],
          source: 'JURISDICTION_PACK',
        },
      ],
    },
  ],
  total: { amount: '150000', currency: 'GNF' },
  pack: { jurisdiction: 'GN', version: '2026.1', effectiveFrom: '2026-01-01' },
  invoice: {
    netPremium: { amount: '150000', currency: 'GNF' },
    policyFee: { amount: '5000', currency: 'GNF' },
    taxes: [
      {
        code: 'TAXE_CONTRATS',
        label: { fr: 'Taxe sur les contrats d’assurance (fictive)', en: 'Insurance contract tax (fictitious)' },
        rate: '0.1',
        base: { amount: '155000', currency: 'GNF' },
        amount: { amount: '15500', currency: 'GNF' },
      },
      {
        code: 'CONTRIBUTION_FGA',
        label: { fr: 'Contribution au fonds de garantie automobile (fictive)', en: 'Motor guarantee fund levy (fictitious)' },
        rate: '0.025',
        base: { amount: '150000', currency: 'GNF' },
        amount: { amount: '3750', currency: 'GNF' },
      },
    ],
    rounding: { amount: '50', currency: 'GNF' },
    total: { amount: '174300', currency: 'GNF' },
  },
  termMonths: 12,
  rules: [],
  schedule: [
    {
      number: 1,
      dueDate: '2026-12-19',
      netPremium: { amount: '150000', currency: 'GNF' },
      policyFee: { amount: '5000', currency: 'GNF' },
      taxes: { amount: '19250', currency: 'GNF' },
      rounding: { amount: '50', currency: 'GNF' },
      amount: { amount: '174300', currency: 'GNF' },
    },
  ],
};

/** Définition dont la RC finit par le plancher du pack juridictionnel. */
const WITH_PACK_FLOOR: ProductDefinition = {
  ...DEFINITION,
  pricing: {
    ...DEFINITION.pricing!,
    coverages: [
      {
        coverage: 'RC',
        steps: [
          { type: 'TABLE', table: 'RC_BASE', into: 'base' },
          { type: 'FORMULA', into: 'premium', expression: 'base * 1.0' },
          { type: 'FLOOR', source: 'JURISDICTION_PACK' },
        ],
      },
    ],
  },
};

function packVersionHandler() {
  return http.get(`${API}${VERSION_PATH}`, () =>
    HttpResponse.json(studioVersion({ definition: WITH_PACK_FLOOR }), { headers: { ETag: '"3"' } }),
  );
}

describe('atelier : quittance et pack juridictionnel', () => {
  it('le simulateur envoie la date d’effet saisie et affiche la quittance du pack appliqué', async () => {
    const bodies: unknown[] = [];
    server.use(
      packVersionHandler(),
      http.post(`${API}${VERSION_PATH}/simulations`, async ({ request }) => {
        bodies.push(await request.json());
        return HttpResponse.json(INVOICED);
      }),
    );
    renderStudio('fr', PAGE);

    const panel = await openTab('Simulateur');
    await userEvent.type(within(panel).getByRole('textbox', { name: 'Puissance fiscale' }), '10');
    await userEvent.type(within(panel).getByLabelText('Date d’effet'), '2026-03-01');
    await userEvent.click(within(panel).getByRole('button', { name: 'Calculer' }));

    const invoice = await within(panel).findByRole('table', { name: 'Quittance' });
    expect(bodies[0]).toEqual({
      plan: 'TIERS',
      options: [],
      inputs: { puissanceFiscale: 10, energie: 'ESSENCE', antivol: false },
      date: '2026-03-01',
    });
    expect(text(within(invoice).getByRole('row', { name: /^Prime nette/ }))).toContain('150 000');
    expect(text(within(invoice).getByRole('row', { name: /^Coût de police/ }))).toContain('5 000');
    const levy = within(invoice).getByRole('row', {
      name: /^Contribution au fonds de garantie automobile \(fictive\) \(2,5\s%\)/,
    });
    expect(text(levy)).toContain('150 000');
    expect(text(levy)).toContain('3 750');
    expect(text(within(invoice).getByRole('row', { name: /^Taxe sur les contrats/ }))).toContain('(10 %)');
    expect(text(within(invoice).getByRole('row', { name: /^Arrondi/ }))).toContain('50');
    expect(text(within(invoice).getByRole('row', { name: /^Total TTC/ }))).toContain('174 300');
    expect(text(within(panel).getByText(/^Pack GN 2026\.1/))).toBe('Pack GN 2026.1, en vigueur depuis le 1 janv. 2026');

    await userEvent.click(within(panel).getAllByText('Détail du calcul')[0]!);
    expect(within(panel).getByText('Tarif minimum RC du pack (RC_MIN_AUTO) → premium = 150000')).toBeInTheDocument();
  });

  it('sans date d’effet, la simulation n’envoie pas de date ; sans pack en vigueur, elle le dit', async () => {
    const bodies: unknown[] = [];
    const { pack: _pack, invoice: _invoice, ...withoutInvoice } = INVOICED;
    server.use(
      packVersionHandler(),
      http.post(`${API}${VERSION_PATH}/simulations`, async ({ request }) => {
        bodies.push(await request.json());
        return HttpResponse.json(withoutInvoice);
      }),
    );
    renderStudio('fr', PAGE);

    const panel = await openTab('Simulateur');
    await userEvent.type(within(panel).getByRole('textbox', { name: 'Puissance fiscale' }), '10');
    await userEvent.click(within(panel).getByRole('button', { name: 'Calculer' }));

    expect(
      await within(panel).findByText('Aucun pack juridictionnel en vigueur à cette date : la prime TTC n’est pas calculée.'),
    ).toBeInTheDocument();
    expect(bodies[0]).not.toHaveProperty('date');
    expect(within(panel).queryByRole('table', { name: 'Quittance' })).not.toBeInTheDocument();
  });

  it('l’onglet Tests montre la prime TTC attendue et obtenue, et le pack appliqué', async () => {
    const results: TestResults = {
      status: 'PASSED',
      pack: { jurisdiction: 'GN', version: '2026.1', effectiveFrom: '2026-01-01' },
      outcomes: [
        {
          code: 'TIERS_10CV',
          passed: true,
          expected: { coverages: { RC: '150000' }, total: '150000', invoiceTotal: '174300' },
          actual: { coverages: { RC: '150000' }, total: '150000', invoiceTotal: '174300' },
          findings: [],
        },
      ],
      findings: [],
      uncovered: [],
      properties: [],
    };
    server.use(
      packVersionHandler(),
      http.get(`${API}${VERSION_PATH}/test-results`, () => HttpResponse.json(results)),
    );
    renderStudio('fr', PAGE);

    const panel = await openTab('Tests');

    const outcome = await within(panel).findByRole('table', { name: 'TIERS_10CV' });
    const ttc = within(outcome).getByRole('row', { name: /^Prime TTC/ });
    expect(text(ttc).match(/174 300/g)).toHaveLength(2);
    expect(text(within(panel).getByText(/^Pack GN 2026\.1/))).toBe('Pack GN 2026.1, en vigueur depuis le 1 janv. 2026');
  });

  it('sans TTC attendue, l’onglet Tests n’a pas de ligne Prime TTC', async () => {
    server.use(
      packVersionHandler(),
      http.get(`${API}${VERSION_PATH}/test-results`, () => HttpResponse.json(PASSED)),
    );
    renderStudio('fr', PAGE);

    const panel = await openTab('Tests');

    const outcome = await within(panel).findByRole('table', { name: 'TIERS_10CV' });
    expect(within(outcome).queryByRole('row', { name: /^Prime TTC/ })).not.toBeInTheDocument();
  });

  it('le pack juridictionnel affiche les plafonds de commission', async () => {
    server.use(packVersionHandler(), packHandler());
    renderStudio('fr', PAGE);

    const panel = await openTab('Tarification');

    const pack = await within(panel).findByRole('region', { name: 'Pack juridictionnel' });
    expect(text(pack)).toContain('Plafonds de commissionAUTO_RC : 10 % ; AUTO_DOMMAGES, MRH : 20 %');
  });

  it('un pack sans plafond de commission le dit', async () => {
    server.use(packVersionHandler(), packHandler({ ...GUINEA_PACK, commissionCaps: [] }));
    renderStudio('en', PAGE);

    const panel = await openTab('Pricing');

    const pack = await within(panel).findByRole('region', { name: 'Jurisdiction pack' });
    expect(text(pack)).toContain('Commission capsnone');
  });

  it('un pack sans procédure de non-paiement le dit', async () => {
    const { nonPayment: _nonPayment, ...withoutProcedure } = GUINEA_PACK;
    server.use(packVersionHandler(), packHandler(withoutProcedure));
    renderStudio('fr', PAGE);

    const panel = await openTab('Tarification');

    const pack = await within(panel).findByRole('region', { name: 'Pack juridictionnel' });
    expect(text(pack)).toContain('Non-paiementaucune procédure : relances seulement');
  });

  it('l’onglet Tarification montre le plancher du pack et le pack juridictionnel en vigueur', async () => {
    const urls: string[] = [];
    server.use(packVersionHandler(), packHandler(undefined, urls));
    renderStudio('fr', PAGE);

    const panel = await openTab('Tarification');

    const steps = within(panel).getByRole('list', { name: 'Responsabilité civile' });
    expect(within(steps).getAllByRole('listitem').at(-1)?.textContent).toBe(
      'Plancher : tarif minimum RC du pack juridictionnel',
    );
    const pack = await within(panel).findByRole('region', { name: 'Pack juridictionnel' });
    expect(urls).toEqual([`${API}/api/v1/jurisdiction-packs/GN`]);
    expect(text(pack)).toContain('GN 2026.1 — Pack Guinée — développement');
    expect(text(pack)).toContain('1 janv. 2026');
    expect(text(pack)).toContain('Valeurs fictives pour le développement.');
    expect(text(pack)).toContain('au plus proche multiple de 100');
    expect(text(pack)).toContain(
      'Non-paiementMise en demeure 10 jours après l’échéance, suspension 30 jours après, résiliation 10 jours après',
    );
    const categories = within(pack).getByRole('table', { name: 'Catégories fiscales' });
    expect(within(categories).getByRole('row', { name: /^AUTO_RC/ })).toHaveTextContent('Responsabilité civile automobile');
    const taxes = within(pack).getByRole('table', { name: 'Taxes' });
    const contractTax = within(taxes).getByRole('row', { name: /^Taxe sur les contrats/ });
    expect(text(contractTax)).toContain('10 %');
    expect(text(contractTax)).toContain('AUTO_RC, AUTO_DOMMAGES, MRH');
    expect(text(contractTax)).toContain('coût de police inclus');
    expect(text(within(taxes).getByRole('row', { name: /^Contribution/ }))).not.toContain('coût de police inclus');
    const fees = within(pack).getByRole('table', { name: 'Coût de police — Automobile, Deux et trois roues' });
    expect(text(within(fees).getByRole('row', { name: /^jusqu’à 100\s000/ }))).toContain('3 000');
    expect(text(within(fees).getByRole('row', { name: /^au-delà de 500\s000/ }))).toContain('10 000');
    const home = within(pack).getByRole('table', { name: 'Coût de police — Habitation' });
    expect(text(within(home).getByRole('row', { name: /^toute prime/ }))).toContain('2 500');
    const grid = within(pack).getByRole('table', { name: /RC_MIN_AUTO/ });
    expect(text(grid)).toContain('Automobile');
    expect(within(grid).getAllByRole('columnheader').map((cell) => cell.textContent)).toEqual([
      'puissanceFiscale',
      'Résultat',
    ]);
    expect(within(grid).getByRole('cell', { name: '< 7' })).toBeInTheDocument();
    expect(within(grid).getByRole('cell', { name: '40000' })).toBeInTheDocument();
  });

  it('le pack est lu à la date de commercialisation de la version', async () => {
    const urls: string[] = [];
    server.use(
      http.get(`${API}${VERSION_PATH}`, () =>
        HttpResponse.json(studioVersion({ definition: WITH_PACK_FLOOR, commercialStart: '2027-01-01' }), {
          headers: { ETag: '"3"' },
        }),
      ),
      packHandler(undefined, urls),
    );
    renderStudio('fr', PAGE);

    const panel = await openTab('Tarification');

    await within(panel).findByRole('region', { name: 'Pack juridictionnel' });
    expect(urls).toEqual([`${API}/api/v1/jurisdiction-packs/GN?date=2027-01-01`]);
  });

  it('sans pack en vigueur, l’onglet Tarification le dit', async () => {
    server.use(packVersionHandler(), packHandler(null));
    renderStudio('fr', PAGE);

    const panel = await openTab('Tarification');

    expect(await within(panel).findByText('Aucun pack juridictionnel en vigueur pour GN.')).toBeInTheDocument();
  });

  it('les contrôles du tarif minimum RC et des taxes et frais ont leur libellé', async () => {
    const report: ChecksReport = {
      passed: true,
      checks: [
        { code: 'REGULATORY_FLOOR', status: 'PASSED', findings: [] },
        { code: 'TAXES_AND_FEES', status: 'PASSED', findings: [] },
      ],
    };
    server.use(packVersionHandler(), http.get(`${API}${VERSION_PATH}/checks`, () => HttpResponse.json(report)));
    renderStudio('fr', PAGE);

    const panel = await openTab('Contrôles');

    expect(await within(panel).findByRole('listitem', { name: 'Tarif minimum RC' })).toBeInTheDocument();
    expect(within(panel).getByRole('listitem', { name: 'Taxes et frais' })).toBeInTheDocument();
  });

  it('en anglais, la quittance et les contrôles sont traduits', async () => {
    const report: ChecksReport = {
      passed: true,
      checks: [
        { code: 'REGULATORY_FLOOR', status: 'PASSED', findings: [] },
        { code: 'TAXES_AND_FEES', status: 'PASSED', findings: [] },
      ],
    };
    server.use(
      packVersionHandler(),
      http.get(`${API}${VERSION_PATH}/checks`, () => HttpResponse.json(report)),
      http.post(`${API}${VERSION_PATH}/simulations`, () => HttpResponse.json(INVOICED)),
    );
    renderStudio('en', PAGE);

    const simulator = await openTab('Simulator');
    await userEvent.type(within(simulator).getByRole('textbox', { name: 'Fiscal horsepower' }), '10');
    await userEvent.click(within(simulator).getByRole('button', { name: 'Calculate' }));
    const invoice = await within(simulator).findByRole('table', { name: 'Invoice' });
    expect(within(invoice).getByRole('row', { name: /^Motor guarantee fund levy \(fictitious\) \(2\.5%\)/ })).toBeInTheDocument();
    expect(text(within(invoice).getByRole('row', { name: /^Total incl\. taxes/ }))).toContain('174,300');

    const checks = await openTab('Checks');
    expect(await within(checks).findByRole('listitem', { name: 'Compulsory liability minimum' })).toBeInTheDocument();
    expect(within(checks).getByRole('listitem', { name: 'Taxes and fees' })).toBeInTheDocument();
  });
});

/** DEFINITION avec remise, durée (table de court terme pour RC, prorata pour VOL) et fractionnement. */
const WITH_TERM: ProductDefinition = {
  ...DEFINITION,
  pricing: {
    ...DEFINITION.pricing!,
    variables: [
      ...DEFINITION.pricing!.variables!,
      { code: 'remise', label: { fr: 'Remise commerciale', en: 'Commercial discount' }, type: 'NUMBER', minimum: '-20', maximum: '0' },
      { code: 'dureeMois', label: { fr: 'Durée en mois', en: 'Term in months' }, type: 'NUMBER', minimum: '1', maximum: '12' },
      {
        code: 'fractionnement',
        label: { fr: 'Fractionnement', en: 'Instalments' },
        type: 'TEXT',
        values: ['ANNUEL', 'SEMESTRIEL'],
      },
    ],
    tables: [
      ...DEFINITION.pricing!.tables!,
      {
        code: 'COURT_TERME',
        hitPolicy: 'FIRST',
        inputs: ['dureeMois'],
        rows: [
          { when: ['<= 3'], result: '0.35' },
          { when: ['-'], result: '1' },
        ],
      },
    ],
    coverages: [
      {
        coverage: 'RC',
        steps: [
          { type: 'TABLE', table: 'RC_BASE', into: 'premium' },
          { type: 'ADJUSTMENT', variable: 'remise' },
          { type: 'FLOOR', minimum: '50000' },
          { type: 'DURATION', table: 'COURT_TERME' },
        ],
      },
      { coverage: 'VOL', steps: [{ type: 'FORMULA', into: 'premium', expression: '25000.0' }, { type: 'DURATION' }] },
    ],
    term: { variable: 'dureeMois' },
    instalments: {
      variable: 'fractionnement',
      options: [
        { value: 'ANNUEL', months: 12, loading: '0' },
        { value: 'SEMESTRIEL', months: 6, loading: '3' },
      ],
    },
  },
};

/** RC 150 000, remise −10 %, semestriel (+3 %) sur 12 mois, avec le pack de développement : deux échéances. */
const SCHEDULED: SimulationResult = {
  currency: 'GNF',
  plan: 'TIERS',
  coverages: [
    {
      coverage: 'RC',
      premium: { amount: '139050', currency: 'GNF' },
      trace: [
        { index: 0, type: 'TABLE', table: 'RC_BASE', into: 'premium', value: '150000', rows: [1], factors: [] },
        { index: 1, type: 'ADJUSTMENT', into: 'premium', value: '135000', rows: [], factors: ['remise'], coefficient: '0.9' },
        { index: 2, type: 'FLOOR', into: 'premium', value: '135000', rows: [], factors: [] },
        { index: 3, type: 'DURATION', table: 'COURT_TERME', into: 'premium', value: '135000', rows: [1], factors: [], coefficient: '1' },
        { index: 4, type: 'INSTALMENT', into: 'premium', value: '139050', rows: [], factors: ['SEMESTRIEL'], coefficient: '1.03' },
      ],
    },
  ],
  total: { amount: '139050', currency: 'GNF' },
  pack: { jurisdiction: 'GN', version: '2026.1', effectiveFrom: '2026-01-01' },
  invoice: {
    netPremium: { amount: '139050', currency: 'GNF' },
    policyFee: { amount: '5000', currency: 'GNF' },
    taxes: [
      {
        code: 'TAXE_CONTRATS',
        label: { fr: 'Taxe sur les contrats d’assurance (fictive)', en: 'Insurance contract tax (fictitious)' },
        rate: '0.1',
        base: { amount: '144050', currency: 'GNF' },
        amount: { amount: '14405', currency: 'GNF' },
      },
    ],
    rounding: { amount: '45', currency: 'GNF' },
    total: { amount: '158500', currency: 'GNF' },
  },
  termMonths: 12,
  rules: [],
  schedule: [
    {
      number: 1,
      dueDate: '2026-12-19',
      netPremium: { amount: '69525', currency: 'GNF' },
      policyFee: { amount: '5000', currency: 'GNF' },
      taxes: { amount: '7202', currency: 'GNF' },
      rounding: { amount: '-27', currency: 'GNF' },
      amount: { amount: '81700', currency: 'GNF' },
    },
    {
      number: 2,
      dueDate: '2027-06-19',
      netPremium: { amount: '69525', currency: 'GNF' },
      policyFee: { amount: '0', currency: 'GNF' },
      taxes: { amount: '7203', currency: 'GNF' },
      rounding: { amount: '72', currency: 'GNF' },
      amount: { amount: '76800', currency: 'GNF' },
    },
  ],
};

function termVersionHandler() {
  return http.get(`${API}${VERSION_PATH}`, () =>
    HttpResponse.json(studioVersion({ definition: WITH_TERM }), { headers: { ETag: '"3"' } }),
  );
}

describe('atelier : durée, fractionnement et échéancier', () => {
  it('l’onglet Tarification montre la durée, les options de fractionnement et les étapes d’ajustement et de durée', async () => {
    server.use(termVersionHandler());
    renderStudio('fr', PAGE);

    const panel = await openTab('Tarification');

    expect(within(panel).getByText('Durée : variable dureeMois (mois)')).toBeInTheDocument();
    const options = within(panel).getByRole('table', { name: 'Fractionnement : variable fractionnement' });
    expect(within(options).getAllByRole('columnheader').map((cell) => cell.textContent)).toEqual([
      'Option',
      'Période',
      'Majoration',
    ]);
    expect(text(within(options).getByRole('row', { name: /^SEMESTRIEL/ }))).toBe('SEMESTRIEL6 mois3 %');
    expect(text(within(options).getByRole('row', { name: /^ANNUEL/ }))).toBe('ANNUEL12 mois0 %');
    const rc = within(panel).getByRole('list', { name: 'Responsabilité civile' });
    expect(within(rc).getAllByRole('listitem').map((item) => item.textContent)).toEqual([
      'Table RC_BASE → premium',
      'Ajustement en pourcentage : remise',
      'Minimum 50000',
      'Court terme : table COURT_TERME',
    ]);
    const vol = within(panel).getByRole('list', { name: 'Vol' });
    expect(within(vol).getAllByRole('listitem')[1]).toHaveTextContent('Court terme : prorata de la durée');
  });

  it('sans durée ni fractionnement, l’onglet Tarification n’en parle pas', async () => {
    server.use(versionHandler());
    renderStudio('fr', PAGE);

    const panel = await openTab('Tarification');

    expect(within(panel).queryByText(/^Durée :/)).not.toBeInTheDocument();
    expect(within(panel).queryByRole('table', { name: /^Fractionnement/ })).not.toBeInTheDocument();
  });

  it('le simulateur montre les coefficients dans la trace et l’échéancier, dont le total est la prime TTC', async () => {
    server.use(
      termVersionHandler(),
      http.post(`${API}${VERSION_PATH}/simulations`, () => HttpResponse.json(SCHEDULED)),
    );
    renderStudio('fr', PAGE);

    const panel = await openTab('Simulateur');
    await userEvent.type(within(panel).getByRole('textbox', { name: 'Puissance fiscale' }), '10');
    await userEvent.click(within(panel).getByRole('button', { name: 'Calculer' }));

    const schedule = await within(panel).findByRole('table', { name: 'Échéancier' });
    expect(within(panel).getByText('2 échéances pour une durée de 12 mois')).toBeInTheDocument();
    expect(within(schedule).getAllByRole('columnheader').map((cell) => cell.textContent)).toEqual([
      'N°',
      'Échéance',
      'Prime nette',
      'Coût de police',
      'Taxes',
      'Arrondi',
      'Montant',
    ]);
    const first = text(within(schedule).getByRole('row', { name: /^1 / }));
    expect(first).toContain('19 déc. 2026');
    expect(first).toContain('5 000');
    expect(first).toContain('81 700');
    const second = text(within(schedule).getByRole('row', { name: /^2 / }));
    expect(second).toContain('19 juin 2027');
    expect(second).toContain('76 800');
    expect(text(within(schedule).getByRole('row', { name: /^Total/ }))).toContain('158 500');

    await userEvent.click(within(panel).getByText('Détail du calcul'));
    expect(within(panel).getByText('Ajustement remise × 0.9 → premium = 135000')).toBeInTheDocument();
    expect(within(panel).getByText('Court terme COURT_TERME (ligne 2) × 1 → premium = 135000')).toBeInTheDocument();
    expect(within(panel).getByText('Fractionnement SEMESTRIEL × 1.03 → premium = 139050')).toBeInTheDocument();
  });

  it('une durée au prorata et l’échéancier sont traduits en anglais', async () => {
    const prorata: SimulationResult = {
      ...SCHEDULED,
      coverages: [
        {
          coverage: 'VOL',
          premium: { amount: '12500', currency: 'GNF' },
          trace: [
            { index: 0, type: 'FORMULA', into: 'premium', value: '25000', rows: [], factors: [] },
            { index: 1, type: 'DURATION', into: 'premium', value: '12500', rows: [], factors: [], source: 'PRORATA', coefficient: '0.5' },
          ],
        },
      ],
    };
    server.use(
      termVersionHandler(),
      http.post(`${API}${VERSION_PATH}/simulations`, () => HttpResponse.json(prorata)),
    );
    renderStudio('en', PAGE);

    const panel = await openTab('Simulator');
    await userEvent.type(within(panel).getByRole('textbox', { name: 'Fiscal horsepower' }), '10');
    await userEvent.click(within(panel).getByRole('button', { name: 'Calculate' }));

    const schedule = await within(panel).findByRole('table', { name: 'Payment schedule' });
    expect(within(schedule).getAllByRole('columnheader')[1]).toHaveTextContent('Due date');
    await userEvent.click(within(panel).getByText('Calculation details'));
    expect(within(panel).getByText('Short term pro rata × 0.5 → premium = 12500')).toBeInTheDocument();
  });
  it('l_onglet_tarification_liste_les_regles', async () => {
    const withRules: ProductDefinition = {
      ...DEFINITION,
      pricing: {
        ...DEFINITION.pricing!,
        rules: [
          {
            code: 'PUISSANCE_HORS_CIBLE',
            effect: 'EXCLUSION',
            condition: 'puissanceFiscale > 40.0',
            message: { fr: 'Puissance fiscale hors cible.', en: 'Horsepower out of target.' },
          },
          {
            code: 'DIESEL_TOUS_RISQUES',
            effect: 'REFERRAL',
            condition: "energie == 'DIESEL' && plan == 'TOUS_RISQUES'",
            message: { fr: 'Diesel en tous risques.' },
            level: 2,
          },
        ],
      },
    };
    server.use(
      http.get(`${API}${VERSION_PATH}`, () =>
        HttpResponse.json(studioVersion({ definition: withRules }), { headers: { ETag: '"3"' } }),
      ),
    );
    renderStudio('fr', PAGE);

    const panel = await openTab('Tarification');
    const rules = within(panel).getByRole('table', { name: 'Règles de souscription' });
    expect(within(rules).getAllByRole('row').map((row) => text(row))).toEqual([
      'CodeEffetConditionMessageNiveau',
      'PUISSANCE_HORS_CIBLEExclusionpuissanceFiscale > 40.0Puissance fiscale hors cible.—',
      "DIESEL_TOUS_RISQUESRenvoienergie == 'DIESEL' && plan == 'TOUS_RISQUES'Diesel en tous risques.2",
    ]);
  });

  it('le_simulateur_montre_les_regles_declenchees', async () => {
    server.use(
      versionHandler(),
      http.post(`${API}${VERSION_PATH}/simulations`, () =>
        HttpResponse.json({
          ...RESULT,
          rules: [
            { code: 'VALEUR_ELEVEE', effect: 'REFERRAL', message: 'Valeur élevée : renvoi au siège.', level: 2 },
            { code: 'SANS_ANTIVOL', effect: 'WARNING', message: 'Pas d’antivol.' },
          ],
        } satisfies SimulationResult),
      ),
    );
    renderStudio('fr', PAGE);

    const panel = await openTab('Simulateur');
    await userEvent.type(within(panel).getByRole('textbox', { name: 'Puissance fiscale' }), '7');
    await userEvent.click(within(panel).getByRole('button', { name: 'Calculer' }));

    const rules = await within(panel).findByRole('table', { name: 'Règles déclenchées' });
    expect(within(rules).getAllByRole('row').slice(1).map((row) => text(row))).toEqual([
      'VALEUR_ELEVEERenvoi niveau 2Valeur élevée : renvoi au siège.',
      'SANS_ANTIVOLAvertissementPas d’antivol.',
    ]);
  });

  it('sans règle déclenchée, le simulateur le dit', async () => {
    const rule = { code: 'R', effect: 'WARNING' as const, condition: 'puissanceFiscale > 40.0', message: { fr: 'R' } };
    server.use(
      http.get(`${API}${VERSION_PATH}`, () =>
        HttpResponse.json(studioVersion({ definition: { ...DEFINITION, pricing: { ...DEFINITION.pricing!, rules: [rule] } } }), {
          headers: { ETag: '"3"' },
        }),
      ),
      http.post(`${API}${VERSION_PATH}/simulations`, () => HttpResponse.json(RESULT)),
    );
    renderStudio('fr', PAGE);

    const panel = await openTab('Simulateur');
    await userEvent.type(within(panel).getByRole('textbox', { name: 'Puissance fiscale' }), '7');
    await userEvent.click(within(panel).getByRole('button', { name: 'Calculer' }));

    expect(await within(panel).findByText('Aucune règle de souscription déclenchée.')).toBeInTheDocument();
    expect(within(panel).queryByRole('table', { name: 'Règles déclenchées' })).not.toBeInTheDocument();
  });
});
