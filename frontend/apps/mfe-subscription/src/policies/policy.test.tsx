import { cleanup, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';
import { setupServer } from 'msw/node';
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
  attestation,
  BINDABLE,
  BOUND,
  CONFIRMED_CASH,
  POLICY_ID,
  policy,
  policyPage,
  policySummary,
  SCHEDULE_ID,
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

function servePolicy() {
  server.use(
    http.get(`${API}/api/v1/catalog/products/AUTO-PART-GN/versions/0.1/offer`, () => HttpResponse.json(OFFER)),
    http.get(POLICY, () => HttpResponse.json(policy(), { headers: { ETag: '"0"' } })),
    http.get(`${POLICY}/attestation`, () => HttpResponse.json(attestation(), { headers: { ETag: '"0"' } })),
  );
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
