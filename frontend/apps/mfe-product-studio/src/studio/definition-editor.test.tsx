import type { ChecksReport, Problem, ProductDefinition } from '@skyrocket/api-client';
import { studioVersion } from '@skyrocket/api-client/testing';
import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';
import { setupServer } from 'msw/node';
import { afterAll, afterEach, beforeAll, describe, expect, it } from 'vitest';
import { API, draft, draftApi, FAILED_CHECKS, renderStudio, VERSION_PATH } from './test-utils';

const server = setupServer();
beforeAll(() => server.listen({ onUnhandledFrame: 'error' }));
afterEach(() => server.resetHandlers());
afterAll(() => server.close());

const PAGE = '/produits/atelier/AUTO-TEST-GN/1.0';

const FAILED = FAILED_CHECKS;
const PASSED: ChecksReport = { passed: true, checks: [{ code: 'STRUCTURE', status: 'PASSED', findings: [] }] };

const WITH_RC: ProductDefinition = {
  name: { fr: 'Auto Test Guinée', en: 'Test Car Guinea' },
  coverages: [{ code: 'RC', name: { fr: 'Responsabilité civile' }, nature: 'LIABILITY', mandatoryByLaw: true }],
  plans: [],
};

async function openEditor() {
  await userEvent.click(await screen.findByRole('button', { name: 'Modifier la définition' }));
  return screen.findByRole('form', { name: 'Définition du produit' });
}

