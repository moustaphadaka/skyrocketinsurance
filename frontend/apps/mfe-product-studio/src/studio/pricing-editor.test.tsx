import type { ChecksReport, ProductDefinition, Problem } from '@skyrocket/api-client';
import { screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';
import { setupServer } from 'msw/node';
import { afterAll, afterEach, beforeAll, describe, expect, it } from 'vitest';
import { API, draft, draftApi, FAILED_CHECKS, packHandler, renderStudio, VERSION_PATH } from './test-utils';

/** L'onglet Tarification lit aussi le pack juridictionnel : celui de développement est servi par défaut. */
const server = setupServer(packHandler());
beforeAll(() => server.listen({ onUnhandledFrame: 'error' }));
afterEach(() => server.resetHandlers());
afterAll(() => server.close());

const PAGE = '/produits/atelier/AUTO-TEST-GN/1.0';

const WITH_RC: ProductDefinition = {
  name: { fr: 'Auto Test Guinée', en: 'Test Car Guinea' },
  coverages: [{ code: 'RC', name: { fr: 'Responsabilité civile' }, nature: 'LIABILITY', mandatoryByLaw: true }],
  plans: [{ code: 'TIERS', name: { fr: 'Tiers' }, coverages: [{ coverageCode: 'RC', inclusion: 'INCLUDED' }] }],
};

const WITH_TABLE: ProductDefinition = {
  ...WITH_RC,
  pricing: {
    variables: [{ code: 'puissanceFiscale', label: { fr: 'Puissance fiscale' }, type: 'NUMBER' }],
    tables: [
      {
        code: 'RC_BASE',
        hitPolicy: 'UNIQUE',
        inputs: ['puissanceFiscale'],
        rows: [
          { when: ['< 8'], result: '100000' },
          { when: ['>= 8'], result: '150 000' },
        ],
      },
    ],
    coverages: [],
    tests: [],
  },
};

function problem(status: number, title: string, errors: Problem['errors'] = []): Problem {
  return {
    type: 'https://api.skyrocket.example/problems/test',
    title,
    status,
    code: status === 412 ? 'PRECONDITION_FAILED' : 'VALIDATION_FAILED',
    retryable: false,
    errors,
  };
}

async function openPricingEditor() {
  await userEvent.click(await screen.findByRole('tab', { name: 'Tarification' }));
  await userEvent.click(await screen.findByRole('button', { name: 'Modifier la tarification' }));
  return screen.findByRole('form', { name: 'Modèle tarifaire' });
}

describe('atelier : éditeur du modèle tarifaire', () => {
  it('enregistre une variable et une table de deux lignes avec l’ETag, sans toucher au reste de la définition', async () => {
    let sent: { ifMatch: string | null; body: ProductDefinition } | undefined;
    server.use(
      ...draftApi(() => draft(WITH_RC)).handlers,
      http.put(`${API}${VERSION_PATH}/definition`, async ({ request }) => {
        const body = (await request.json()) as ProductDefinition;
        sent = { ifMatch: request.headers.get('if-match'), body };
        return HttpResponse.json(draft(body), { headers: { ETag: '"4"' } });
      }),
    );
    renderStudio('fr', PAGE);

    const form = await openPricingEditor();
    await userEvent.click(within(form).getByRole('button', { name: 'Ajouter une variable' }));
    const variable = within(form).getByRole('group', { name: 'Variable 1' });
    await userEvent.type(within(variable).getByRole('textbox', { name: 'Code' }), 'puissanceFiscale');
    await userEvent.type(within(variable).getByRole('textbox', { name: 'Libellé (français)' }), 'Puissance fiscale');
    await userEvent.selectOptions(within(variable).getByRole('combobox', { name: 'Type' }), 'NUMBER');
    await userEvent.type(within(variable).getByRole('textbox', { name: 'Minimum' }), '1');
    await userEvent.type(within(variable).getByRole('textbox', { name: 'Maximum' }), '50');

    await userEvent.click(within(form).getByRole('button', { name: 'Ajouter une table' }));
    const table = within(form).getByRole('group', { name: 'Table 1' });
    await userEvent.type(within(table).getByRole('textbox', { name: 'Code' }), 'RC_BASE');
    await userEvent.click(within(table).getByRole('checkbox', { name: 'puissanceFiscale' }));
    await userEvent.click(within(table).getByRole('button', { name: 'Ajouter une ligne' }));
    await userEvent.click(within(table).getByRole('button', { name: 'Ajouter une ligne' }));
    await userEvent.clear(within(table).getByRole('textbox', { name: 'Ligne 1, puissanceFiscale' }));
    await userEvent.type(within(table).getByRole('textbox', { name: 'Ligne 1, puissanceFiscale' }), '< 8');
    await userEvent.type(within(table).getByRole('textbox', { name: 'Ligne 1, Résultat' }), '100000');
    await userEvent.clear(within(table).getByRole('textbox', { name: 'Ligne 2, puissanceFiscale' }));
    await userEvent.type(within(table).getByRole('textbox', { name: 'Ligne 2, puissanceFiscale' }), '>= 8');
    await userEvent.type(within(table).getByRole('textbox', { name: 'Ligne 2, Résultat' }), '150000');
    await userEvent.click(within(form).getByRole('button', { name: 'Enregistrer' }));

    expect(await within(form).findByRole('status')).toHaveTextContent('Modèle tarifaire enregistré.');
    expect(sent?.ifMatch).toBe('"3"');
    const { pricing, ...rest } = sent?.body ?? WITH_RC;
    expect(rest).toEqual(WITH_RC);
    expect(pricing).toEqual({
      variables: [
        { code: 'puissanceFiscale', label: { fr: 'Puissance fiscale' }, type: 'NUMBER', minimum: '1', maximum: '50' },
      ],
      tables: [
        {
          code: 'RC_BASE',
          hitPolicy: 'UNIQUE',
          inputs: ['puissanceFiscale'],
          rows: [
            { when: ['< 8'], result: '100000' },
            { when: ['>= 8'], result: '150000' },
          ],
        },
      ],
      coverages: [],
      tests: [],
    });
  });

  it('saisit la liste des valeurs d’une variable texte séparées par des virgules', async () => {
    let sent: ProductDefinition | undefined;
    server.use(
      ...draftApi(() => draft(WITH_RC)).handlers,
      http.put(`${API}${VERSION_PATH}/definition`, async ({ request }) => {
        sent = (await request.json()) as ProductDefinition;
        return HttpResponse.json(draft(sent), { headers: { ETag: '"4"' } });
      }),
    );
    renderStudio('fr', PAGE);

    const form = await openPricingEditor();
    await userEvent.click(within(form).getByRole('button', { name: 'Ajouter une variable' }));
    const variable = within(form).getByRole('group', { name: 'Variable 1' });
    await userEvent.type(within(variable).getByRole('textbox', { name: 'Code' }), 'energie');
    await userEvent.selectOptions(within(variable).getByRole('combobox', { name: 'Type' }), 'TEXT');
    const values = within(variable).getByRole('textbox', { name: 'Valeurs (séparées par des virgules)' });
    await userEvent.type(values, 'ESSENCE, DIESEL,GPL');
    expect(values).toHaveValue('ESSENCE, DIESEL,GPL');
    await userEvent.click(within(form).getByRole('button', { name: 'Enregistrer' }));

    await within(form).findByRole('status');
    expect(sent?.pricing?.variables?.[0]?.values).toEqual(['ESSENCE', 'DIESEL', 'GPL']);
  });

  it('affiche une erreur 400 sous la cellule désignée par son pointeur', async () => {
    server.use(
      ...draftApi(() => draft(WITH_TABLE)).handlers,
      http.put(`${API}${VERSION_PATH}/definition`, () =>
        HttpResponse.json(
          problem(400, 'Requête invalide', [
            { pointer: '/pricing/tables/0/rows/1/result', code: 'INVALID_DECIMAL', message: 'Nombre décimal attendu.' },
          ]),
          { status: 400, headers: { 'Content-Type': 'application/problem+json' } },
        ),
      ),
    );
    renderStudio('fr', PAGE);

    const form = await openPricingEditor();
    await userEvent.click(within(form).getByRole('button', { name: 'Enregistrer' }));

    const table = within(form).getByRole('group', { name: 'Table 1' });
    const result = within(table).getByRole('textbox', { name: 'Ligne 2, Résultat' });
    expect(await within(table).findByText('Nombre décimal attendu.')).toBeInTheDocument();
    expect(result).toHaveAccessibleDescription('Nombre décimal attendu.');
    expect(result).toHaveAttribute('aria-invalid', 'true');
  });

  it('propose de recharger une version modifiée ailleurs sans effacer la saisie avant confirmation', async () => {
    server.use(
      ...draftApi(() => draft(WITH_TABLE)).handlers,
      http.put(`${API}${VERSION_PATH}/definition`, () =>
        HttpResponse.json(problem(412, 'Version modifiée entre-temps'), {
          status: 412,
          headers: { 'Content-Type': 'application/problem+json' },
        }),
      ),
    );
    renderStudio('fr', PAGE);

    const form = await openPricingEditor();
    const variable = within(form).getByRole('group', { name: 'Variable 1' });
    await userEvent.type(within(variable).getByRole('textbox', { name: 'Maximum' }), '50');
    await userEvent.click(within(form).getByRole('button', { name: 'Enregistrer' }));

    const alert = await screen.findByRole('alert');
    expect(alert).toHaveTextContent(/modifiée par quelqu’un d’autre/);
    expect(within(alert).getByRole('button', { name: 'Recharger' })).toBeInTheDocument();
    expect(within(variable).getByRole('textbox', { name: 'Maximum' })).toHaveValue('50');

    await userEvent.click(within(alert).getByRole('button', { name: 'Recharger' }));

    expect(await within(variable).findByRole('textbox', { name: 'Maximum' })).toHaveValue('');
    expect(screen.queryByRole('alert')).not.toBeInTheDocument();
  });

  it('enregistre les étapes TABLE puis COEFFICIENTS de RC et un jeu de test, puis montre le constat PRICING', async () => {
    let checks: ChecksReport = FAILED_CHECKS;
    let sent: ProductDefinition | undefined;
    server.use(
      ...draftApi(() => draft(WITH_TABLE), () => checks).handlers,
      http.put(`${API}${VERSION_PATH}/definition`, async ({ request }) => {
        sent = (await request.json()) as ProductDefinition;
        checks = {
          passed: false,
          checks: [
            {
              code: 'PRICING',
              status: 'FAILED',
              findings: [{ pointer: '/pricing/coverages/0/steps/1/factors/0/when', message: 'Condition CEL invalide.' }],
            },
          ],
        };
        return HttpResponse.json(draft(sent), { headers: { ETag: '"4"' } });
      }),
    );
    renderStudio('fr', PAGE);

    const form = await openPricingEditor();
    const rc = within(form).getByRole('group', { name: 'Étapes : Responsabilité civile' });
    await userEvent.selectOptions(within(rc).getByRole('combobox', { name: 'Nouvelle étape' }), 'TABLE');
    await userEvent.click(within(rc).getByRole('button', { name: 'Ajouter l’étape' }));
    const first = within(rc).getByRole('group', { name: 'Étape 1 — Table' });
    await userEvent.selectOptions(within(first).getByRole('combobox', { name: 'Table' }), 'RC_BASE');
    await userEvent.selectOptions(within(rc).getByRole('combobox', { name: 'Nouvelle étape' }), 'COEFFICIENTS');
    await userEvent.click(within(rc).getByRole('button', { name: 'Ajouter l’étape' }));
    const second = within(rc).getByRole('group', { name: 'Étape 2 — Coefficients' });
    await userEvent.click(within(second).getByRole('button', { name: 'Ajouter un coefficient' }));
    await userEvent.type(within(second).getByRole('textbox', { name: 'Code du coefficient 1' }), 'PUISSANT');
    await userEvent.type(within(second).getByRole('textbox', { name: 'Condition du coefficient 1' }), 'puissanceFiscale >= 10');
    await userEvent.type(within(second).getByRole('textbox', { name: 'Valeur du coefficient 1' }), '1.1');

    await userEvent.click(within(form).getByRole('button', { name: 'Ajouter un jeu de test' }));
    const test = within(form).getByRole('group', { name: 'Jeu de test 1' });
    await userEvent.type(within(test).getByRole('textbox', { name: 'Code' }), 'T7CV');
    expect(within(test).getByRole('combobox', { name: 'Formule' })).toHaveValue('TIERS');
    await userEvent.type(within(test).getByRole('textbox', { name: 'Puissance fiscale' }), '7');
    await userEvent.type(within(test).getByRole('textbox', { name: 'Prime attendue — Responsabilité civile' }), '100000');
    await userEvent.type(within(test).getByRole('textbox', { name: 'Prime totale attendue' }), '100000');
    await userEvent.click(within(form).getByRole('button', { name: 'Enregistrer' }));

    expect(await within(form).findByText('Condition CEL invalide.')).toBeInTheDocument();
    expect(sent?.pricing?.coverages).toEqual([
      {
        coverage: 'RC',
        steps: [
          { type: 'TABLE', table: 'RC_BASE', into: 'premium' },
          { type: 'COEFFICIENTS', factors: [{ code: 'PUISSANT', when: 'puissanceFiscale >= 10', factor: '1.1' }] },
        ],
      },
    ]);
    expect(sent?.pricing?.tests).toEqual([
      {
        code: 'T7CV',
        plan: 'TIERS',
        options: [],
        inputs: { puissanceFiscale: 7 },
        expected: { coverages: { RC: '100000' }, total: '100000' },
      },
    ]);
  });

  it('un plancher prend le tarif minimum RC du pack et un jeu de test sa prime TTC attendue', async () => {
    let sent: ProductDefinition | undefined;
    server.use(
      ...draftApi(() => draft(WITH_TABLE)).handlers,
      http.put(`${API}${VERSION_PATH}/definition`, async ({ request }) => {
        sent = (await request.json()) as ProductDefinition;
        return HttpResponse.json(draft(sent), { headers: { ETag: '"4"' } });
      }),
    );
    renderStudio('fr', PAGE);

    const form = await openPricingEditor();
    const rc = within(form).getByRole('group', { name: 'Étapes : Responsabilité civile' });
    await userEvent.selectOptions(within(rc).getByRole('combobox', { name: 'Nouvelle étape' }), 'FLOOR');
    await userEvent.click(within(rc).getByRole('button', { name: 'Ajouter l’étape' }));
    const floor = within(rc).getByRole('group', { name: 'Étape 1 — Minimum' });
    const origin = within(floor).getByRole('combobox', { name: 'Origine du minimum' });
    expect(origin).toHaveValue('FIXED');
    expect(within(floor).getByRole('textbox', { name: 'Prime minimale' })).toBeInTheDocument();
    await userEvent.selectOptions(origin, 'Tarif minimum RC du pack');
    expect(within(floor).queryByRole('textbox', { name: 'Prime minimale' })).not.toBeInTheDocument();

    await userEvent.click(within(form).getByRole('button', { name: 'Ajouter un jeu de test' }));
    const test = within(form).getByRole('group', { name: 'Jeu de test 1' });
    await userEvent.type(within(test).getByRole('textbox', { name: 'Code' }), 'T10CV');
    await userEvent.type(within(test).getByRole('textbox', { name: 'Puissance fiscale' }), '10');
    await userEvent.type(within(test).getByRole('textbox', { name: 'Prime attendue — Responsabilité civile' }), '150000');
    await userEvent.type(within(test).getByRole('textbox', { name: 'Prime totale attendue' }), '150000');
    await userEvent.type(within(test).getByRole('textbox', { name: 'Prime TTC attendue (facultative)' }), '174300');
    await userEvent.click(within(form).getByRole('button', { name: 'Enregistrer' }));

    expect(await within(form).findByRole('status')).toHaveTextContent('Modèle tarifaire enregistré.');
    expect(sent?.pricing?.coverages).toEqual([{ coverage: 'RC', steps: [{ type: 'FLOOR', source: 'JURISDICTION_PACK' }] }]);
    expect(sent?.pricing?.tests?.[0]?.expected).toEqual({
      coverages: { RC: '150000' },
      total: '150000',
      invoiceTotal: '174300',
    });
  });

  it('les erreurs sur l’origine du plancher et la prime TTC attendue s’affichent sous leur champ', async () => {
    const withPackFloor: ProductDefinition = {
      ...WITH_TABLE,
      pricing: {
        ...WITH_TABLE.pricing!,
        coverages: [{ coverage: 'RC', steps: [{ type: 'FLOOR', source: 'JURISDICTION_PACK' }] }],
        tests: [
          {
            code: 'T10CV',
            plan: 'TIERS',
            inputs: { puissanceFiscale: 10 },
            expected: { coverages: { RC: '150000' }, total: '150000', invoiceTotal: '-1' },
          },
        ],
      },
    };
    server.use(
      ...draftApi(() => draft(withPackFloor)).handlers,
      http.put(`${API}${VERSION_PATH}/definition`, () =>
        HttpResponse.json(
          problem(400, 'Requête invalide', [
            { pointer: '/pricing/coverages/0/steps/0/source', code: 'UNKNOWN_VALUE', message: 'Origine inconnue.' },
            { pointer: '/pricing/tests/0/expected/invoiceTotal', code: 'INVALID_FORMAT', message: 'Montant positif attendu.' },
          ]),
          { status: 400, headers: { 'Content-Type': 'application/problem+json' } },
        ),
      ),
    );
    renderStudio('fr', PAGE);

    const form = await openPricingEditor();
    await userEvent.click(within(form).getByRole('button', { name: 'Enregistrer' }));

    const floor = within(form).getByRole('group', { name: 'Étape 1 — Minimum' });
    expect(await within(floor).findByText('Origine inconnue.')).toBeInTheDocument();
    expect(within(floor).getByRole('combobox', { name: 'Origine du minimum' })).toHaveAccessibleDescription(
      'Origine inconnue.',
    );
    const ttc = within(form).getByRole('textbox', { name: 'Prime TTC attendue (facultative)' });
    expect(ttc).toHaveValue('-1');
    expect(ttc).toHaveAccessibleDescription('Montant positif attendu.');
    const alert = screen.getByRole('alert');
    expect(alert).not.toHaveTextContent('Origine inconnue.');
    expect(alert).not.toHaveTextContent('Montant positif attendu.');
  });

  it('n’offre pas l’édition de la tarification sans le gabarit du serveur', async () => {
    server.use(...draftApi(() => ({ ...draft(WITH_TABLE), _templates: {} })).handlers);
    renderStudio('fr', PAGE);

    await userEvent.click(await screen.findByRole('tab', { name: 'Tarification' }));

    expect(await screen.findByRole('table', { name: /RC_BASE/ })).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Modifier la tarification' })).not.toBeInTheDocument();
  });

  it('enregistre un ajustement, une durée par table, la variable de durée et deux options de fractionnement', async () => {
    const withTermVariables: ProductDefinition = {
      ...WITH_TABLE,
      pricing: {
        ...WITH_TABLE.pricing!,
        variables: [
          ...WITH_TABLE.pricing!.variables!,
          { code: 'remise', label: { fr: 'Remise' }, type: 'NUMBER', minimum: '-20', maximum: '0' },
          { code: 'dureeMois', label: { fr: 'Durée' }, type: 'NUMBER', minimum: '1', maximum: '12' },
          { code: 'fractionnement', label: { fr: 'Fractionnement' }, type: 'TEXT', values: ['ANNUEL', 'MENSUEL'] },
        ],
        tables: [
          ...WITH_TABLE.pricing!.tables!,
          { code: 'COURT_TERME', hitPolicy: 'FIRST', inputs: ['dureeMois'], rows: [{ when: ['-'], result: '1' }] },
        ],
      },
    };
    let sent: ProductDefinition | undefined;
    server.use(
      ...draftApi(() => draft(withTermVariables)).handlers,
      http.put(`${API}${VERSION_PATH}/definition`, async ({ request }) => {
        sent = (await request.json()) as ProductDefinition;
        return HttpResponse.json(draft(sent), { headers: { ETag: '"4"' } });
      }),
    );
    renderStudio('fr', PAGE);

    const form = await openPricingEditor();
    const rc = within(form).getByRole('group', { name: 'Étapes : Responsabilité civile' });
    await userEvent.selectOptions(within(rc).getByRole('combobox', { name: 'Nouvelle étape' }), 'ADJUSTMENT');
    await userEvent.click(within(rc).getByRole('button', { name: 'Ajouter l’étape' }));
    const adjustment = within(rc).getByRole('group', { name: 'Étape 1 — Ajustement en pourcentage' });
    expect(
      within(within(adjustment).getByRole('combobox', { name: 'Variable du pourcentage' }))
        .getAllByRole('option')
        .map((option) => option.textContent),
    ).toEqual(['—', 'puissanceFiscale', 'remise', 'dureeMois']);
    await userEvent.selectOptions(within(adjustment).getByRole('combobox', { name: 'Variable du pourcentage' }), 'remise');
    await userEvent.selectOptions(within(rc).getByRole('combobox', { name: 'Nouvelle étape' }), 'DURATION');
    await userEvent.click(within(rc).getByRole('button', { name: 'Ajouter l’étape' }));
    const duration = within(rc).getByRole('group', { name: 'Étape 2 — Court terme' });
    expect(within(duration).getByRole('combobox', { name: 'Table de court terme' })).toHaveDisplayValue(
      'Prorata de la durée',
    );
    await userEvent.selectOptions(within(duration).getByRole('combobox', { name: 'Table de court terme' }), 'COURT_TERME');

    const term = within(form).getByRole('group', { name: 'Durée et fractionnement' });
    await userEvent.selectOptions(within(term).getByRole('combobox', { name: 'Variable de durée' }), 'dureeMois');
    await userEvent.selectOptions(within(term).getByRole('combobox', { name: 'Variable de fractionnement' }), 'fractionnement');
    await userEvent.click(within(term).getByRole('button', { name: 'Ajouter une option' }));
    await userEvent.click(within(term).getByRole('button', { name: 'Ajouter une option' }));
    await userEvent.selectOptions(within(term).getByRole('combobox', { name: 'Valeur de l’option 1' }), 'ANNUEL');
    await userEvent.selectOptions(within(term).getByRole('combobox', { name: 'Valeur de l’option 2' }), 'MENSUEL');
    await userEvent.selectOptions(within(term).getByRole('combobox', { name: 'Période de l’option 2' }), '1');
    const loading = within(term).getByRole('textbox', { name: 'Majoration de l’option 2 (%)' });
    await userEvent.clear(loading);
    await userEvent.type(loading, '8');
    await userEvent.click(within(form).getByRole('button', { name: 'Enregistrer' }));

    expect(await within(form).findByRole('status')).toHaveTextContent('Modèle tarifaire enregistré');
    expect(sent?.pricing?.coverages).toEqual([
      {
        coverage: 'RC',
        steps: [
          { type: 'ADJUSTMENT', variable: 'remise' },
          { type: 'DURATION', table: 'COURT_TERME' },
        ],
      },
    ]);
    expect(sent?.pricing?.term).toEqual({ variable: 'dureeMois' });
    expect(sent?.pricing?.instalments).toEqual({
      variable: 'fractionnement',
      options: [
        { value: 'ANNUEL', months: 12, loading: '0' },
        { value: 'MENSUEL', months: 1, loading: '8' },
      ],
    });
  });

  it('retire le fractionnement et la durée ; leurs erreurs s’affichent sous leur champ', async () => {
    const withInstalments: ProductDefinition = {
      ...WITH_TABLE,
      pricing: {
        ...WITH_TABLE.pricing!,
        variables: [
          ...WITH_TABLE.pricing!.variables!,
          { code: 'fractionnement', label: { fr: 'Fractionnement' }, type: 'TEXT', values: ['ANNUEL'] },
        ],
        term: { variable: 'puissanceFiscale' },
        instalments: { variable: 'fractionnement', options: [{ value: 'ANNUEL', months: 12, loading: '0' }] },
      },
    };
    const bodies: ProductDefinition[] = [];
    server.use(
      ...draftApi(() => draft(withInstalments)).handlers,
      http.put(`${API}${VERSION_PATH}/definition`, async ({ request }) => {
        bodies.push((await request.json()) as ProductDefinition);
        if (bodies.length === 1) {
          return HttpResponse.json(
            problem(400, 'Requête invalide', [
              { pointer: '/pricing/term/variable', code: 'INVALID_VALUE', message: 'Durée entre 1 et 12 mois.' },
              { pointer: '/pricing/instalments/options/0/months', code: 'INVALID_VALUE', message: 'Période invalide.' },
            ]),
            { status: 400, headers: { 'Content-Type': 'application/problem+json' } },
          );
        }
        return HttpResponse.json(draft(bodies.at(-1)!), { headers: { ETag: '"4"' } });
      }),
    );
    renderStudio('fr', PAGE);

    const form = await openPricingEditor();
    await userEvent.click(within(form).getByRole('button', { name: 'Enregistrer' }));
    const term = within(form).getByRole('group', { name: 'Durée et fractionnement' });
    expect(await within(term).findByRole('combobox', { name: 'Variable de durée' })).toHaveAccessibleDescription(
      'Durée entre 1 et 12 mois.',
    );
    expect(within(term).getByRole('combobox', { name: 'Période de l’option 1' })).toHaveAccessibleDescription(
      'Période invalide.',
    );
    expect(screen.getByRole('alert')).not.toHaveTextContent('Période invalide.');

    await userEvent.selectOptions(within(term).getByRole('combobox', { name: 'Variable de durée' }), '');
    await userEvent.selectOptions(within(term).getByRole('combobox', { name: 'Variable de fractionnement' }), '');
    expect(within(term).queryByRole('button', { name: 'Ajouter une option' })).not.toBeInTheDocument();
    await userEvent.click(within(form).getByRole('button', { name: 'Enregistrer' }));

    expect(await within(form).findByRole('status')).toHaveTextContent('Modèle tarifaire enregistré');
    expect(bodies[1]?.pricing).not.toHaveProperty('term');
    expect(bodies[1]?.pricing).not.toHaveProperty('instalments');
  });
  it('l_editeur_ajoute_une_regle_de_renvoi_et_l_enregistre', async () => {
    const sent: ProductDefinition[] = [];
    server.use(
      ...draftApi(() => draft(WITH_TABLE)).handlers,
      http.put(`${API}${VERSION_PATH}/definition`, async ({ request }) => {
        const body = (await request.json()) as ProductDefinition;
        sent.push(body);
        if (sent.length === 1) {
          return HttpResponse.json(
            problem(400, 'Définition invalide', [
              { pointer: '/pricing/rules/0/condition', code: 'INVALID_EXPRESSION', message: 'Variable inconnue : valeur.' },
            ]),
            { status: 400, headers: { 'Content-Type': 'application/problem+json' } },
          );
        }
        return HttpResponse.json(draft(body), { headers: { ETag: '"4"' } });
      }),
    );
    renderStudio('fr', PAGE);

    const form = await openPricingEditor();
    await userEvent.click(within(form).getByRole('button', { name: 'Ajouter une règle' }));
    const rule = within(form).getByRole('group', { name: 'Règle 1' });
    expect(within(rule).getByRole('combobox', { name: 'Effet' })).toHaveDisplayValue('Renvoi');
    await userEvent.selectOptions(within(rule).getByRole('combobox', { name: 'Effet' }), 'WARNING');
    expect(within(rule).queryByRole('combobox', { name: 'Niveau de renvoi' })).not.toBeInTheDocument();
    await userEvent.selectOptions(within(rule).getByRole('combobox', { name: 'Effet' }), 'REFERRAL');
    await userEvent.type(within(rule).getByRole('textbox', { name: 'Code' }), 'PUISSANCE_ELEVEE');
    await userEvent.type(within(rule).getByRole('textbox', { name: 'Condition' }), 'valeur > 20.0');
    await userEvent.type(within(rule).getByRole('textbox', { name: 'Message (fr)' }), 'Puissance élevée.');
    await userEvent.type(within(rule).getByRole('textbox', { name: 'Message (en)' }), 'High horsepower.');
    await userEvent.selectOptions(within(rule).getByRole('combobox', { name: 'Niveau de renvoi' }), '2');
    await userEvent.click(within(form).getByRole('button', { name: 'Enregistrer' }));

    const condition = within(rule).getByRole('textbox', { name: 'Condition' });
    expect(await within(rule).findByText('Variable inconnue : valeur.')).toBeInTheDocument();
    expect(condition).toHaveAttribute('aria-invalid', 'true');
    await userEvent.clear(condition);
    await userEvent.type(condition, 'puissanceFiscale > 20.0');
    await userEvent.click(within(form).getByRole('button', { name: 'Enregistrer' }));

    expect(await within(form).findByRole('status')).toHaveTextContent('Modèle tarifaire enregistré');
    expect(sent[1]?.pricing?.rules).toEqual([
      {
        code: 'PUISSANCE_ELEVEE',
        effect: 'REFERRAL',
        condition: 'puissanceFiscale > 20.0',
        message: { fr: 'Puissance élevée.', en: 'High horsepower.' },
        level: 2,
      },
    ]);
    expect(sent[1]?.pricing?.tables).toEqual(WITH_TABLE.pricing?.tables);
  });
});
