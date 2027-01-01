import type { ChecksReport, HistoryPage, Problem, StudioVersion } from '@skyrocket/api-client';
import { studioVersion } from '@skyrocket/api-client/testing';
import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';
import { setupServer } from 'msw/node';
import { afterAll, afterEach, beforeAll, describe, expect, it } from 'vitest';
import { API, renderStudio, template, VERSION_PATH } from './test-utils';

const server = setupServer();
beforeAll(() => server.listen({ onUnhandledFrame: 'error' }));
afterEach(() => server.resetHandlers());
afterAll(() => server.close());

const PAGE = '/produits/atelier/AUTO-TEST-GN/1.0';

const TITLES = {
  fr: { approve: 'Donner le visa juridique', changes: 'Demander des corrections', reject: 'Rejeter' },
  en: { approve: 'Give legal approval', changes: 'Request changes', reject: 'Reject' },
};

/** Version soumise, vue par le directeur juridique : trois gabarits, titres dans la langue demandée. */
function submitted(language: 'fr' | 'en' = 'fr'): StudioVersion {
  const titles = TITLES[language];
  return studioVersion({
    status: 'SUBMITTED',
    checksPassed: true,
    _templates: {
      approveLegal: template('legal-review/approve', titles.approve, [
        { name: 'comment', required: false, type: 'textarea', maxLength: 2000 },
      ]),
      requestLegalChanges: template('legal-review/request-changes', titles.changes, [
        { name: 'comment', required: true, type: 'textarea', maxLength: 2000 },
      ]),
      reject: template('legal-review/reject', titles.reject, [
        { name: 'reason', required: true, type: 'textarea', maxLength: 2000 },
      ]),
    },
  });
}

/** Serveur de la version : sert `current()` avec l'ETag "3" et compte les lectures. */
function versionApi(current: () => StudioVersion) {
  const reads = { count: 0 };
  const handler = http.get(`${API}${VERSION_PATH}`, ({ request }) => {
    reads.count += 1;
    const language = request.headers.get('accept-language') === 'en' ? 'en' : 'fr';
    const version = current();
    return HttpResponse.json(version.status === 'SUBMITTED' ? submitted(language) : version, {
      headers: { ETag: '"3"' },
    });
  });
  return { handler, reads };
}

function actionsBar() {
  return screen.findByRole('group', { name: 'Actions' });
}

async function openChangesDialog() {
  await userEvent.click(within(await actionsBar()).getByRole('button', { name: 'Demander des corrections' }));
  return screen.getByRole('dialog', { name: 'Demander des corrections' });
}

