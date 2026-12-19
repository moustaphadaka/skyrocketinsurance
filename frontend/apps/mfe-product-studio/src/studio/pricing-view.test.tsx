import type { Problem, ProductDefinition, SimulationResult, TestResults } from '@skyrocket/api-client';
import { studioVersion } from '@skyrocket/api-client/testing';
import { screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';
import { setupServer } from 'msw/node';
import { afterAll, afterEach, beforeAll, describe, expect, it } from 'vitest';
import { API, renderStudio, VERSION_PATH } from './test-utils';

const server = setupServer();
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
