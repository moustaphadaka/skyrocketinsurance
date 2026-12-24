import { XLSX_MEDIA_TYPE, type Problem, type ProductDefinition, type TestResults } from '@skyrocket/api-client';
import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';
import { setupServer } from 'msw/node';
import { afterAll, afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';
import { API, draft, draftApi, packHandler, renderStudio, VERSION_PATH } from './test-utils';

const server = setupServer(packHandler());
beforeAll(() => server.listen({ onUnhandledFrame: 'error' }));
afterEach(() => {
  server.resetHandlers();
  vi.restoreAllMocks();
});
afterAll(() => server.close());

const PAGE = '/produits/atelier/AUTO-TEST-GN/1.0';
const WORKBOOK_PATH = `${API}${VERSION_PATH}/pricing/tests/workbook`;
const RESULTS_PATH = `${API}${VERSION_PATH}/test-results`;

const DEFINITION: ProductDefinition = {
  name: { fr: 'Auto Test Guinée', en: 'Test Car Guinea' },
  coverages: [{ code: 'RC', name: { fr: 'Responsabilité civile' }, nature: 'LIABILITY', mandatoryByLaw: true }],
  plans: [{ code: 'TIERS', name: { fr: 'Tiers' }, coverages: [{ coverageCode: 'RC', inclusion: 'INCLUDED' }] }],
  pricing: {
    variables: [
      { code: 'energie', label: { fr: 'Énergie' }, type: 'TEXT', values: ['ESSENCE', 'DIESEL'] },
      { code: 'puissanceFiscale', label: { fr: 'Puissance fiscale' }, type: 'NUMBER' },
    ],
    tables: [],
    coverages: [{ coverage: 'RC', steps: [{ type: 'FORMULA', into: 'premium', expression: 'puissanceFiscale * 10000.0' }] }],
    tests: [
      {
        code: 'T7CV',
        plan: 'TIERS',
        inputs: { energie: 'ESSENCE', puissanceFiscale: 7 },
        expected: { coverages: { RC: '70000' }, total: '70000' },
      },
    ],
  },
};

function results(overrides: Partial<TestResults> = {}): TestResults {
  return { status: 'PASSED', outcomes: [], findings: [], uncovered: [], properties: [], ...overrides };
}

function workbook(): File {
  return new File([new Uint8Array([80, 75, 3, 4])], 'devis.xlsx', { type: XLSX_MEDIA_TYPE });
}

async function openTests() {
  renderStudio('fr', PAGE);
  await userEvent.click(await screen.findByRole('tab', { name: 'Tests' }));
  return screen.findByRole('group', { name: 'Excel — jeux de tests' });
}

describe('atelier : devis de référence et propriétés', () => {
  beforeEach(() => {
    URL.createObjectURL = vi.fn(() => 'blob:devis');
    URL.revokeObjectURL = vi.fn();
  });

  it('l’onglet Tests exporte et importe les devis de référence', async () => {
    let current = draft(DEFINITION);
    let ifMatch: string | null = null;
    server.use(
      ...draftApi(() => current).handlers,
      http.get(RESULTS_PATH, () => HttpResponse.json(results())),
      http.get(WORKBOOK_PATH, () =>
        new HttpResponse(new Uint8Array([80, 75, 3, 4]), { headers: { 'Content-Type': XLSX_MEDIA_TYPE } }),
      ),
      http.put(WORKBOOK_PATH, ({ request }) => {
        ifMatch = request.headers.get('if-match');
        const definition = structuredClone(DEFINITION);
        definition.pricing!.tests!.push({ ...definition.pricing!.tests![0]!, code: 'T8CV' });
        current = draft(definition);
        return HttpResponse.json(current, { headers: { ETag: '"4"' } });
      }),
    );
    const click = vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(function (this: HTMLAnchorElement) {
      expect(this.download).toBe('AUTO-TEST-GN-1.0-tests.xlsx');
    });

    const group = await openTests();
    await userEvent.click(within(group).getByRole('button', { name: 'Exporter les jeux de tests (Excel)' }));
    await waitFor(() => expect(click).toHaveBeenCalledTimes(1));
    await userEvent.upload(within(group).getByLabelText('Classeur des devis de référence'), workbook());

    expect(await within(group).findByRole('status')).toHaveTextContent('Import réussi : 2 jeux de tests.');
    expect(ifMatch).toBe('"3"');
  });

  it('l’import des devis n’est pas proposé pendant l’édition de la tarification', async () => {
    server.use(
      ...draftApi(() => draft(DEFINITION)).handlers,
      http.get(RESULTS_PATH, () => HttpResponse.json(results())),
    );
    renderStudio('fr', PAGE);
    await userEvent.click(await screen.findByRole('tab', { name: 'Tarification' }));
    await userEvent.click(await screen.findByRole('button', { name: 'Modifier la tarification' }));
    await userEvent.click(screen.getByRole('tab', { name: 'Tests' }));

    const group = await screen.findByRole('group', { name: 'Excel — jeux de tests' });
    expect(within(group).getByRole('button', { name: 'Exporter les jeux de tests (Excel)' })).toBeInTheDocument();
    expect(within(group).queryByLabelText('Classeur des devis de référence')).not.toBeInTheDocument();
    expect(within(group).getByText('Fermez l’éditeur de tarification pour importer des devis de référence.')).toBeInTheDocument();
  });

  it('un classeur refusé liste les cellules en cause', async () => {
    const refused: Problem = {
      type: 'https://api.skyrocket.example/problems/validation-failed',
      title: 'Requête invalide',
      status: 400,
      code: 'VALIDATION_FAILED',
      retryable: false,
      errors: [
        { pointer: '/workbook/0/F2', code: 'INVALID_TYPE', message: 'Feuille « Devis », cellule F2 : puissanceFiscale : nombre attendu.' },
      ],
    };
    server.use(
      ...draftApi(() => draft(DEFINITION)).handlers,
      http.get(RESULTS_PATH, () => HttpResponse.json(results())),
      http.put(WORKBOOK_PATH, () =>
        HttpResponse.json(refused, { status: 400, headers: { 'Content-Type': 'application/problem+json' } }),
      ),
    );

    const group = await openTests();
    await userEvent.upload(within(group).getByLabelText('Classeur des devis de référence'), workbook());

    const alert = await within(group).findByRole('alert');
    expect(alert).toHaveTextContent('Le classeur n’a pas été importé.');
    expect(alert).toHaveTextContent('cellule F2 : puissanceFiscale : nombre attendu.');
  });

  it('les propriétés s’affichent avec leur résultat', async () => {
    server.use(
      ...draftApi(() => draft(DEFINITION)).handlers,
      http.get(RESULTS_PATH, () =>
        HttpResponse.json(
          results({
            status: 'FAILED',
            properties: [
              { code: 'PUISSANCE', label: 'La prime ne diminue pas', passed: false, findings: [
                { pointer: '/pricing/properties/0', message: 'Propriété PUISSANCE : prime de TOTAL 70000 pour puissanceFiscale = 7, puis 60000 pour 8 (elle ne devait pas diminuer).' },
              ] },
              { code: 'ENERGIE', passed: true, findings: [] },
            ],
          }),
        ),
      ),
    );

    await openTests();
    const section = await screen.findByRole('region', { name: 'Propriétés' });

    expect(within(section).getByText('1 propriété sur 2 respectée')).toBeInTheDocument();
    const failing = within(section).getByRole('heading', { name: /PUISSANCE — La prime ne diminue pas/ });
    expect(failing).toHaveTextContent('En échec');
    expect(within(section).getByText(/puis 60000 pour 8/)).toBeInTheDocument();
    expect(within(section).getByRole('heading', { name: /ENERGIE/ })).toHaveTextContent('Réussi');
  });

  it('l’éditeur ajoute une propriété et l’enregistre', async () => {
    let sent: ProductDefinition | undefined;
    server.use(
      ...draftApi(() => draft(DEFINITION)).handlers,
      http.put(`${API}${VERSION_PATH}/definition`, async ({ request }) => {
        sent = (await request.json()) as ProductDefinition;
        return HttpResponse.json(draft(sent), { headers: { ETag: '"4"' } });
      }),
    );
    renderStudio('fr', PAGE);
    await userEvent.click(await screen.findByRole('tab', { name: 'Tarification' }));
    await userEvent.click(await screen.findByRole('button', { name: 'Modifier la tarification' }));
    const form = await screen.findByRole('form', { name: 'Modèle tarifaire' });

    await userEvent.click(within(form).getByRole('button', { name: 'Ajouter une propriété' }));
    const property = within(form).getByRole('group', { name: 'Propriété 1' });
    await userEvent.type(within(property).getByRole('textbox', { name: 'Code' }), 'PUISSANCE');
    await userEvent.type(within(property).getByRole('textbox', { name: 'Libellé (français)' }), 'La prime ne diminue pas');
    expect(within(property).getByRole('combobox', { name: 'Jeu de test de base' })).toHaveValue('T7CV');
    const variable = within(property).getByRole('combobox', { name: 'Variable qui augmente' });
    expect(variable).toHaveValue('puissanceFiscale');
    expect(within(variable).queryByRole('option', { name: 'Énergie' })).not.toBeInTheDocument();
    await userEvent.type(within(property).getByRole('textbox', { name: 'Valeurs (séparées par « ; »)' }), '5; 8; 12,5');
    expect(within(property).getByRole('combobox', { name: 'Prime contrôlée' })).toHaveValue('TOTAL');
    await userEvent.selectOptions(within(property).getByRole('combobox', { name: 'Sens attendu' }), 'NON_INCREASING');
    await userEvent.click(within(form).getByRole('button', { name: 'Enregistrer' }));

    expect(await within(form).findByRole('status')).toHaveTextContent('Modèle tarifaire enregistré.');
    expect(sent?.pricing?.properties).toEqual([
      {
        code: 'PUISSANCE',
        label: { fr: 'La prime ne diminue pas' },
        test: 'T7CV',
        variable: 'puissanceFiscale',
        values: [5, 8, 12.5],
        target: 'TOTAL',
        direction: 'NON_INCREASING',
      },
    ]);
  });

  it('retirer une propriété montre les valeurs de celle qui prend sa place', async () => {
    const definition = structuredClone(DEFINITION);
    definition.pricing!.properties = [
      { code: 'A', test: 'T7CV', variable: 'puissanceFiscale', values: [1, 2], target: 'TOTAL', direction: 'NON_DECREASING' },
      { code: 'B', test: 'T7CV', variable: 'puissanceFiscale', values: [5, 10.5], target: 'TOTAL', direction: 'NON_DECREASING' },
    ];
    server.use(...draftApi(() => draft(definition)).handlers);
    renderStudio('fr', PAGE);
    await userEvent.click(await screen.findByRole('tab', { name: 'Tarification' }));
    await userEvent.click(await screen.findByRole('button', { name: 'Modifier la tarification' }));
    const form = await screen.findByRole('form', { name: 'Modèle tarifaire' });

    await userEvent.click(within(form).getByRole('button', { name: 'Retirer la propriété 1' }));

    const remaining = within(form).getByRole('group', { name: 'Propriété 1' });
    expect(within(remaining).getByRole('textbox', { name: 'Code' })).toHaveValue('B');
    expect(within(remaining).getByRole('textbox', { name: 'Valeurs (séparées par « ; »)' })).toHaveValue('5 ; 10,5');
  });
});