describe('atelier : page d’une version', () => {
  it('affiche un bouton par gabarit reçu, dans l’ordre du serveur', async () => {
    server.use(versionApi(() => submitted()).handler);
    renderStudio('fr', PAGE);

    expect(await screen.findByRole('heading', { level: 1, name: 'Auto Test Guinée' })).toBeInTheDocument();
    expect(screen.getByText('AUTO-TEST-GN · version 1.0')).toBeInTheDocument();
    expect(screen.getByText('Soumise')).toBeInTheDocument();
    const buttons = within(await actionsBar()).getAllByRole('button');
    expect(buttons.map((button) => button.textContent)).toEqual([
      'Donner le visa juridique',
      'Demander des corrections',
      'Rejeter',
    ]);
  });

  it('exige le commentaire d’une demande de corrections puis affiche le nouveau statut', async () => {
    let sent: { ifMatch: string | null; key: string | null; body: unknown } | undefined;
    server.use(
      versionApi(() => submitted()).handler,
      http.post(`${API}${VERSION_PATH}/legal-review/request-changes`, async ({ request }) => {
        sent = {
          ifMatch: request.headers.get('if-match'),
          key: request.headers.get('idempotency-key'),
          body: await request.json(),
        };
        return HttpResponse.json(studioVersion({ status: 'CHANGES_REQUESTED' }), { headers: { ETag: '"4"' } });
      }),
    );
    renderStudio('fr', PAGE);

    const dialog = await openChangesDialog();
    const comment = within(dialog).getByRole('textbox', { name: /Commentaire/ });
    expect(comment).toBeRequired();
    const send = within(dialog).getByRole('button', { name: 'Envoyer' });
    expect(send).toBeDisabled();

    await userEvent.type(comment, 'Préciser le plafond de la garantie vol.');
    expect(send).toBeEnabled();
    await userEvent.click(send);

    expect(await screen.findByText('Corrections demandées')).toBeInTheDocument();
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    expect(sent?.ifMatch).toBe('"3"');
    expect(sent?.key).toMatch(/^[0-9a-f-]{36}$/);
    expect(sent?.body).toEqual({ comment: 'Préciser le plafond de la garantie vol.' });
  });

  it('réutilise la même clé d’idempotence quand l’utilisateur réessaie après une erreur réseau', async () => {
    const keys: (string | null)[] = [];
    server.use(
      versionApi(() => submitted()).handler,
      http.post(`${API}${VERSION_PATH}/legal-review/request-changes`, ({ request }) => {
        keys.push(request.headers.get('idempotency-key'));
        if (keys.length === 1) {
          return HttpResponse.error();
        }
        return HttpResponse.json(studioVersion({ status: 'CHANGES_REQUESTED' }), { headers: { ETag: '"4"' } });
      }),
    );
    renderStudio('fr', PAGE);

    const dialog = await openChangesDialog();
    await userEvent.type(within(dialog).getByRole('textbox', { name: /Commentaire/ }), 'Revoir la franchise.');
    await userEvent.click(within(dialog).getByRole('button', { name: 'Envoyer' }));

    expect(await within(dialog).findByRole('alert')).toHaveTextContent('L’envoi a échoué');
    await userEvent.click(within(dialog).getByRole('button', { name: 'Envoyer' }));

    expect(await screen.findByText('Corrections demandées')).toBeInTheDocument();
    expect(keys).toHaveLength(2);
    expect(keys[0]).not.toBeNull();
    expect(keys[1]).toBe(keys[0]);
  });

  it('envoie une nouvelle clé quand l’utilisateur corrige sa saisie après un refus', async () => {
    const keys: (string | null)[] = [];
    const refused: Problem = {
      type: 'https://api.skyrocket.example/problems/validation-failed',
      title: 'Requête invalide',
      status: 400,
      code: 'VALIDATION_FAILED',
      retryable: false,
      errors: [{ pointer: '/comment', code: 'TOO_LONG', message: 'Le commentaire est trop long.' }],
    };
    server.use(
      versionApi(() => submitted()).handler,
      http.post(`${API}${VERSION_PATH}/legal-review/request-changes`, ({ request }) => {
        keys.push(request.headers.get('idempotency-key'));
        if (keys.length === 1) {
          return HttpResponse.json(refused, { status: 400, headers: { 'Content-Type': 'application/problem+json' } });
        }
        return HttpResponse.json(studioVersion({ status: 'CHANGES_REQUESTED' }), { headers: { ETag: '"4"' } });
      }),
    );
    renderStudio('fr', PAGE);

    const dialog = await openChangesDialog();
    const comment = within(dialog).getByRole('textbox', { name: /Commentaire/ });
    await userEvent.type(comment, 'Trop long.');
    await userEvent.click(within(dialog).getByRole('button', { name: 'Envoyer' }));

    const alert = await within(dialog).findByRole('alert');
    expect(alert).toHaveTextContent('Requête invalide');
    expect(alert).toHaveTextContent('Le commentaire est trop long.');
    await userEvent.clear(comment);
    await userEvent.type(comment, 'Court.');
    await userEvent.click(within(dialog).getByRole('button', { name: 'Envoyer' }));

    expect(await screen.findByText('Corrections demandées')).toBeInTheDocument();
    expect(keys).toHaveLength(2);
    expect(keys[1]).not.toBe(keys[0]);
  });

  it('propose de recharger une version modifiée entre-temps (412)', async () => {
    let current: StudioVersion = submitted();
    const api = versionApi(() => current);
    const stale: Problem = {
      type: 'https://api.skyrocket.example/problems/precondition-failed',
      title: 'Version modifiée entre-temps',
      status: 412,
      code: 'PRECONDITION_FAILED',
      retryable: false,
    };
    server.use(
      api.handler,
      http.post(`${API}${VERSION_PATH}/legal-review/approve`, () =>
        HttpResponse.json(stale, { status: 412, headers: { 'Content-Type': 'application/problem+json' } }),
      ),
    );
    renderStudio('fr', PAGE);

    await userEvent.click(within(await actionsBar()).getByRole('button', { name: 'Donner le visa juridique' }));
    await userEvent.click(within(screen.getByRole('dialog')).getByRole('button', { name: 'Envoyer' }));

    const alert = await screen.findByRole('alert');
    expect(alert).toHaveTextContent('La version a changé, rechargez-la.');
    current = studioVersion({ status: 'LEGALLY_APPROVED' });
    const readsBefore = api.reads.count;
    await userEvent.click(within(alert).getByRole('button', { name: 'Recharger' }));

    expect(await screen.findByText('Visa juridique donné')).toBeInTheDocument();
    expect(api.reads.count).toBe(readsBefore + 1);
    expect(screen.queryByRole('alert')).not.toBeInTheDocument();
    expect(screen.queryByRole('group', { name: 'Actions' })).not.toBeInTheDocument();
  });

  it('liste les constats des contrôles en échec', async () => {
    const report: ChecksReport = {
      passed: false,
      checks: [
        { code: 'STRUCTURE', status: 'PASSED', findings: [] },
        {
          code: 'AMOUNTS',
          status: 'FAILED',
          findings: [{ pointer: '/coverages/0/limits/0/amount/amount', message: 'Le montant en GNF doit être entier.' }],
        },
      ],
    };
    server.use(
      versionApi(() => submitted()).handler,
      http.get(`${API}${VERSION_PATH}/checks`, () => HttpResponse.json(report)),
    );
    renderStudio('fr', PAGE);

    await userEvent.click(await screen.findByRole('tab', { name: 'Contrôles' }));

    const panel = await screen.findByRole('tabpanel', { name: 'Contrôles' });
    expect(await within(panel).findByText('Le montant en GNF doit être entier.')).toBeInTheDocument();
    expect(within(panel).getByText('/coverages/0/limits/0/amount/amount')).toBeInTheDocument();
    const amounts = within(panel).getByRole('listitem', { name: 'Montants' });
    expect(amounts).toHaveTextContent('En échec');
    expect(within(panel).getByRole('listitem', { name: 'Structure' })).toHaveTextContent('Satisfait');
  });

  it('nomme les contrôles du modèle tarifaire et des jeux de tests', async () => {
    const report: ChecksReport = {
      passed: false,
      checks: [
        { code: 'COMMISSIONS', status: 'PASSED', findings: [] },
        { code: 'PRICING', status: 'PASSED', findings: [] },
        {
          code: 'TESTS',
          status: 'FAILED',
          findings: [{ pointer: '/pricing/tests/0', message: 'Test TIERS : RC attendue 125000, obtenue 120000.' }],
        },
      ],
    };
    server.use(
      versionApi(() => submitted()).handler,
      http.get(`${API}${VERSION_PATH}/checks`, () => HttpResponse.json(report)),
    );
    renderStudio('fr', PAGE);

    await userEvent.click(await screen.findByRole('tab', { name: 'Contrôles' }));

    const panel = await screen.findByRole('tabpanel', { name: 'Contrôles' });
    expect(await within(panel).findByRole('listitem', { name: 'Modèle tarifaire' })).toHaveTextContent('Satisfait');
    expect(within(panel).getByRole('listitem', { name: 'Barème de commission' })).toHaveTextContent('Satisfait');
    expect(within(panel).getByRole('listitem', { name: 'Jeux de tests' })).toHaveTextContent('En échec');
  });

  it('affiche l’historique dans l’ordre du journal', async () => {
    const history: HistoryPage = {
      items: [
        { sequence: 11, occurredAt: '2027-11-02T09:00:00Z', action: 'VERSION_CREATED', actorName: 'Diallo (DT)', details: {} },
        {
          sequence: 12,
          occurredAt: '2027-11-03T10:15:00Z',
          action: 'VERSION_SUBMIT',
          actorName: 'Diallo (DT)',
          details: { from: 'DRAFT', to: 'SUBMITTED' },
        },
      ],
      nextCursor: null,
      _links: { self: { href: `${VERSION_PATH}/history` } },
    };
    server.use(
      versionApi(() => submitted()).handler,
      http.get(`${API}${VERSION_PATH}/history`, () => HttpResponse.json(history)),
    );
    renderStudio('fr', PAGE);

    await userEvent.click(await screen.findByRole('tab', { name: 'Historique' }));

    const panel = await screen.findByRole('tabpanel', { name: 'Historique' });
    const table = await within(panel).findByRole('table');
    const entries = within(table).getAllByRole('row').slice(1);
    expect(entries).toHaveLength(2);
    expect(entries[0]).toHaveTextContent('Version créée');
    expect(entries[0]).toHaveTextContent('Diallo (DT)');
    expect(entries[1]).toHaveTextContent('Soumise aux visas');
    expect(entries[1]).toHaveTextContent('Brouillon → Soumise');
  });

  it('parle anglais quand le shell est en anglais', async () => {
    server.use(versionApi(() => submitted()).handler);
    renderStudio('en', PAGE);

    expect(await screen.findByRole('heading', { level: 1, name: 'Test Car Guinea' })).toBeInTheDocument();
    expect(screen.getByText('Submitted')).toBeInTheDocument();
    expect(screen.getByRole('tab', { name: 'Definition' })).toHaveAttribute('aria-selected', 'true');
    expect(screen.getByRole('tab', { name: 'Checks' })).toBeInTheDocument();
    expect(screen.getByRole('tab', { name: 'History' })).toBeInTheDocument();
    const buttons = within(await screen.findByRole('group', { name: 'Actions' })).getAllByRole('button');
    expect(buttons.map((button) => button.textContent)).toEqual(['Give legal approval', 'Request changes', 'Reject']);
    await userEvent.click(buttons[1]!);
    const dialog = screen.getByRole('dialog', { name: 'Request changes' });
    expect(within(dialog).getByRole('textbox', { name: /Comment/ })).toBeRequired();
    expect(within(dialog).getByRole('button', { name: 'Send' })).toBeDisabled();
  });

  it('montre la définition : garanties et formules', async () => {
    server.use(
      versionApi(() =>
        studioVersion({
          definition: {
            name: { fr: 'Auto Test Guinée', en: 'Test Car Guinea' },
            coverages: [
              {
                code: 'RC',
                name: { fr: 'Responsabilité civile', en: 'Third-party liability' },
                nature: 'LIABILITY',
                mandatoryByLaw: true,
                limits: [{ basis: 'PER_CLAIM', type: 'UNLIMITED' }],
                commissions: [
                  { channel: 'GENERAL_AGENT', percent: '10' },
                  { channel: 'BROKER', percent: '12' },
                ],
              },
              {
                code: 'VOL',
                name: { fr: 'Vol du véhicule', en: 'Vehicle theft' },
                nature: 'THEFT',
                deductibles: [{ type: 'FIXED', amount: { amount: '250000', currency: 'GNF' } }],
              },
            ],
            plans: [
              {
                code: 'TIERS',
                name: { fr: 'Tiers', en: 'Third party' },
                coverages: [{ coverageCode: 'RC', inclusion: 'INCLUDED' }],
              },
            ],
          },
        }),
      ).handler,
    );
    renderStudio('fr', PAGE);

    const panel = await screen.findByRole('tabpanel', { name: 'Définition' });
    const coverages = within(panel).getByRole('table', { name: 'Garanties' });
    const rows = within(coverages).getAllByRole('row').slice(1);
    expect(rows[0]).toHaveTextContent('Responsabilité civile');
    expect(rows[0]).toHaveTextContent('Obligatoire');
    expect(rows[0]).toHaveTextContent('Illimité');
    expect(rows[0]).toHaveTextContent(/Agent général\s:\s10\s%\s;\sCourtier\s:\s12\s%/);
    expect(within(coverages).getByRole('columnheader', { name: 'Commissions' })).toBeInTheDocument();
    expect(rows[1]).toHaveTextContent('Vol du véhicule');
    expect(rows[1]).toHaveTextContent(/250\s000\sFG/);
    const plans = within(panel).getByRole('table', { name: 'Formules' });
    expect(within(plans).getByRole('row', { name: /Responsabilité civile/ })).toHaveTextContent('Incluse');
    await waitFor(() => expect(screen.queryByRole('group', { name: 'Actions' })).not.toBeInTheDocument());
  });
  it('le_visa_au_nom_de_la_dj_envoie_le_commentaire_et_onBehalf', async () => {
    const title = 'Donner le visa juridique au nom de la Direction juridique…';
    const forAdmin = studioVersion({
      status: 'SUBMITTED',
      checksPassed: true,
      _templates: {
        approveLegalOnBehalf: template('legal-review/approve', title, [
          { name: 'comment', required: false, type: 'textarea', maxLength: 2000 },
          { name: 'onBehalf', required: true, type: 'object' },
        ]),
      },
    });
    let current = forAdmin;
    const sent: { ifMatch: string | null; key: string | null; body: unknown }[] = [];
    server.use(
      http.get(`${API}${VERSION_PATH}`, () => HttpResponse.json(current, { headers: { ETag: '"3"' } })),
      http.post(`${API}${VERSION_PATH}/legal-review/approve`, async ({ request }) => {
        sent.push({
          ifMatch: request.headers.get('if-match'),
          key: request.headers.get('idempotency-key'),
          body: await request.json(),
        });
        current = studioVersion({ status: 'LEGALLY_APPROVED' });
        return HttpResponse.json(current, { headers: { ETag: '"4"' } });
      }),
    );
    renderStudio('fr', PAGE);

    const button = within(await actionsBar()).getByRole('button', { name: title });
    expect(button).toHaveAttribute('data-variant', 'secondary');
    await userEvent.click(button);
    const form = screen.getByRole('dialog', { name: title });
    expect(within(form).queryByRole('textbox', { name: /onBehalf/ })).not.toBeInTheDocument();
    await userEvent.type(within(form).getByRole('textbox', { name: /Commentaire/ }), 'Clauses conformes.');
    await userEvent.click(within(form).getByRole('button', { name: 'Continuer' }));

    const dialog = screen.getByRole('dialog', { name: 'Donner le visa juridique au nom de la Direction juridique' });
    expect(dialog).toHaveTextContent('Vous agissez au nom de : la Direction juridique');
    await userEvent.type(within(dialog).getByLabelText('Motif du recours'), 'DJ en congé, visa donné par téléphone');
    await userEvent.type(within(dialog).getByLabelText('Votre code de validation'), '482913');
    await userEvent.click(within(dialog).getByRole('button', { name: 'Valider au nom de' }));

    expect(await screen.findByText('Visa juridique donné')).toBeInTheDocument();
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    expect(sent).toHaveLength(1);
    expect(sent[0]?.ifMatch).toBe('"3"');
    expect(sent[0]?.key).toMatch(/^[0-9a-f-]{36}$/);
    expect(sent[0]?.body).toEqual({
      comment: 'Clauses conformes.',
      onBehalf: { reason: 'DJ en congé, visa donné par téléphone', code: '482913' },
    });
  });

  it('l_historique_de_la_version_montre_le_recours', async () => {
    const history: HistoryPage = {
      items: [
        {
          sequence: 21,
          occurredAt: '2027-11-04T08:30:00Z',
          action: 'VERSION_APPROVE_LEGAL',
          actorName: 'awa',
          details: {
            from: 'SUBMITTED',
            to: 'LEGALLY_APPROVED',
            comment: 'Clauses conformes.',
            onBehalf: true,
            onBehalfOf: 'LEGAL_REVIEWER',
            onBehalfReason: 'DJ en congé, visa donné par téléphone',
            fourEyesLifted: true,
          },
        },
      ],
      nextCursor: null,
      _links: { self: { href: `${VERSION_PATH}/history` } },
    };
    server.use(
      versionApi(() => submitted()).handler,
      http.get(`${API}${VERSION_PATH}/history`, () => HttpResponse.json(history)),
    );
    renderStudio('fr', PAGE);

    await userEvent.click(await screen.findByRole('tab', { name: 'Historique' }));

    const panel = await screen.findByRole('tabpanel', { name: 'Historique' });
    const [, entry] = within(await within(panel).findByRole('table')).getAllByRole('row');
    expect(entry).toHaveTextContent('Visa juridique donné');
    expect(entry).toHaveTextContent(
      'awa au nom de la Direction juridique — motif : DJ en congé, visa donné par téléphone (contrôle à quatre yeux levé)',
    );
    expect(entry).toHaveTextContent('« Clauses conformes. »');
  });
});
