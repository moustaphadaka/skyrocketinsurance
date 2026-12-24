import type { PaymentRequest, PaymentRequestList } from '@skyrocket/api-client';
import { cleanup, screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';
import { setupServer } from 'msw/node';
import { afterAll, afterEach, beforeAll, describe, expect, it } from 'vitest';
import { API, DIALLO, renderSubscription } from '../clients/test-support';
import { CATALOG, EVIDENCE, OFFER, payment, PAYMENT_PROPOSAL, payments, READY_TO_BIND, text } from './fixtures';

const server = setupServer();
beforeAll(() => server.listen({ onUnhandledFrame: 'error' }));
afterEach(() => {
  cleanup();
  server.resetHandlers();
});
afterAll(() => server.close());

const QUOTE = `${API}/api/v1/quotes/${READY_TO_BIND.id}`;
const PAYMENTS = `${API}/api/v1/payment-requests`;
const PAGE = `/souscription/devis/${READY_TO_BIND.id}`;
const PENDING = payment();

interface Call {
  path: string;
  ifMatch: string | null;
  key: string | null;
  body: string;
}

/** Devis prêt à émettre et ses lectures servis ; la liste des paiements est celle que renvoie `list`. */
function serve(list: () => PaymentRequestList) {
  server.use(
    http.get(`${API}/api/v1/catalog/products`, () => HttpResponse.json(CATALOG)),
    http.get(`${API}/api/v1/catalog/products/AUTO-PART-GN/versions/0.1/offer`, () => HttpResponse.json(OFFER)),
    http.get(`${API}/api/v1/parties/${DIALLO.id}`, () => HttpResponse.json(DIALLO, { headers: { ETag: '"0"' } })),
    http.get(`${API}/api/v1/quotes/:id/history`, () => HttpResponse.json({ items: [], _links: { self: { href: '/x' } } })),
    http.get(`${API}/api/v1/quotes/:id/revisions`, () => HttpResponse.json({ items: [], _links: { self: { href: '/x' } } })),
    http.get(`${QUOTE}/evidence`, () => HttpResponse.json(EVIDENCE)),
    http.get(QUOTE, () => HttpResponse.json(READY_TO_BIND, { headers: { ETag: '"9"' } })),
    http.get(PAYMENTS, ({ request }) => {
      expect(new URL(request.url).searchParams.get('quoteId')).toBe(READY_TO_BIND.id);
      return HttpResponse.json(list());
    }),
  );
}

/** POST `path` des paiements : note l'appel et répond `next()` avec le code `status`. */
function post(path: string, calls: Call[], next: () => PaymentRequest, status = 200) {
  return http.post(`${API}${path}`, async ({ request }) => {
    calls.push({
      path,
      ifMatch: request.headers.get('If-Match'),
      key: request.headers.get('Idempotency-Key'),
      body: await request.text(),
    });
    const saved = next();
    return HttpResponse.json(saved, { status, headers: { ETag: `"${saved.version}"` } });
  });
}

async function panel() {
  return screen.findByRole('region', { name: 'Paiement' });
}

describe('paiement Orange Money du devis prêt à émettre', () => {
  it('l_agent_demande_le_paiement', async () => {
    let sent: PaymentRequest | null = null;
    const calls: Call[] = [];
    serve(() => (sent ? payments([sent]) : payments([], PAYMENT_PROPOSAL)));
    server.use(
      post('/api/v1/payment-requests', calls, () => (sent = PENDING), 201),
      post(`/api/v1/payment-requests/${PENDING.id}/status-check`, calls, () => (sent = {
        ...PENDING,
        lastCheckedAt: '2027-01-11T12:31:00Z',
      })),
    );

    renderSubscription(PAGE);
    const region = await panel();
    const phone = await within(region).findByLabelText('Téléphone Orange Money du payeur');
    expect(text(region)).toContain('Montant à payer : 437 500 FG');
    expect(text(region)).toContain('Échéance 1 sur 4');
    expect(text(region)).toContain('Compte marchand du distributeur : SkyRocket Insurance (OM-GN-0001)');
    expect(phone).toHaveValue('+224622123456');
    await userEvent.clear(phone);
    await userEvent.type(phone, '622998877');
    await userEvent.click(within(region).getByRole('button', { name: 'Demander le paiement' }));

    expect(await within(region).findByText(/En attente de la validation du client/)).toBeInTheDocument();
    expect(text(region)).toContain('Demande PAI-7K2M9QX4TB envoyée');
    expect(text(region)).toContain('au +224 622 12 34 56 : 437 500 FG, échéance 1 sur 4.');
    expect(within(region).queryByRole('button', { name: 'Demander le paiement' })).not.toBeInTheDocument();
    expect(calls).toEqual([
      {
        path: '/api/v1/payment-requests',
        ifMatch: null,
        key: expect.any(String),
        body: JSON.stringify({ quoteId: READY_TO_BIND.id, method: 'ORANGE_MONEY', payerPhone: '622998877' }),
      },
    ]);

    await userEvent.click(within(region).getByRole('button', { name: 'Vérifier le statut' }));
    expect(await within(region).findByText(/Statut vérifié auprès de l’opérateur le/)).toBeInTheDocument();
    expect(calls[1]).toMatchObject({ path: `/api/v1/payment-requests/${PENDING.id}/status-check`, ifMatch: null });
  });

  it('la_demande_en_attente_se_confirme', async () => {
    let reads = 0;
    const confirmed = payment({
      status: 'CONFIRMED',
      notifiedAt: '2027-01-11T12:32:00Z',
      confirmedAt: '2027-01-11T12:32:00Z',
      transactionId: 'MP270111.1232.A12345',
      version: 2,
    });
    serve(() => (++reads === 1 ? payments([PENDING]) : payments([confirmed])));

    renderSubscription(PAGE);
    const region = await panel();
    expect(await within(region).findByText(/En attente de la validation du client/)).toBeInTheDocument();

    expect(await within(region).findByText(/Paiement confirmé le/, {}, { timeout: 5000 })).toBeInTheDocument();
    expect(text(region)).toContain(
      ': 437 500 FG, transaction MP270111.1232.A12345, encaissé sur le compte SkyRocket Insurance (OM-GN-0001).',
    );
    expect(within(region).queryByRole('button', { name: 'Annuler la demande' })).not.toBeInTheDocument();
    expect(within(region).queryByRole('button', { name: 'Demander le paiement' })).not.toBeInTheDocument();
  });

  it('un_echec_montre_le_motif_et_permet_une_nouvelle_demande', async () => {
    const failed = payment({ status: 'FAILED', failedAt: '2027-01-11T12:33:00Z', failureReason: 'Solde insuffisant', version: 2 });
    const retried = payment({ id: '0194c3d4-0000-7000-8000-0000000000e2', reference: 'PAI-8M3N0RY5VC' });
    let sent = false;
    const calls: Call[] = [];
    serve(() => (sent ? payments([retried, failed]) : payments([failed], PAYMENT_PROPOSAL)));
    server.use(post('/api/v1/payment-requests', calls, () => ((sent = true), retried), 201));

    renderSubscription(PAGE);
    const region = await panel();
    expect(await within(region).findByText(/Paiement refusé le .* : Solde insuffisant/)).toBeInTheDocument();
    await userEvent.click(within(region).getByRole('button', { name: 'Envoyer une nouvelle demande' }));

    expect(await within(region).findByText(/Demande PAI-8M3N0RY5VC envoyée/)).toBeInTheDocument();
    expect(JSON.parse(calls[0]!.body)).toEqual({
      quoteId: READY_TO_BIND.id,
      method: 'ORANGE_MONEY',
      payerPhone: '+224622123456',
    });
    const history = within(region).getByRole('list', { name: 'Demandes précédentes' });
    expect(text(history)).toContain('PAI-7K2M9QX4TB');
    expect(text(history)).toContain('Refusée : Solde insuffisant');
  });

  it('l_agent_annule_la_demande', async () => {
    const cancelled = payment({ status: 'CANCELLED', cancelledAt: '2027-01-11T12:34:00Z', cancelledBy: 'agent', version: 2 });
    let done = false;
    const calls: Call[] = [];
    serve(() => (done ? payments([cancelled], PAYMENT_PROPOSAL) : payments([PENDING])));
    server.use(
      post(`/api/v1/payment-requests/${PENDING.id}/cancellation`, calls, () => ((done = true), cancelled)),
    );

    renderSubscription(PAGE);
    const region = await panel();
    await userEvent.click(await within(region).findByRole('button', { name: 'Annuler la demande' }));

    expect(await within(region).findByText(/Demande annulée le .* par agent\./)).toBeInTheDocument();
    expect(calls).toEqual([
      { path: `/api/v1/payment-requests/${PENDING.id}/cancellation`, ifMatch: '"1"', key: expect.any(String), body: '' },
    ]);
    expect(within(region).getByRole('button', { name: 'Envoyer une nouvelle demande' })).toBeInTheDocument();
  });

  it('le_courtier_suit_le_paiement_sans_le_demander', async () => {
    const late = payment({
      status: 'CONFIRMED',
      confirmedAt: '2027-01-11T12:50:00Z',
      transactionId: 'MP270111.1250.B67890',
      anomaly: 'LATE_CONFIRMATION',
      version: 3,
    });
    const expired = payment({
      id: '0194c3d4-0000-7000-8000-0000000000e0',
      reference: 'PAI-6J1K8PW3SA',
      status: 'EXPIRED',
      expiredAt: '2027-01-11T12:15:00Z',
      createdAt: '2027-01-11T12:00:00Z',
      version: 2,
    });
    serve(() => payments([late, expired]));

    renderSubscription(PAGE, ['BROKER']);
    const region = await panel();
    expect(await within(region).findByText(/Paiement confirmé le/)).toBeInTheDocument();
    expect(text(region)).toContain(
      'Anomalie signalée : le paiement a été confirmé après l’échéance de la demande. Une tâche est ouverte pour l’administrateur.',
    );
    expect(text(within(region).getByRole('list', { name: 'Demandes précédentes' }))).toContain('PAI-6J1K8PW3SA');
    expect(within(region).queryByRole('textbox')).not.toBeInTheDocument();
    expect(within(region).queryByRole('button')).not.toBeInTheDocument();
  });
});
