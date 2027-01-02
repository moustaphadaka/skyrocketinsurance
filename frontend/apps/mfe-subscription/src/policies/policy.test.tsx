import { cleanup, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';
import { setupServer } from 'msw/node';
import type { Policy } from '@skyrocket/api-client';
import { afterAll, afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';
import { API, DIALLO, renderSubscription } from '../clients/test-support';
import {
  CATALOG,
  EVIDENCE,
  noDocuments,
  OFFER,
  payment,
  payments,
  READY_TO_BIND,
  text,
} from '../quotes/fixtures';
import {
  ANNULMENT,
  ANNULMENT_SIMULATION,
  attestation,
  BINDABLE,
  BOUND,
  CANCELLATION,
  CONFIRMED_CASH,
  DUPLICATE,
  DUPLICATE_ID,
  ENDORSEMENT_ID,
  NEW_BUSINESS,
  POLICY_ID,
  policy,
  policyPage,
  policySummary,
  SCHEDULE_ID,
  SIMULATION,
  templates,
  transactions,
  policyCommissions,
} from './policy-fixtures';

const server = setupServer();
beforeAll(() => server.listen({ onUnhandledFrame: 'error' }));
afterEach(() => {
  cleanup();
  server.resetHandlers();
});
afterAll(() => server.close());

const QUOTE = `${API}/api/v1/quotes/${READY_TO_BIND.id}`;
const POLICY = `${API}/api/v1/policies/${POLICY_ID}`;
const empty = { items: [], _links: { self: { href: '/x' } } };

/** Lectures communes d'un devis : catalogue, offre, client, historique, révisions, dossier de preuve. */
function serveQuoteReads() {
  server.use(
    http.get(`${API}/api/v1/catalog/products`, () => HttpResponse.json(CATALOG)),
    http.get(`${API}/api/v1/catalog/products/AUTO-PART-GN/versions/0.1/offer`, () => HttpResponse.json(OFFER)),
    http.get(`${API}/api/v1/parties/${DIALLO.id}`, () => HttpResponse.json(DIALLO, { headers: { ETag: '"0"' } })),
    http.get(`${API}/api/v1/quotes/:id/history`, () => HttpResponse.json(empty)),
    http.get(`${API}/api/v1/quotes/:id/revisions`, () => HttpResponse.json(empty)),
    noDocuments,
    http.get(`${QUOTE}/evidence`, () => HttpResponse.json(EVIDENCE)),
  );
}

function servePolicy(read: Policy = policy(), history = transactions(NEW_BUSINESS)) {
  server.use(
    http.get(`${API}/api/v1/catalog/products/AUTO-PART-GN/versions/0.1/offer`, () => HttpResponse.json(OFFER)),
    http.get(POLICY, () => HttpResponse.json(read, { headers: { ETag: `"${read.version}"` } })),
    http.get(`${POLICY}/attestation`, () => HttpResponse.json(attestation(), { headers: { ETag: '"0"' } })),
    http.get(`${POLICY}/commissions`, () => HttpResponse.json(policyCommissions())),
    http.get(`${POLICY}/transactions`, () => HttpResponse.json(history)),
  );
}

/** Appel de gestion reçu par le serveur : chemin, If-Match, présence de la clé d'idempotence et corps. */
interface ManagementCall {
  path: string;
  ifMatch: string | null;
  key: boolean;
  body: unknown;
}

async function managementCall(request: Request): Promise<ManagementCall> {
  return {
    path: new URL(request.url).pathname.replace(`/api/v1/policies/${POLICY_ID}`, ''),
    ifMatch: request.headers.get('If-Match'),
    key: request.headers.get('Idempotency-Key') !== null,
    body: await request.json(),
  };
}

describe('émission du contrat', () => {
  it('l_agent_emet_le_contrat_du_devis_paye_et_arrive_sur_le_contrat', async () => {
    const calls: { ifMatch: string | null; key: string | null }[] = [];
    serveQuoteReads();
    servePolicy();
    server.use(
      http.get(QUOTE, () => HttpResponse.json(BINDABLE, { headers: { ETag: '"9"' } })),
      http.get(`${API}/api/v1/payment-requests`, () => HttpResponse.json(payments([CONFIRMED_CASH]))),
      http.post(`${QUOTE}/bind`, ({ request }) => {
        calls.push({ ifMatch: request.headers.get('If-Match'), key: request.headers.get('Idempotency-Key') });
        return HttpResponse.json(policy(), { status: 201, headers: { ETag: '"0"', Location: `/api/v1/policies/${POLICY_ID}` } });
      }),
    );
    renderSubscription(`/souscription/devis/${READY_TO_BIND.id}`);

    const panel = await screen.findByRole('region', { name: 'Émission' });
    expect(text(panel)).toContain('PAI-9H3N2RW5VC');
    await userEvent.click(within(panel).getByRole('button', { name: 'Émettre le contrat' }));
    expect(text(panel)).toContain('définitive');
    await userEvent.click(within(panel).getByRole('button', { name: 'Confirmer l’émission' }));

    expect(await screen.findByRole('heading', { name: 'Contrat POL-2027-000001' })).toBeTruthy();
    expect(calls).toHaveLength(1);
    expect(calls[0]?.ifMatch).toBe('"9"');
    expect(calls[0]?.key).toBeTruthy();
  });

  it('sans_paiement_confirme_le_bouton_n_apparait_pas', async () => {
    serveQuoteReads();
    server.use(
      http.get(QUOTE, () => HttpResponse.json(BINDABLE, { headers: { ETag: '"9"' } })),
      http.get(`${API}/api/v1/payment-requests`, () => HttpResponse.json(payments([payment()]))),
    );
    renderSubscription(`/souscription/devis/${READY_TO_BIND.id}`);

    const paymentPanel = await screen.findByRole('region', { name: 'Paiement' });
    await within(paymentPanel).findByText(/PAI-7K2M9QX4TB/);
    expect(screen.queryByRole('region', { name: 'Émission' })).toBeNull();
    expect(screen.queryByRole('button', { name: 'Émettre le contrat' })).toBeNull();
  });

  it('le_devis_converti_renvoie_a_son_contrat', async () => {
    serveQuoteReads();
    server.use(http.get(QUOTE, () => HttpResponse.json(BOUND, { headers: { ETag: '"10"' } })));
    renderSubscription(`/souscription/devis/${READY_TO_BIND.id}`);

    expect(await screen.findByText('Converti en contrat', { selector: '.subscription-quote-status *' })).toBeTruthy();
    const link = await screen.findByRole('link', { name: 'Ouvrir le contrat POL-2027-000001' });
    expect(link.getAttribute('href')).toBe(`/souscription/contrats/${POLICY_ID}`);
    expect(screen.queryByRole('region', { name: 'Paiement' })).toBeNull();
  });
});

describe('page Contrat', () => {
  beforeEach(() => {
    URL.createObjectURL = vi.fn(() => 'blob:contrat');
    URL.revokeObjectURL = vi.fn();
  });

  it('la_page_contrat_affiche_periode_quittance_et_documents', async () => {
    servePolicy();
    renderSubscription(`/souscription/contrats/${POLICY_ID}`);

    expect(await screen.findByRole('heading', { name: 'Contrat POL-2027-000001' })).toBeTruthy();
    expect(screen.getByText('En vigueur')).toBeTruthy();
    const period = screen.getByRole('region', { name: 'Période' });
    expect(text(period)).toContain('15 janv. 2027');
    expect(text(period)).toContain('14 janvier 2028');
    expect(text(period)).toContain('12 mois');
    const contract = screen.getByRole('region', { name: 'Contrat' });
    expect(await within(contract).findByText('Tiers')).toBeTruthy();
    expect(within(contract).getByRole('link', { name: 'DEV-2027-000001 R1' }).getAttribute('href')).toBe(
      `/souscription/devis/${READY_TO_BIND.id}`,
    );
    const invoices = screen.getByRole('table', { name: 'Quittances' });
    expect(text(invoices)).toContain('QUI-2027-000001');
    expect(text(invoices)).toContain('Payée');
    expect(text(invoices)).toContain('Espèces');
    expect(text(invoices)).toContain('PAI-9H3N2RW5VC');
    const documents = screen.getByRole('region', { name: 'Documents' });
    expect(text(documents)).toContain('Conditions particulières');
    expect(text(documents)).toContain('Quittance de prime');
    expect(text(documents)).toContain('Attestation d’assurance');
    expect(within(documents).getAllByRole('button', { name: /^Télécharger/ })).toHaveLength(3);
  });

  it('le_document_se_telecharge', async () => {
    servePolicy();
    let accept: string | null = null;
    server.use(
      http.get(`${POLICY}/documents/${SCHEDULE_ID}`, ({ request }) => {
        accept = request.headers.get('accept');
        return new HttpResponse(new Uint8Array([37, 80, 68, 70]), { headers: { 'Content-Type': 'application/pdf' } });
      }),
    );
    const click = vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(function (this: HTMLAnchorElement) {
      expect(this.download).toBe('POL-2027-000001-conditions-particulieres.pdf');
      expect(this.href).toBe('blob:contrat');
    });
    renderSubscription(`/souscription/contrats/${POLICY_ID}`);

    const documents = await screen.findByRole('region', { name: 'Documents' });
    await userEvent.click(within(documents).getByRole('button', { name: 'Télécharger Conditions particulières' }));

    await waitFor(() => expect(click).toHaveBeenCalledTimes(1));
    expect(accept).toBe('application/pdf');
    expect(URL.revokeObjectURL).toHaveBeenCalledWith('blob:contrat');
    click.mockRestore();
  });
});

describe('gestion du contrat', () => {
  beforeEach(() => {
    URL.createObjectURL = vi.fn(() => 'blob:avenant');
    URL.revokeObjectURL = vi.fn();
  });

  it('la_simulation_affiche_la_ristourne_sans_rien_changer', async () => {
    const calls: ManagementCall[] = [];
    servePolicy(policy({ _templates: templates('simulateCancellation', 'cancel', 'suspend') }));
    server.use(
      http.post(`${POLICY}/cancellation-simulations`, async ({ request }) => {
        calls.push(await managementCall(request));
        return HttpResponse.json(SIMULATION);
      }),
    );
    renderSubscription(`/souscription/contrats/${POLICY_ID}`);

    const panel = await screen.findByRole('region', { name: 'Gestion du contrat' });
    await userEvent.click(within(panel).getByRole('button', { name: 'Résilier' }));
    await userEvent.click(within(panel).getByRole('button', { name: 'Simuler la résiliation' }));
    expect(text(panel)).toContain('Indiquez la date d’effet.');
    expect(text(panel)).toContain('Choisissez le motif.');
    expect(calls).toHaveLength(0);

    await userEvent.type(within(panel).getByLabelText('Date d’effet'), '2027-04-11');
    await userEvent.selectOptions(within(panel).getByLabelText('Motif'), 'Vente du véhicule');
    await userEvent.click(within(panel).getByRole('button', { name: 'Simuler la résiliation' }));

    const result = await within(panel).findByRole('region', { name: 'Résiliation simulée' });
    expect(text(result)).toContain('100 635 FG');
    expect(text(result)).toContain('279 jours non courus sur 365');
    expect(text(result)).toContain('Attestation annulée à compter du 11 avril 2027 à 0 h (UTC)');
    expect(text(result)).toContain('Résilié');
    expect(calls).toEqual([
      { path: '/cancellation-simulations', ifMatch: null, key: true, body: { effectiveOn: '2027-04-11', reason: 'VEHICLE_SOLD' } },
    ]);
    expect(screen.getByText('En vigueur', { selector: '.subscription-policy-status *' })).toBeTruthy();
  });

  it('confirmer_la_resiliation_envoie_if_match_et_cle_puis_affiche_la_date', async () => {
    const calls: ManagementCall[] = [];
    let cancelled = false;
    servePolicy(policy({ _templates: templates('simulateCancellation', 'cancel', 'suspend') }));
    server.use(
      http.post(`${POLICY}/cancellation-simulations`, () => HttpResponse.json(SIMULATION)),
      http.post(`${POLICY}/cancellations`, async ({ request }) => {
        calls.push(await managementCall(request));
        cancelled = true;
        return HttpResponse.json(policy({ version: 1 }), { headers: { ETag: '"1"' } });
      }),
      http.get(POLICY, () =>
        cancelled
          ? HttpResponse.json(policy({ version: 1 }), { headers: { ETag: '"1"' } })
          : HttpResponse.json(policy({ _templates: templates('simulateCancellation', 'cancel', 'suspend') }), { headers: { ETag: '"0"' } }),
      ),
      http.get(`${POLICY}/transactions`, () =>
        HttpResponse.json(cancelled ? transactions(NEW_BUSINESS, CANCELLATION) : transactions(NEW_BUSINESS)),
      ),
    );
    renderSubscription(`/souscription/contrats/${POLICY_ID}`);

    const panel = await screen.findByRole('region', { name: 'Gestion du contrat' });
    await userEvent.click(within(panel).getByRole('button', { name: 'Résilier' }));
    expect(within(panel).queryByRole('button', { name: 'Confirmer la résiliation' })).toBeNull();
    await userEvent.type(within(panel).getByLabelText('Date d’effet'), '2027-04-11');
    await userEvent.selectOptions(within(panel).getByLabelText('Motif'), 'Vente du véhicule');
    await userEvent.type(within(panel).getByLabelText('Note (facultative)'), 'Vendu le 1er avril');
    await userEvent.click(within(panel).getByRole('button', { name: 'Simuler la résiliation' }));
    await userEvent.click(await within(panel).findByRole('button', { name: 'Confirmer la résiliation' }));

    expect(await screen.findByText('Résilié à compter du 11 avril 2027')).toBeTruthy();
    expect(screen.getByText('Résiliation enregistrée.')).toBeTruthy();
    expect(calls).toEqual([
      {
        path: '/cancellations',
        ifMatch: '"0"',
        key: true,
        body: { effectiveOn: '2027-04-11', reason: 'VEHICLE_SOLD', note: 'Vendu le 1er avril' },
      },
    ]);
    expect(screen.queryByRole('region', { name: 'Gestion du contrat' })).toBeNull();
  });

  it('les_actions_suivent_les_gabarits_du_contrat', async () => {
    servePolicy();
    renderSubscription(`/souscription/contrats/${POLICY_ID}`);
    await screen.findByRole('region', { name: 'Historique du contrat' });
    expect(screen.queryByRole('region', { name: 'Gestion du contrat' })).toBeNull();
    cleanup();

    servePolicy(policy({ _templates: templates('suspend') }));
    renderSubscription(`/souscription/contrats/${POLICY_ID}`);
    const panel = await screen.findByRole('region', { name: 'Gestion du contrat' });
    expect(within(panel).getByRole('button', { name: 'Suspendre' })).toBeTruthy();
    expect(within(panel).queryByRole('button', { name: 'Résilier' })).toBeNull();
    expect(within(panel).queryByRole('button', { name: 'Remettre en vigueur' })).toBeNull();
  });

  it('suspendre_puis_remettre_en_vigueur_avec_report_du_terme', async () => {
    const calls: ManagementCall[] = [];
    let current = policy({ _templates: templates('simulateCancellation', 'cancel', 'suspend') });
    const reply = () => HttpResponse.json(current, { headers: { ETag: `"${current.version}"` } });
    servePolicy(current);
    server.use(
      http.get(POLICY, reply),
      http.post(`${POLICY}/suspensions`, async ({ request }) => {
        calls.push(await managementCall(request));
        current = policy({ status: 'SUSPENDED', version: 1, _templates: templates('simulateCancellation', 'cancel', 'reinstate') });
        return reply();
      }),
      http.post(`${POLICY}/reinstatements`, async ({ request }) => {
        calls.push(await managementCall(request));
        current = policy({ version: 2, endsOn: '2028-02-03', _templates: templates('simulateCancellation', 'cancel', 'suspend') });
        return reply();
      }),
    );
    renderSubscription(`/souscription/contrats/${POLICY_ID}`);

    let panel = await screen.findByRole('region', { name: 'Gestion du contrat' });
    await userEvent.click(within(panel).getByRole('button', { name: 'Suspendre' }));
    await userEvent.type(within(panel).getByLabelText('Date d’effet'), '2027-03-01');
    await userEvent.selectOptions(within(panel).getByLabelText('Motif'), 'Immobilisation du véhicule');
    await userEvent.click(within(panel).getByRole('button', { name: 'Confirmer la suspension' }));

    expect(await screen.findByText('Suspendu', { selector: '.subscription-policy-status *' })).toBeTruthy();
    panel = screen.getByRole('region', { name: 'Gestion du contrat' });
    await userEvent.click(within(panel).getByRole('button', { name: 'Remettre en vigueur' }));
    await userEvent.type(within(panel).getByLabelText('Date d’effet'), '2027-03-21');
    await userEvent.click(within(panel).getByLabelText('Reporter le terme d’autant de jours que la suspension'));
    await userEvent.click(within(panel).getByRole('button', { name: 'Confirmer la remise en vigueur' }));

    expect(await screen.findByText('En vigueur', { selector: '.subscription-policy-status *' })).toBeTruthy();
    expect(text(screen.getByRole('region', { name: 'Période' }))).toContain('3 février 2028');
    expect(calls).toEqual([
      { path: '/suspensions', ifMatch: '"0"', key: true, body: { effectiveOn: '2027-03-01', reason: 'VEHICLE_IMMOBILISED' } },
      { path: '/reinstatements', ifMatch: '"1"', key: true, body: { effectiveOn: '2027-03-21', extendTerm: true } },
    ]);
  });

  it('le_refus_du_serveur_est_affiche', async () => {
    servePolicy(policy({ _templates: templates('suspend') }));
    server.use(
      http.post(`${POLICY}/suspensions`, () =>
        HttpResponse.json(
          { type: 'about:blank', title: 'Données invalides', status: 400, detail: 'Date d’effet hors de la période du contrat.' },
          { status: 400, headers: { 'Content-Type': 'application/problem+json' } },
        ),
      ),
    );
    renderSubscription(`/souscription/contrats/${POLICY_ID}`);

    const panel = await screen.findByRole('region', { name: 'Gestion du contrat' });
    await userEvent.click(within(panel).getByRole('button', { name: 'Suspendre' }));
    await userEvent.type(within(panel).getByLabelText('Date d’effet'), '2020-01-01');
    await userEvent.selectOptions(within(panel).getByLabelText('Motif'), 'Immobilisation du véhicule');
    await userEvent.click(within(panel).getByRole('button', { name: 'Confirmer la suspension' }));

    expect(text(await within(panel).findByRole('alert'))).toContain('Date d’effet hors de la période du contrat.');
  });

  it('l_historique_liste_les_transactions_et_leurs_avenants', async () => {
    let accept: string | null = null;
    servePolicy(policy(), transactions(NEW_BUSINESS, CANCELLATION));
    server.use(
      http.get(`${POLICY}/documents/${ENDORSEMENT_ID}`, ({ request }) => {
        accept = request.headers.get('accept');
        return new HttpResponse(new Uint8Array([37, 80, 68, 70]), { headers: { 'Content-Type': 'application/pdf' } });
      }),
    );
    const click = vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(() => undefined);
    renderSubscription(`/souscription/contrats/${POLICY_ID}`);

    const history = await screen.findByRole('table', { name: 'Historique du contrat' });
    await within(history).findByText('Résiliation');
    expect(text(history)).toContain('Affaire nouvelle');
    expect(text(history)).toContain('Vente du véhicule');
    expect(text(history)).toContain('Vendu le 1er avril');
    expect(text(history)).toContain('100 635 FG');
    expect(text(history)).toContain('11 avril 2027');
    expect(screen.getByText('Résilié à compter du 11 avril 2027')).toBeTruthy();
    await userEvent.click(within(history).getByRole('button', { name: 'Télécharger l’avenant n° 2' }));

    await waitFor(() => expect(click).toHaveBeenCalledTimes(1));
    expect(accept).toBe('application/pdf');
    click.mockRestore();
  });
});

describe('annulation et duplicata', () => {
  const ALL = templates('simulateCancellation', 'cancel', 'suspend', 'simulateAnnulment', 'annul', 'issueDuplicate');

  beforeEach(() => {
    URL.createObjectURL = vi.fn(() => 'blob:duplicata');
    URL.revokeObjectURL = vi.fn();
  });

  it('l_agent_annule_un_contrat_pour_erreur_apres_simulation', async () => {
    const calls: ManagementCall[] = [];
    let annulled = false;
    servePolicy(policy({ _templates: ALL }));
    server.use(
      http.post(`${POLICY}/annulment-simulations`, async ({ request }) => {
        calls.push(await managementCall(request));
        return HttpResponse.json(ANNULMENT_SIMULATION);
      }),
      http.post(`${POLICY}/annulments`, async ({ request }) => {
        calls.push(await managementCall(request));
        annulled = true;
        return HttpResponse.json(policy({ status: 'VOID', version: 1 }), { headers: { ETag: '"1"' } });
      }),
      http.get(POLICY, () =>
        annulled
          ? HttpResponse.json(policy({ status: 'VOID', version: 1 }), { headers: { ETag: '"1"' } })
          : HttpResponse.json(policy({ _templates: ALL }), { headers: { ETag: '"0"' } }),
      ),
      http.get(`${POLICY}/transactions`, () =>
        HttpResponse.json(annulled ? transactions(NEW_BUSINESS, ANNULMENT) : transactions(NEW_BUSINESS)),
      ),
    );
    renderSubscription(`/souscription/contrats/${POLICY_ID}`);

    const panel = await screen.findByRole('region', { name: 'Gestion du contrat' });
    await userEvent.click(within(panel).getByRole('button', { name: 'Annuler le contrat' }));
    expect(within(panel).queryByRole('button', { name: 'Confirmer l’annulation' })).toBeNull();
    await userEvent.click(within(panel).getByRole('button', { name: 'Simuler l’annulation' }));
    expect(text(panel)).toContain('Choisissez le motif.');
    await userEvent.selectOptions(within(panel).getByLabelText('Motif'), 'Erreur d’émission');
    await userEvent.click(within(panel).getByRole('button', { name: 'Simuler l’annulation' }));

    const result = await within(panel).findByRole('region', { name: 'Annulation simulée' });
    expect(text(result)).toContain('162 000 FG');
    expect(text(result)).toContain('Attestation annulée immédiatement');
    expect(text(result)).toContain('Annulé');
    await userEvent.click(within(panel).getByRole('button', { name: 'Confirmer l’annulation' }));

    expect(await screen.findByText('Annulé', { selector: '.subscription-policy-status *' })).toBeTruthy();
    expect(screen.getByText('Annulé depuis son début, le 15 janvier 2027')).toBeTruthy();
    expect(screen.getByText('Annulation enregistrée.')).toBeTruthy();
    expect(screen.queryByRole('region', { name: 'Gestion du contrat' })).toBeNull();
    expect(calls).toEqual([
      { path: '/annulment-simulations', ifMatch: null, key: true, body: { reason: 'ISSUANCE_ERROR' } },
      { path: '/annulments', ifMatch: '"0"', key: true, body: { reason: 'ISSUANCE_ERROR' } },
    ]);
  });

  it('la_nullite_affiche_le_refus_de_delegation', async () => {
    servePolicy(policy({ _templates: ALL }));
    server.use(
      http.post(`${POLICY}/annulment-simulations`, () =>
        HttpResponse.json({ ...ANNULMENT_SIMULATION, reason: 'NULLITY', refund: { amount: '0', currency: 'GNF' } }),
      ),
      http.post(`${POLICY}/annulments`, () =>
        HttpResponse.json(
          {
            type: 'about:blank',
            title: 'Délégation dépassée',
            status: 403,
            code: 'DELEGATION_EXCEEDED',
            detail: 'Le motif « Nullité » relève de l’assureur et demande le pouvoir de résilier.',
          },
          { status: 403, headers: { 'Content-Type': 'application/problem+json' } },
        ),
      ),
    );
    renderSubscription(`/souscription/contrats/${POLICY_ID}`);

    const panel = await screen.findByRole('region', { name: 'Gestion du contrat' });
    await userEvent.click(within(panel).getByRole('button', { name: 'Annuler le contrat' }));
    await userEvent.selectOptions(within(panel).getByLabelText('Motif'), 'Nullité (fausse déclaration intentionnelle)');
    await userEvent.type(within(panel).getByLabelText('Note (facultative)'), 'Usage professionnel caché');
    await userEvent.click(within(panel).getByRole('button', { name: 'Simuler l’annulation' }));
    expect(text(await within(panel).findByRole('region', { name: 'Annulation simulée' }))).toContain('0 FG');
    await userEvent.click(within(panel).getByRole('button', { name: 'Confirmer l’annulation' }));

    expect(text(await within(panel).findByRole('alert'))).toContain('demande le pouvoir de résilier');
  });

  it('l_agent_delivre_un_duplicata_d_attestation', async () => {
    const calls: ManagementCall[] = [];
    let issued = false;
    let accept: string | null = null;
    servePolicy(policy({ _templates: ALL }));
    server.use(
      http.post(`${POLICY}/duplicates`, async ({ request }) => {
        calls.push(await managementCall(request));
        issued = true;
        return HttpResponse.json(DUPLICATE, { status: 201, headers: { Location: DUPLICATE._links.document?.href ?? '' } });
      }),
      http.get(POLICY, () => HttpResponse.json(policy({ version: issued ? 1 : 0, _templates: ALL }), { headers: { ETag: issued ? '"1"' : '"0"' } })),
      http.get(`${POLICY}/transactions`, () =>
        HttpResponse.json(issued ? transactions(NEW_BUSINESS, DUPLICATE) : transactions(NEW_BUSINESS)),
      ),
      http.get(`${POLICY}/documents/${DUPLICATE_ID}`, ({ request }) => {
        accept = request.headers.get('accept');
        return new HttpResponse(new Uint8Array([37, 80, 68, 70]), { headers: { 'Content-Type': 'application/pdf' } });
      }),
    );
    const click = vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(() => undefined);
    renderSubscription(`/souscription/contrats/${POLICY_ID}`);

    const panel = await screen.findByRole('region', { name: 'Gestion du contrat' });
    await userEvent.click(within(panel).getByRole('button', { name: 'Délivrer un duplicata' }));
    await userEvent.click(within(panel).getByRole('button', { name: 'Délivrer le duplicata' }));
    expect(text(panel)).toContain('Choisissez le document.');
    expect(calls).toHaveLength(0);
    await userEvent.selectOptions(within(panel).getByLabelText('Document'), 'Attestation d’assurance');
    await userEvent.selectOptions(within(panel).getByLabelText('Motif'), 'Document perdu');
    await userEvent.click(within(panel).getByRole('button', { name: 'Délivrer le duplicata' }));

    expect(await screen.findByText('Duplicata délivré.')).toBeTruthy();
    const history = screen.getByRole('table', { name: 'Historique du contrat' });
    await within(history).findByText('Duplicata');
    expect(text(history)).toContain('Document perdu');
    await userEvent.click(within(history).getByRole('button', { name: 'Télécharger le duplicata n° 2' }));
    await waitFor(() => expect(click).toHaveBeenCalledTimes(1));
    expect(accept).toBe('application/pdf');
    expect(calls).toEqual([{ path: '/duplicates', ifMatch: null, key: true, body: { document: 'ATTESTATION', reason: 'LOST' } }]);
    click.mockRestore();
  });

  it('un_contrat_annule_n_offre_aucune_action', async () => {
    servePolicy(policy({ status: 'VOID' }), transactions(NEW_BUSINESS, ANNULMENT));
    renderSubscription(`/souscription/contrats/${POLICY_ID}`);

    const history = await screen.findByRole('table', { name: 'Historique du contrat' });
    await within(history).findByText('Annulation');
    expect(text(history)).toContain('Erreur d’émission');
    expect(text(history)).toContain('162 000 FG');
    expect(screen.getByText('Annulé', { selector: '.subscription-policy-status *' })).toBeTruthy();
    expect(screen.getByText('Annulé depuis son début, le 15 janvier 2027')).toBeTruthy();
    expect(screen.queryByRole('region', { name: 'Gestion du contrat' })).toBeNull();
  });
});

describe('listes de contrats', () => {
  it('la_fiche_client_liste_ses_contrats', async () => {
    const queries: string[] = [];
    server.use(
      http.get(`${API}/api/v1/parties/${DIALLO.id}`, () => HttpResponse.json(DIALLO, { headers: { ETag: '"0"' } })),
      http.get(`${API}/api/v1/quotes`, () => HttpResponse.json({ ...empty, nextCursor: null })),
      http.get(`${API}/api/v1/policies`, ({ request }) => {
        queries.push(new URL(request.url).searchParams.toString());
        return HttpResponse.json(policyPage([policySummary()]));
      }),
    );
    renderSubscription(`/souscription/clients/${DIALLO.id}`);

    const section = await screen.findByRole('region', { name: 'Contrats' });
    const link = await within(section).findByRole('link', { name: 'POL-2027-000001' });
    expect(link.getAttribute('href')).toBe(`/souscription/contrats/${POLICY_ID}`);
    expect(text(section)).toContain('En vigueur');
    expect(queries).toEqual([`partyId=${DIALLO.id}&limit=50`]);
  });

  it('la_liste_des_contrats_pagine', async () => {
    const queries: string[] = [];
    server.use(
      http.get(`${API}/api/v1/policies`, ({ request }) => {
        const params = new URL(request.url).searchParams;
        queries.push(params.toString());
        return HttpResponse.json(
          params.get('cursor') ? policyPage([policySummary(2)]) : policyPage([policySummary(1)], 'suite'),
        );
      }),
    );
    renderSubscription('/souscription/contrats');

    expect(screen.getByRole('link', { name: 'Contrats' })).toBeTruthy();
    const table = await screen.findByRole('table', { name: 'Contrats' });
    expect(within(table).getByRole('link', { name: 'POL-2027-000001' })).toBeTruthy();
    await userEvent.click(screen.getByRole('button', { name: 'Voir plus' }));
    expect(await within(table).findByRole('link', { name: 'POL-2027-000002' })).toBeTruthy();
    expect(queries).toEqual(['limit=50', 'cursor=suite&limit=50']);
    expect(screen.queryByRole('button', { name: 'Voir plus' })).toBeNull();
  });
});