describe('atelier : éditeur de définition', () => {
  it('enregistre une garantie et une formule qui l’inclut, avec l’ETag courant', async () => {
    let checks = FAILED;
    const api = draftApi(() => draft(), () => checks);
    let sent: { ifMatch: string | null; body: unknown } | undefined;
    server.use(
      ...api.handlers,
      http.put(`${API}${VERSION_PATH}/definition`, async ({ request }) => {
        const body = (await request.json()) as ProductDefinition;
        sent = { ifMatch: request.headers.get('if-match'), body };
        checks = PASSED;
        return HttpResponse.json(draft(body), { headers: { ETag: '"4"' } });
      }),
    );
    renderStudio('fr', PAGE);

    const form = await openEditor();
    expect(within(form).getByRole('textbox', { name: 'Nom (français)' })).toHaveValue('Auto Test Guinée');

    await userEvent.click(within(form).getByRole('button', { name: 'Ajouter une garantie' }));
    const coverage = within(form).getByRole('group', { name: 'Garantie 1' });
    await userEvent.type(within(coverage).getByRole('textbox', { name: 'Code' }), 'RC');
    await userEvent.type(within(coverage).getByRole('textbox', { name: 'Libellé (français)' }), 'Responsabilité civile');
    await userEvent.selectOptions(within(coverage).getByRole('combobox', { name: 'Nature' }), 'LIABILITY');
    await userEvent.click(within(coverage).getByRole('checkbox', { name: 'Obligatoire par la loi' }));
    await userEvent.click(within(coverage).getByRole('button', { name: 'Ajouter un plafond' }));
    await userEvent.selectOptions(within(coverage).getByRole('combobox', { name: 'Type de plafond 1' }), 'UNLIMITED');
    await userEvent.click(within(coverage).getByRole('button', { name: 'Ajouter une franchise' }));
    const amount = within(coverage).getByRole('textbox', { name: 'Montant de la franchise 1' });
    await userEvent.type(amount, '250 000,50');
    expect(amount).toHaveValue('25000050');
    await userEvent.clear(amount);
    await userEvent.type(amount, '250000');
    expect(within(coverage).getByText(/250\s000\sFG/)).toBeInTheDocument();

    await userEvent.click(within(form).getByRole('button', { name: 'Ajouter une formule' }));
    const plan = within(form).getByRole('group', { name: 'Formule 1' });
    await userEvent.type(within(plan).getByRole('textbox', { name: 'Code' }), 'TIERS');
    await userEvent.type(within(plan).getByRole('textbox', { name: 'Nom (français)' }), 'Tiers');
    await userEvent.selectOptions(within(form).getByRole('combobox', { name: 'Tiers · Responsabilité civile' }), 'INCLUDED');

    expect(await within(form).findByText('Des contrôles sont en échec : la version ne peut pas être soumise.')).toBeInTheDocument();
    await userEvent.click(within(form).getByRole('button', { name: 'Enregistrer' }));

    expect(await within(form).findByText('Tous les contrôles sont satisfaits.')).toBeInTheDocument();
    expect(screen.getByRole('status')).toHaveTextContent('Définition enregistrée.');
    expect(sent?.ifMatch).toBe('"3"');
    expect(sent?.body).toEqual({
      name: { fr: 'Auto Test Guinée', en: 'Test Car Guinea' },
      coverages: [
        {
          code: 'RC',
          name: { fr: 'Responsabilité civile' },
          nature: 'LIABILITY',
          mandatoryByLaw: true,
          limits: [{ basis: 'PER_CLAIM', type: 'UNLIMITED' }],
          deductibles: [{ type: 'FIXED', amount: { amount: '250000', currency: 'GNF' } }],
        },
      ],
      plans: [{ code: 'TIERS', name: { fr: 'Tiers' }, coverages: [{ coverageCode: 'RC', inclusion: 'INCLUDED' }] }],
    });
  });

  it('saisit le taux courtier de la garantie RC', async () => {
    let sent: ProductDefinition | undefined;
    server.use(
      ...draftApi(() => draft(WITH_RC)).handlers,
      http.put(`${API}${VERSION_PATH}/definition`, async ({ request }) => {
        sent = (await request.json()) as ProductDefinition;
        return HttpResponse.json(draft(sent), { headers: { ETag: '"4"' } });
      }),
    );
    renderStudio('fr', PAGE);

    const form = await openEditor();
    const coverage = within(form).getByRole('group', { name: 'Garantie 1' });
    const distribution = within(coverage).getByRole('group', { name: 'Distribution' });
    await userEvent.click(within(distribution).getByRole('button', { name: 'Ajouter un taux' }));
    await userEvent.selectOptions(within(distribution).getByRole('combobox', { name: 'Canal 1' }), 'Courtier');
    await userEvent.type(within(distribution).getByRole('textbox', { name: 'Taux 1 (%)' }), '12');
    await userEvent.click(within(distribution).getByRole('button', { name: 'Ajouter un taux' }));
    expect(
      within(within(distribution).getByRole('combobox', { name: 'Canal 2' })).queryByRole('option', { name: 'Courtier' }),
    ).not.toBeInTheDocument();
    await userEvent.click(within(distribution).getByRole('button', { name: 'Retirer le taux 2' }));
    await userEvent.click(within(form).getByRole('button', { name: 'Enregistrer' }));

    await waitFor(() => expect(sent).toBeDefined());
    expect(sent?.coverages[0]?.commissions).toEqual([{ channel: 'BROKER', percent: '12' }]);
  });

  it('affiche sous le taux l’erreur 400 de son pointeur', async () => {
    const invalid: Problem = {
      type: 'https://api.skyrocket.example/problems/validation-failed',
      title: 'Requête invalide',
      status: 400,
      code: 'VALIDATION_FAILED',
      retryable: false,
      errors: [{ pointer: '/coverages/0/commissions/0/percent', code: 'REQUIRED', message: 'Taux obligatoire.' }],
    };
    server.use(
      ...draftApi(() => draft(WITH_RC)).handlers,
      http.put(`${API}${VERSION_PATH}/definition`, () =>
        HttpResponse.json(invalid, { status: 400, headers: { 'Content-Type': 'application/problem+json' } }),
      ),
    );
    renderStudio('fr', PAGE);

    const form = await openEditor();
    const distribution = within(within(form).getByRole('group', { name: 'Garantie 1' })).getByRole('group', {
      name: 'Distribution',
    });
    await userEvent.click(within(distribution).getByRole('button', { name: 'Ajouter un taux' }));
    await userEvent.click(within(form).getByRole('button', { name: 'Enregistrer' }));

    const percent = within(distribution).getByRole('textbox', { name: 'Taux 1 (%)' });
    await waitFor(() => expect(percent).toHaveAccessibleDescription('Taux obligatoire.'));
  });

  it('affiche une erreur 400 à côté du champ désigné par son pointeur', async () => {
    const invalid: Problem = {
      type: 'https://api.skyrocket.example/problems/validation-failed',
      title: 'Requête invalide',
      status: 400,
      code: 'VALIDATION_FAILED',
      retryable: false,
      errors: [{ pointer: '/coverages/0/taxCategory', code: 'TOO_LONG', message: '64 caractères au plus.' }],
    };
    server.use(
      ...draftApi(() => draft(WITH_RC)).handlers,
      http.put(`${API}${VERSION_PATH}/definition`, () =>
        HttpResponse.json(invalid, { status: 400, headers: { 'Content-Type': 'application/problem+json' } }),
      ),
    );
    renderStudio('fr', PAGE);

    const form = await openEditor();
    const coverage = within(form).getByRole('group', { name: 'Garantie 1' });
    const tax = within(coverage).getByRole('textbox', { name: 'Catégorie fiscale' });
    await userEvent.type(tax, 'TSCA');
    await userEvent.click(within(form).getByRole('button', { name: 'Enregistrer' }));

    expect(await within(coverage).findByText('64 caractères au plus.')).toBeInTheDocument();
    expect(tax).toHaveAccessibleDescription('64 caractères au plus.');
    expect(tax).toHaveAttribute('aria-invalid', 'true');
  });

  it('propose de recharger une version modifiée ailleurs sans effacer la saisie avant confirmation', async () => {
    let current = draft(WITH_RC);
    const api = draftApi(() => current);
    server.use(
      ...api.handlers,
      http.put(`${API}${VERSION_PATH}/definition`, () =>
        HttpResponse.json(
          {
            type: 'https://api.skyrocket.example/problems/precondition-failed',
            title: 'Version modifiée entre-temps',
            status: 412,
            code: 'PRECONDITION_FAILED',
            retryable: false,
          } satisfies Problem,
          { status: 412, headers: { 'Content-Type': 'application/problem+json' } },
        ),
      ),
    );
    renderStudio('fr', PAGE);

    const form = await openEditor();
    const coverage = within(form).getByRole('group', { name: 'Garantie 1' });
    await userEvent.type(within(coverage).getByRole('textbox', { name: 'Code réglementaire' }), 'CIMA-200');
    await userEvent.click(within(form).getByRole('button', { name: 'Enregistrer' }));

    const alert = await screen.findByRole('alert');
    expect(alert).toHaveTextContent(/modifiée par quelqu’un d’autre/);
    expect(within(coverage).getByRole('textbox', { name: 'Code réglementaire' })).toHaveValue('CIMA-200');

    current = draft({ ...WITH_RC, coverages: [{ code: 'VOL', name: { fr: 'Vol' }, nature: 'THEFT' }] });
    const reads = api.reads.version;
    await userEvent.click(within(alert).getByRole('button', { name: 'Recharger' }));

    expect(await within(form).findByDisplayValue('VOL')).toBeInTheDocument();
    expect(api.reads.version).toBe(reads + 1);
    expect(within(form).queryByDisplayValue('CIMA-200')).not.toBeInTheDocument();
    expect(screen.queryByRole('alert')).not.toBeInTheDocument();
  });

  it('renvoie le modèle tarifaire tel quel en enregistrant la définition', async () => {
    const pricing: ProductDefinition['pricing'] = {
      variables: [{ code: 'puissanceFiscale', label: { fr: 'Puissance fiscale' }, type: 'NUMBER' }],
      tables: [{ code: 'RC_BASE', hitPolicy: 'FIRST', inputs: ['puissanceFiscale'], rows: [{ when: ['-'], result: '100000' }] }],
      coverages: [{ coverage: 'RC', steps: [{ type: 'TABLE', table: 'RC_BASE', into: 'premium' }] }],
      tests: [],
    };
    let sent: ProductDefinition | undefined;
    server.use(
      ...draftApi(() => draft({ ...WITH_RC, pricing })).handlers,
      http.put(`${API}${VERSION_PATH}/definition`, async ({ request }) => {
        sent = (await request.json()) as ProductDefinition;
        return HttpResponse.json(draft(sent), { headers: { ETag: '"4"' } });
      }),
    );
    renderStudio('fr', PAGE);

    const form = await openEditor();
    await userEvent.type(within(form).getByRole('textbox', { name: 'Nom (anglais)' }), ' 2');
    await userEvent.click(within(form).getByRole('button', { name: 'Enregistrer' }));

    expect(await screen.findByRole('status')).toHaveTextContent('Définition enregistrée.');
    expect(sent?.name).toEqual({ fr: 'Auto Test Guinée', en: 'Test Car Guinea 2' });
    expect(sent?.pricing).toEqual(pricing);
  });

  it('n’offre pas l’édition sans le gabarit du serveur', async () => {
    server.use(...draftApi(() => studioVersion({ status: 'SUBMITTED' })).handlers);
    renderStudio('fr', PAGE);

    expect(await screen.findByRole('heading', { level: 1, name: 'Auto Test Guinée' })).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Modifier la définition' })).not.toBeInTheDocument();
  });
});
