import type { PaymentRequest, Policy, PolicyInvoice } from '@skyrocket/api-client';
import { cleanup, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';
import { setupServer } from 'msw/node';
import { afterAll, afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';
import { API, renderSubscription } from '../clients/test-support';
import { offline, OFFER, text } from '../quotes/fixtures';
import {
  ANNULMENT_SIMULATION,
  attestation,
  INSTALMENT_2_PROPOSAL,
  INSTALMENT_2_RECEIPT_ID,
  invoice,
  INVOICE_IDS,
  invoiceDetail,
  NEW_BUSINESS,
  paidInvoice,
  POLICY_ID,
  quarterly,
  REFUND_INVOICE,
  SIMULATION,
  templates,
  transactions,
  policyCommissions,
} from './policy-fixtures';

const server = setupServer();
beforeAll(() => server.listen({ onUnhandledFrame: 'error' }));
beforeEach(() => {
  URL.createObjectURL = vi.fn(() => 'blob:quittance');
  URL.revokeObjectURL = vi.fn();
});
afterEach(() => {
  cleanup();
  server.resetHandlers();
});
afterAll(() => server.close());

const POLICY = `${API}/api/v1/policies/${POLICY_ID}`;
const SELF = `/api/v1/policies/${POLICY_ID}`;
const gnf = (amount: string) => ({ amount, currency: 'GNF' });

function servePolicy(read: () => Policy) {
  server.use(
    http.get(`${API}/api/v1/catalog/products/AUTO-PART-GN/versions/0.1/offer`, () => HttpResponse.json(OFFER)),
    http.get(POLICY, () => {
      const current = read();
      return HttpResponse.json(current, { headers: { ETag: `"${current.version}"` } });
    }),
    http.get(`${POLICY}/attestation`, () => HttpResponse.json(attestation(), { headers: { ETag: '"0"' } })),
    http.get(`${POLICY}/commissions`, () => HttpResponse.json(policyCommissions())),
    http.get(`${POLICY}/transactions`, () => HttpResponse.json(transactions(NEW_BUSINESS))),
  );
}

/** Ligne du tableau des quittances, par son numéro. */
function row(number: string): HTMLElement {
  const table = screen.getByRole('table', { name: 'Quittances' });
  return within(table).getByRole('rowheader', { name: number }).closest('tr') as HTMLElement;
}

const PAYMENT_TEMPLATE = {
  method: 'POST' as const,
  target: '/api/v1/payment-requests',
  title: 'Demander le paiement de l’échéance',
  properties: [{ name: 'method', required: true, type: 'text' }],
};

const REFUND_TEMPLATE = {
  method: 'POST' as const,
  target: `${SELF}/invoices/${INVOICE_IDS[4]}/refund`,
  title: 'Enregistrer le remboursement',
  properties: [
    { name: 'method', required: true, type: 'text' },
    { name: 'reference', required: true, type: 'text', maxLength: 100 },
    { name: 'note', required: false, type: 'textarea', maxLength: 500 },
  ],
};

describe('quittances du contrat', () => {
  it('le_tableau_montre_l_etat_de_chaque_quittance', async () => {
    servePolicy(() => quarterly());
    renderSubscription(`/souscription/contrats/${POLICY_ID}`);

    await screen.findByRole('table', { name: 'Quittances' });
    expect(text(row('QUI-2027-000001'))).toContain('Payée');
    expect(text(row('QUI-2027-000001'))).toContain('40 500 FG');
    expect(text(row('QUI-2027-000001'))).toContain('1 sur 4');
    expect(text(row('QUI-2027-000002'))).toContain('À payer le 15 avril 2027');
    expect(text(row('QUI-2027-000003'))).toContain('En retard');
    expect(text(row('QUI-2027-000004'))).toContain('Annulée');
    expect(text(row('QUI-2027-000005'))).toContain('Remboursement');
    expect(text(row('QUI-2027-000005'))).toContain('À rembourser');
    expect(within(row('QUI-2027-000002')).getByRole('button', { name: 'Encaisser l’échéance 2/4' })).toBeTruthy();
    expect(within(row('QUI-2027-000003')).getByRole('button', { name: 'Encaisser l’échéance 3/4' })).toBeTruthy();
    expect(within(row('QUI-2027-000004')).queryByRole('button')).toBeNull();
    // Le remboursement s'enregistre par un administrateur seulement.
    expect(within(row('QUI-2027-000005')).queryByRole('button')).toBeNull();
    expect(within(row('QUI-2027-000001')).getByRole('button', { name: 'Télécharger la quittance QUI-2027-000001' })).toBeTruthy();
  });

  it('l_echeance_deux_s_encaisse_en_especes_puis_se_telecharge', async () => {
    let paid: PaymentRequest | null = null;
    const bodies: unknown[] = [];
    const second = () =>
      paid
        ? paidInvoice(2, INSTALMENT_2_RECEIPT_ID, { paymentReference: paid.reference })
        : invoice(2);
    servePolicy(() => {
      const base = quarterly();
      if (!paid) return base;
      return {
        ...base,
        invoices: base.invoices.map((item) => (item.instalment === 2 ? second() : item)),
        documents: [
          ...base.documents,
          {
            id: INSTALMENT_2_RECEIPT_ID,
            kind: 'INSTALMENT_RECEIPT',
            fileName: 'QUI-2027-000002-quittance.pdf',
            mediaType: 'application/pdf',
            size: 20480,
            sha256: 'e'.repeat(64),
            createdAt: '2027-04-10T10:00:00Z',
            _links: { download: { href: `${SELF}/documents/${INSTALMENT_2_RECEIPT_ID}` } },
          },
        ],
      };
    });
    server.use(
      http.get(`${POLICY}/invoices/${INVOICE_IDS[1]}`, () => {
        const detail: PolicyInvoice = paid
          ? invoiceDetail(second(), {
              payments: [
                {
                  id: paid.id,
                  reference: paid.reference,
                  method: 'CASH',
                  status: 'CONFIRMED',
                  amount: gnf('40500'),
                  receiptNumber: 'REC-2027-000002',
                  createdAt: paid.createdAt,
                  createdBy: 'agent',
                  confirmedAt: '2027-04-10T10:00:00Z',
                  _links: { self: { href: `/api/v1/payment-requests/${paid.id}` } },
                },
              ],
            })
          : invoiceDetail(invoice(2), { proposal: INSTALMENT_2_PROPOSAL, _templates: { requestPayment: PAYMENT_TEMPLATE } });
        return HttpResponse.json(detail, { headers: { ETag: `"${detail.version}"` } });
      }),
      http.post(`${API}/api/v1/payment-requests`, async ({ request }) => {
        bodies.push(await request.json());
        paid = offline('CASH', {
          status: 'CONFIRMED',
          subjectType: 'INVOICE',
          invoice: { id: INVOICE_IDS[1]!, number: 'QUI-2027-000002' },
          amount: 40500,
          instalment: 2,
          instalments: 4,
          confirmedAt: '2027-04-10T10:00:00Z',
          receiptNumber: 'REC-2027-000002',
          _links: { self: { href: '/api/v1/payment-requests/0194c3d4-0000-7000-8000-0000000000e3' } },
        });
        return HttpResponse.json(paid, { status: 201, headers: { ETag: '"0"' } });
      }),
      http.get(`${API}/api/v1/payment-requests/:id`, () => HttpResponse.json(paid, { headers: { ETag: '"0"' } })),
      http.get(`${POLICY}/documents/${INSTALMENT_2_RECEIPT_ID}`, () =>
        new HttpResponse(new Uint8Array([37, 80, 68, 70]), { headers: { 'Content-Type': 'application/pdf' } }),
      ),
    );
    const click = vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(function (this: HTMLAnchorElement) {
      expect(this.download).toBe('QUI-2027-000002-quittance.pdf');
    });
    renderSubscription(`/souscription/contrats/${POLICY_ID}`);

    await screen.findByRole('table', { name: 'Quittances' });
    await userEvent.click(within(row('QUI-2027-000002')).getByRole('button', { name: 'Encaisser l’échéance 2/4' }));
    const panel = await screen.findByRole('region', { name: 'Paiement de l’échéance 2/4 (QUI-2027-000002)' });
    expect(text(panel)).toContain('Montant à payer : 40 500 FG');
    await userEvent.click(await within(panel).findByRole('button', { name: 'Encaisser les espèces' }));

    expect(await within(panel).findByText(/Reçu REC-2027-000002/)).toBeTruthy();
    expect(bodies).toEqual([{ invoiceId: INVOICE_IDS[1], method: 'CASH' }]);
    await waitFor(() => expect(text(row('QUI-2027-000002'))).toContain('Payée'));
    await userEvent.click(within(row('QUI-2027-000002')).getByRole('button', { name: 'Télécharger la quittance QUI-2027-000002' }));
    await waitFor(() => expect(click).toHaveBeenCalledTimes(1));
    click.mockRestore();
  });

  it('l_administrateur_enregistre_le_remboursement_et_relit_sur_412', async () => {
    let version = 0;
    let refunded = false;
    const calls: { ifMatch: string | null; body: unknown }[] = [];
    servePolicy(() =>
      refunded
        ? quarterly({
            invoices: [
              ...quarterly().invoices.slice(0, 4),
              { ...REFUND_INVOICE, status: 'REFUNDED', refundMethod: 'BANK_TRANSFER', refundReference: 'VIR-REMB-0042' },
            ],
          })
        : quarterly(),
    );
    server.use(
      http.get(`${POLICY}/invoices/${INVOICE_IDS[4]}`, () =>
        HttpResponse.json(invoiceDetail(REFUND_INVOICE, { version, _templates: { recordInvoiceRefund: REFUND_TEMPLATE } }), {
          headers: { ETag: `"${version}"` },
        }),
      ),
      http.post(`${POLICY}/invoices/${INVOICE_IDS[4]}/refund`, async ({ request }) => {
        const ifMatch = request.headers.get('If-Match');
        calls.push({ ifMatch, body: await request.json() });
        if (calls.length === 1) {
          // Un autre administrateur a modifié la quittance entre-temps.
          version = 1;
          return HttpResponse.json(
            { type: 'about:blank', title: 'Précondition', status: 412, code: 'PRECONDITION_FAILED', retryable: false },
            { status: 412, headers: { 'Content-Type': 'application/problem+json' } },
          );
        }
        refunded = true;
        return HttpResponse.json({ ...REFUND_INVOICE, status: 'REFUNDED', version: 2 }, { headers: { ETag: '"2"' } });
      }),
    );
    renderSubscription(`/souscription/contrats/${POLICY_ID}`, ['TENANT_ADMIN']);

    await screen.findByRole('table', { name: 'Quittances' });
    await userEvent.click(within(row('QUI-2027-000005')).getByRole('button', { name: 'Enregistrer le remboursement' }));
    const panel = await screen.findByRole('region', { name: 'Remboursement de la quittance QUI-2027-000005' });
    expect(text(panel)).toContain('40 500 FG');
    await userEvent.click(await within(panel).findByRole('button', { name: 'Confirmer le remboursement' }));
    expect(text(panel)).toContain('Indiquez la référence de l’opération.');
    expect(calls).toHaveLength(0);

    await userEvent.click(within(panel).getByLabelText('Virement'));
    await userEvent.type(within(panel).getByLabelText('Référence de l’opération'), 'VIR-REMB-0042');
    await userEvent.click(within(panel).getByRole('button', { name: 'Confirmer le remboursement' }));
    expect(await within(panel).findByRole('alert')).toHaveTextContent('La quittance a changé entre-temps');
    await userEvent.click(within(panel).getByRole('button', { name: 'Confirmer le remboursement' }));

    expect(await screen.findByText('Remboursement enregistré.')).toBeTruthy();
    await waitFor(() => expect(text(row('QUI-2027-000005'))).toContain('Remboursée'));
    expect(text(row('QUI-2027-000005'))).toContain('VIR-REMB-0042');
    const body = { method: 'BANK_TRANSFER', reference: 'VIR-REMB-0042' };
    expect(calls).toEqual([
      { ifMatch: '"0"', body },
      { ifMatch: '"1"', body },
    ]);
  });
});

describe('simulations et quittances', () => {
  /** Valeur d'un fait (dt/dd) d'une région, par son libellé. */
  function fact(region: HTMLElement, label: string): string {
    const term = within(region).getByText(label, { selector: 'dt' });
    return text(term.nextElementSibling as HTMLElement);
  }

  it('la_resiliation_simulee_montre_le_remboursement_et_les_echeances_annulees', async () => {
    servePolicy(() => quarterly({ _templates: templates('simulateCancellation', 'cancel') }));
    server.use(
      http.post(`${POLICY}/cancellation-simulations`, () =>
        HttpResponse.json({
          ...SIMULATION,
          refundDue: { netPremium: gnf('0'), policyFee: gnf('0'), taxes: gnf('0'), rounding: gnf('0'), total: gnf('19600') },
          cancelledInvoices: 3,
        }),
      ),
    );
    renderSubscription(`/souscription/contrats/${POLICY_ID}`);

    const management = await screen.findByRole('region', { name: 'Gestion du contrat' });
    await userEvent.click(within(management).getByRole('button', { name: 'Résilier' }));
    await userEvent.type(within(management).getByLabelText('Date d’effet'), '2027-04-11');
    await userEvent.selectOptions(within(management).getByLabelText('Motif'), 'Vente du véhicule');
    await userEvent.click(within(management).getByRole('button', { name: 'Simuler la résiliation' }));

    const result = await within(management).findByRole('region', { name: 'Résiliation simulée' });
    expect(fact(result, 'Remboursement à l’assuré')).toBe('19 600 FG');
    expect(fact(result, 'Échéances annulées')).toBe('3');
  });

  it('l_annulation_simulee_sans_remboursement_le_dit', async () => {
    servePolicy(() => quarterly({ _templates: templates('simulateAnnulment', 'annul') }));
    server.use(
      http.post(`${POLICY}/annulment-simulations`, () => HttpResponse.json({ ...ANNULMENT_SIMULATION, cancelledInvoices: 3 })),
    );
    renderSubscription(`/souscription/contrats/${POLICY_ID}`);

    const management = await screen.findByRole('region', { name: 'Gestion du contrat' });
    await userEvent.click(within(management).getByRole('button', { name: 'Annuler le contrat' }));
    await userEvent.selectOptions(within(management).getByLabelText('Motif'), 'Erreur d’émission');
    await userEvent.click(within(management).getByRole('button', { name: 'Simuler l’annulation' }));

    const result = await within(management).findByRole('region', { name: 'Annulation simulée' });
    expect(fact(result, 'Remboursement à l’assuré')).toBe('Aucun');
    expect(fact(result, 'Échéances annulées')).toBe('3');
  });
});

const NOTICE_ID = '0194e5f6-0000-7000-8000-0000000000b8';

/** Avis de mise en demeure de l'échéance 2, classé dans les documents du contrat. */
const NOTICE_DOCUMENT: Policy['documents'][number] = {
  id: NOTICE_ID,
  kind: 'FORMAL_NOTICE',
  fileName: 'QUI-2027-000002-mise-en-demeure.pdf',
  mediaType: 'application/pdf',
  size: 18432,
  sha256: 'f'.repeat(64),
  createdAt: '2027-04-25T06:00:00Z',
  _links: { download: { href: `${SELF}/documents/${NOTICE_ID}` } },
};

/** Le contrat trimestriel dont les quittances 2 et 3 sont remplacées. */
function withInvoices(second: PolicyInvoice, third: PolicyInvoice = invoice(3, { overdue: true })): Policy {
  const base = quarterly();
  return {
    ...base,
    invoices: base.invoices.map((item) => (item.instalment === 2 ? second : item.instalment === 3 ? third : item)),
    documents: [...base.documents, NOTICE_DOCUMENT],
  };
}

describe('relances et procédure de non-paiement', () => {
  it('une_quittance_dit_ses_relances', async () => {
    servePolicy(() =>
      withInvoices(
        invoice(2, {
          reminders: [
            { offsetDays: -30, remindedOn: '2027-03-16' },
            { offsetDays: -7, remindedOn: '2027-04-08' },
          ],
        }),
        invoice(3, { overdue: true, reminders: [{ offsetDays: 3, remindedOn: '2027-07-18' }] }),
      ),
    );
    renderSubscription(`/souscription/contrats/${POLICY_ID}`);

    await screen.findByRole('table', { name: 'Quittances' });
    expect(text(row('QUI-2027-000002'))).toContain('Relancée le 16 mars 2027 (J-30), le 8 avril 2027 (J-7)');
    expect(text(row('QUI-2027-000003'))).toContain('Relancée le 18 juillet 2027 (J+3)');
    expect(text(row('QUI-2027-000001'))).not.toContain('Relancée');
  });

  it('une_quittance_en_procedure_dit_l_etape_et_la_suite', async () => {
    servePolicy(() =>
      withInvoices(
        invoice(2, {
          overdue: true,
          dunning: { stage: 'FORMAL_NOTICE', formalNoticeOn: '2027-04-25', suspensionOn: '2027-05-25' },
          _links: {
            self: { href: `${SELF}/invoices/${INVOICE_IDS[1]}` },
            policy: { href: SELF },
            formalNotice: { href: `${SELF}/documents/${NOTICE_ID}` },
          },
        }),
      ),
    );
    server.use(
      http.get(`${POLICY}/documents/${NOTICE_ID}`, () =>
        new HttpResponse(new Uint8Array([37, 80, 68, 70]), { headers: { 'Content-Type': 'application/pdf' } }),
      ),
    );
    const click = vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(function (this: HTMLAnchorElement) {
      expect(this.download).toBe('QUI-2027-000002-mise-en-demeure.pdf');
    });
    renderSubscription(`/souscription/contrats/${POLICY_ID}`);

    await screen.findByRole('table', { name: 'Quittances' });
    const second = row('QUI-2027-000002');
    expect(text(second)).toContain('Mise en demeure le 25 avril 2027 — suspension le 25 mai 2027 sans paiement');
    expect(within(row('QUI-2027-000003')).queryByRole('button', { name: 'Avis de mise en demeure' })).toBeNull();
    await userEvent.click(within(second).getByRole('button', { name: 'Avis de mise en demeure' }));
    await waitFor(() => expect(click).toHaveBeenCalledTimes(1));
    click.mockRestore();
  });

  it('un_contrat_suspendu_faute_de_paiement_le_dit', async () => {
    servePolicy(() => ({
      ...withInvoices(
        invoice(2, {
          overdue: true,
          dunning: {
            stage: 'SUSPENDED',
            formalNoticeOn: '2027-04-25',
            suspendedOn: '2027-05-25',
            cancellationOn: '2027-06-04',
          },
        }),
      ),
      status: 'SUSPENDED',
    }));
    renderSubscription(`/souscription/contrats/${POLICY_ID}`);

    await screen.findByRole('table', { name: 'Quittances' });
    expect(text(row('QUI-2027-000002'))).toContain('Suspendu le 25 mai 2027 faute de paiement — résiliation le 4 juin 2027');
  });

  it('une_procedure_levee_ou_menee_a_terme_le_dit', async () => {
    servePolicy(() =>
      withInvoices(
        paidInvoice(2, INSTALMENT_2_RECEIPT_ID, {
          dunning: { stage: 'CLOSED', formalNoticeOn: '2027-04-25', closedOn: '2027-05-02', outcome: 'PAID' },
        }),
        invoice(3, {
          overdue: true,
          dunning: {
            stage: 'CANCELLED',
            formalNoticeOn: '2027-07-25',
            suspendedOn: '2027-08-24',
            cancelledOn: '2027-09-03',
            closedOn: '2027-09-03',
            outcome: 'POLICY_ENDED',
          },
        }),
      ),
    );
    renderSubscription(`/souscription/contrats/${POLICY_ID}`);

    await screen.findByRole('table', { name: 'Quittances' });
    expect(text(row('QUI-2027-000002'))).toContain('Mise en demeure du 25 avril 2027 levée le 2 mai 2027 par le paiement');
    expect(text(row('QUI-2027-000003'))).toContain('Résilié le 3 septembre 2027 faute de paiement');
  });
});
