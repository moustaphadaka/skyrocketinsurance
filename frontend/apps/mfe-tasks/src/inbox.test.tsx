import type { Task } from '@skyrocket/api-client';
import { TASKS_CHANGED_EVENT } from '@skyrocket/mfe-runtime';
import { render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';
import { setupServer } from 'msw/node';
import { afterAll, afterEach, beforeAll, describe, expect, it } from 'vitest';
import App from './App';

const API = 'http://api.test';
const server = setupServer();
beforeAll(() => server.listen({ onUnhandledFrame: 'error' }));
afterEach(() => server.resetHandlers());
afterAll(() => server.close());

const SELF = (id: string) => `/api/v1/tasks/${id}`;

function task(id: string, extra: Partial<Task> = {}): Task {
  return {
    id,
    kind: 'MANUAL',
    title: 'Vérifier la notice',
    queue: 'LEGAL_REVIEWER',
    status: 'OPEN',
    createdAt: '2026-12-20T12:00:00Z',
    createdBy: 'adm',
    dueAt: '2026-12-26T12:00:00Z',
    overdue: false,
    _links: { self: { href: SELF(id) } },
    ...extra,
  };
}

const REVIEW = task('0194a1b2-0000-7000-8000-0000000000a1', {
  kind: 'PRODUCT_LEGAL_REVIEW',
  title: 'Revue juridique de AUTO-PART-GN v2',
  subject: { type: 'PRODUCT_VERSION', id: '0194a1b2-0000-7000-8000-00000000aaaa', label: 'AUTO-PART-GN v2' },
  link: '/produits/atelier/AUTO-PART-GN/2',
  dueAt: '2026-12-21T12:00:00Z',
  overdue: true,
  _links: { self: { href: SELF('0194a1b2-0000-7000-8000-0000000000a1') }, claim: { href: `${SELF('0194a1b2-0000-7000-8000-0000000000a1')}/claim` } },
});

const MANUAL = task('0194a1b2-0000-7000-8000-0000000000a2', {
  assignee: 'dj',
  _links: {
    self: { href: SELF('0194a1b2-0000-7000-8000-0000000000a2') },
    release: { href: `${SELF('0194a1b2-0000-7000-8000-0000000000a2')}/release` },
    complete: { href: `${SELF('0194a1b2-0000-7000-8000-0000000000a2')}/complete` },
  },
});

function page(items: Task[]) {
  return { items, nextCursor: null, _links: { self: { href: '/api/v1/tasks' } } };
}

function renderInbox(path = '/taches', roles: string[] = ['LEGAL_REVIEWER']) {
  window.history.replaceState(null, '', path);
  render(<App apiBaseUrl={API} locale="fr" getAccessToken={async () => 'jeton'} basePath="/taches" roles={roles} />);
}

/** Lignes du tableau des tâches, sans l'en-tête. */
async function rows() {
  const table = await screen.findByRole('table', { name: 'Tâches' });
  return within(table).getAllByRole('row').slice(1);
}

describe('corbeille', () => {
  it('la_corbeille_liste_les_taches_par_echeance_avec_le_retard', async () => {
    const queries: string[] = [];
    server.use(
      http.get(`${API}/api/v1/tasks`, ({ request }) => {
        queries.push(new URL(request.url).search);
        return HttpResponse.json(page([REVIEW, MANUAL]));
      }),
    );

    renderInbox();

    const [first, second] = await rows();
    expect(within(first!).getByRole('link', { name: 'Revue juridique de AUTO-PART-GN v2' })).toBeInTheDocument();
    expect(first).toHaveTextContent('En retard');
    expect(first).toHaveTextContent('21 déc. 2026');
    expect(first).toHaveTextContent('Juriste');
    expect(second).toHaveTextContent('Vérifier la notice');
    expect(second).not.toHaveTextContent('En retard');
    expect(second).toHaveTextContent('dj');
    expect(screen.getByRole('tab', { name: 'À traiter' })).toHaveAttribute('aria-selected', 'true');
    expect(screen.queryByRole('tab', { name: 'Toutes' })).not.toBeInTheDocument();
    expect(queries).toEqual(['?status=OPEN']);
  });

  it('prendre_une_tache_l_attribue_et_relit_la_liste', async () => {
    let claimed = false;
    let key: string | null = null;
    let changes = 0;
    const onChange = () => {
      changes += 1;
    };
    window.addEventListener(TASKS_CHANGED_EVENT, onChange);
    server.use(
      http.get(`${API}/api/v1/tasks`, () =>
        HttpResponse.json(page([claimed ? { ...REVIEW, assignee: 'dj', _links: { self: REVIEW._links.self } } : REVIEW])),
      ),
      http.post(`${API}${SELF(REVIEW.id)}/claim`, ({ request }) => {
        key = request.headers.get('Idempotency-Key');
        claimed = true;
        return HttpResponse.json({ ...REVIEW, assignee: 'dj' });
      }),
    );

    try {
      renderInbox();
      const [row] = await rows();
      await userEvent.click(within(row!).getByRole('button', { name: 'Prendre' }));

      await waitFor(async () => expect((await rows())[0]).toHaveTextContent('dj'));
      expect(within((await rows())[0]!).queryByRole('button', { name: 'Prendre' })).not.toBeInTheDocument();
      expect(key).not.toBeNull();
      expect(changes).toBe(1);
    } finally {
      window.removeEventListener(TASKS_CHANGED_EVENT, onChange);
    }
  });

  it('terminer_une_tache_libre_envoie_le_commentaire', async () => {
    let body: unknown;
    server.use(
      http.get(`${API}/api/v1/tasks`, () => HttpResponse.json(page(body ? [] : [MANUAL]))),
      http.post(`${API}${SELF(MANUAL.id)}/complete`, async ({ request }) => {
        body = await request.json();
        return HttpResponse.json({ ...MANUAL, status: 'COMPLETED', outcome: 'DONE', comment: 'Conforme.' });
      }),
    );

    renderInbox();
    const [row] = await rows();
    await userEvent.click(within(row!).getByRole('button', { name: 'Terminer' }));
    await userEvent.type(screen.getByLabelText('Commentaire (facultatif)'), 'Conforme.');
    await userEvent.click(screen.getByRole('button', { name: 'Confirmer' }));

    expect(await screen.findByText('Aucune tâche à traiter.')).toBeInTheDocument();
    expect(body).toEqual({ comment: 'Conforme.' });
  });

  it('une_anomalie_de_paiement_renvoie_au_devis_et_se_termine_a_la_main', async () => {
    const id = '0194a1b2-0000-7000-8000-0000000000a3';
    const anomaly = task(id, {
      kind: 'PAYMENT_ANOMALY',
      title: 'Paiement PAI-7K2M9QX4TB : confirmation tardive',
      queue: 'TENANT_ADMIN',
      subject: { type: 'PAYMENT_REQUEST', id: '0194c3d4-0000-7000-8000-0000000000e1', label: 'PAI-7K2M9QX4TB' },
      link: '/souscription/devis/0194b2c3-0000-7000-8000-0000000000d1',
      _links: { self: { href: SELF(id) }, claim: { href: `${SELF(id)}/claim` } },
    });
    server.use(http.get(`${API}/api/v1/tasks`, () => HttpResponse.json(page([anomaly]))));

    renderInbox('/taches', ['TENANT_ADMIN']);
    const [row] = await rows();

    expect(row).toHaveTextContent('Anomalie de paiement');
    expect(within(row!).getByRole('link', { name: 'Paiement PAI-7K2M9QX4TB : confirmation tardive' })).toHaveAttribute(
      'href',
      '/souscription/devis/0194b2c3-0000-7000-8000-0000000000d1',
    );
    expect(row).not.toHaveTextContent('Se traite depuis l’objet');
    expect(within(row!).getByRole('button', { name: 'Prendre' })).toBeInTheDocument();
  });

  it('les_taches_d_encaissement_ont_leur_libelle', async () => {
    const validation = task('0194a1b2-0000-7000-8000-0000000000a4', {
      kind: 'PAYMENT_VALIDATION',
      title: 'Chèque PAI-9H3N2RW5VC à confirmer',
      queue: 'TENANT_ADMIN',
      link: '/souscription/devis/0194b2c3-0000-7000-8000-0000000000d1',
      _links: { self: { href: SELF('0194a1b2-0000-7000-8000-0000000000a4') } },
    });
    const closing = task('0194a1b2-0000-7000-8000-0000000000a5', {
      kind: 'CASH_CLOSING',
      title: 'Clôture de la caisse de agent du 10/01/2027',
      queue: 'TENANT_ADMIN',
      link: '/souscription/caisse/0194d4e5-0000-7000-8000-0000000000f1',
      _links: { self: { href: SELF('0194a1b2-0000-7000-8000-0000000000a5') } },
    });
    server.use(http.get(`${API}/api/v1/tasks`, () => HttpResponse.json(page([validation, closing]))));

    renderInbox('/taches', ['TENANT_ADMIN']);
    const [first, second] = await rows();

    expect(first).toHaveTextContent('Paiement à valider');
    expect(second).toHaveTextContent('Clôture de caisse');
    expect(within(second!).getByRole('link', { name: 'Clôture de la caisse de agent du 10/01/2027' })).toHaveAttribute(
      'href',
      '/souscription/caisse/0194d4e5-0000-7000-8000-0000000000f1',
    );
    expect(within(first!).queryByRole('button', { name: 'Terminer' })).not.toBeInTheDocument();
    expect(second).toHaveTextContent('Se traite depuis l’objet');
  });

  it('les_relances_de_prime_ont_un_libelle', async () => {
    const followUp = task('0194a1b2-0000-7000-8000-0000000000a6', {
      kind: 'PREMIUM_FOLLOW_UP',
      title: 'Prime à relancer : échéance 2/4 du contrat CTR-2027-000012, 41 250 GNF',
      queue: 'UNDERWRITER',
      link: '/souscription/contrats/0194c3d4-0000-7000-8000-0000000000e1',
      _links: { self: { href: SELF('0194a1b2-0000-7000-8000-0000000000a6') } },
    });
    const refund = task('0194a1b2-0000-7000-8000-0000000000a7', {
      kind: 'REFUND_PAYMENT',
      title: 'Remboursement à effectuer : 8 200 GNF, quittance QUI-2027-000032, contrat CTR-2027-000012',
      queue: 'TENANT_ADMIN',
      link: '/souscription/contrats/0194c3d4-0000-7000-8000-0000000000e1',
      _links: { self: { href: SELF('0194a1b2-0000-7000-8000-0000000000a7') } },
    });
    server.use(http.get(`${API}/api/v1/tasks`, () => HttpResponse.json(page([followUp, refund]))));

    renderInbox('/taches', ['UNDERWRITER', 'TENANT_ADMIN']);
    const [first, second] = await rows();

    expect(within(first!).getByText('Prime à relancer')).toHaveClass('tasks-hint');
    expect(within(second!).getByText('Remboursement à effectuer')).toHaveClass('tasks-hint');
    expect(within(first!).getByRole('link', { name: /échéance 2\/4 du contrat CTR-2027-000012/ })).toHaveAttribute(
      'href',
      '/souscription/contrats/0194c3d4-0000-7000-8000-0000000000e1',
    );
  });

  it('une_tache_du_circuit_renvoie_vers_l_atelier_sans_bouton_terminer', async () => {
    server.use(http.get(`${API}/api/v1/tasks`, () => HttpResponse.json(page([REVIEW]))));

    renderInbox();
    const [row] = await rows();

    expect(within(row!).getByRole('link', { name: 'Revue juridique de AUTO-PART-GN v2' })).toHaveAttribute(
      'href',
      '/produits/atelier/AUTO-PART-GN/2',
    );
    expect(row).toHaveTextContent('Revue juridique');
    expect(within(row!).queryByRole('button', { name: 'Terminer' })).not.toBeInTheDocument();
    expect(row).toHaveTextContent('Se traite depuis l’objet');
  });

  it('l_administrateur_cree_une_tache_pour_une_file', async () => {
    let created: unknown;
    const queries: string[] = [];
    server.use(
      http.get(`${API}/api/v1/tasks`, ({ request }) => {
        queries.push(new URL(request.url).search);
        return HttpResponse.json(page(created ? [task('0194a1b2-0000-7000-8000-0000000000a3', { title: 'Relire la convention' })] : []));
      }),
      http.post(`${API}/api/v1/tasks`, async ({ request }) => {
        created = await request.json();
        return HttpResponse.json(task('0194a1b2-0000-7000-8000-0000000000a3', { title: 'Relire la convention' }), { status: 201 });
      }),
    );

    renderInbox('/taches', ['TENANT_ADMIN']);
    await userEvent.click(await screen.findByRole('tab', { name: 'Toutes' }));
    await userEvent.click(screen.getByRole('button', { name: 'Nouvelle tâche' }));
    await userEvent.type(screen.getByLabelText('Titre'), 'Relire la convention');
    await userEvent.type(screen.getByLabelText('Description (facultative)'), 'Avant le comité.');
    await userEvent.selectOptions(screen.getByLabelText('File'), 'LEGAL_REVIEWER');
    await userEvent.type(screen.getByLabelText('Échéance (facultative)'), '2026-12-30');
    await userEvent.click(screen.getByRole('button', { name: 'Créer la tâche' }));

    expect(await screen.findByText('Tâche créée.')).toBeInTheDocument();
    expect(created).toEqual({
      title: 'Relire la convention',
      description: 'Avant le comité.',
      queue: 'LEGAL_REVIEWER',
      dueDate: '2026-12-30',
    });
    expect((await rows())[0]).toHaveTextContent('Relire la convention');
    expect(queries).toContain('?assignee=all&status=OPEN');
  });

  it('les_terminees_montrent_l_issue', async () => {
    const queries: string[] = [];
    server.use(
      http.get(`${API}/api/v1/tasks`, ({ request }) => {
        queries.push(new URL(request.url).search);
        return HttpResponse.json(
          page([
            {
              ...REVIEW,
              status: 'COMPLETED',
              overdue: false,
              outcome: 'CHANGES_REQUESTED',
              completedAt: '2026-12-22T12:00:00Z',
              completedBy: 'dj',
              _links: { self: REVIEW._links.self },
            },
            { ...MANUAL, status: 'COMPLETED', outcome: 'DONE', comment: 'Conforme.', completedAt: '2026-12-23T12:00:00Z', completedBy: 'dj', _links: { self: MANUAL._links.self } },
          ]),
        );
      }),
    );

    renderInbox('/taches?vue=terminees');

    const [first, second] = await rows();
    expect(screen.getByRole('tab', { name: 'Terminées' })).toHaveAttribute('aria-selected', 'true');
    expect(first).toHaveTextContent('Corrections demandées');
    expect(first).toHaveTextContent('22 déc. 2026');
    expect(second).toHaveTextContent('Terminée');
    expect(second).toHaveTextContent('Conforme.');
    expect(within(second!).queryByRole('button')).not.toBeInTheDocument();
    expect(queries).toEqual(['?status=COMPLETED']);
  });

  it('une_information_se_lit_puis_se_termine_a_la_main', async () => {
    const notice = task('0194a1b2-0000-7000-8000-0000000000a9', {
      kind: 'INFORMATION_NOTICE',
      title: 'Visa juridique au nom de la Direction juridique : AUTO-PART-GN 1.0 — par awa',
      queue: 'LEGAL_REVIEWER',
      overdue: false,
      _links: {
        self: { href: SELF('0194a1b2-0000-7000-8000-0000000000a9') },
        complete: { href: `${SELF('0194a1b2-0000-7000-8000-0000000000a9')}/complete` },
      },
    });
    server.use(http.get(`${API}/api/v1/tasks`, () => HttpResponse.json(page([notice]))));

    renderInbox();

    const [row] = await rows();
    expect(row).toHaveTextContent('Information');
    expect(within(row!).getByRole('button', { name: 'Terminer' })).toBeInTheDocument();
    expect(row).not.toHaveTextContent('INFORMATION_NOTICE');
    expect(row).not.toHaveTextContent('Se traite depuis');
  });

  it('une_relance_close_par_la_fin_du_contrat_le_dit', async () => {
    const followUp = task('0194a1b2-0000-7000-8000-0000000000a8', {
      kind: 'PREMIUM_FOLLOW_UP',
      title: 'Prime à relancer : échéance 2/4 du contrat CTR-2027-000012, 41 250 GNF',
      queue: 'UNDERWRITER',
      status: 'COMPLETED',
      overdue: false,
      outcome: 'POLICY_ENDED',
      completedAt: '2027-06-04T00:00:00Z',
      completedBy: 'system',
      _links: { self: { href: SELF('0194a1b2-0000-7000-8000-0000000000a8') } },
    });
    server.use(http.get(`${API}/api/v1/tasks`, () => HttpResponse.json(page([followUp]))));

    renderInbox('/taches?vue=terminees', ['UNDERWRITER']);

    const [row] = await rows();
    expect(row).toHaveTextContent('Contrat terminé');
    expect(row).not.toHaveTextContent('POLICY_ENDED');
  });
});
