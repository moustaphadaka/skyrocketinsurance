import type { CashSession, CashSessionPage } from '@skyrocket/api-client';
import { cleanup, screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';
import { setupServer } from 'msw/node';
import { afterAll, afterEach, beforeAll, describe, expect, it } from 'vitest';
import { ADMIN_CODE, API, renderSubscription, validateOnBehalf } from '../clients/test-support';
import { READY_TO_BIND, text } from '../quotes/fixtures';

const server = setupServer();
beforeAll(() => server.listen({ onUnhandledFrame: 'error' }));
afterEach(() => {
  cleanup();
  server.resetHandlers();
});
afterAll(() => server.close());

const ID = '0194d4e5-0000-7000-8000-0000000000f1';
const SELF = `/api/v1/cash-sessions/${ID}`;
const SESSIONS = `${API}/api/v1/cash-sessions`;

/** Session de caisse de l'agent : ouverte avec un fonds de 50 000 FG et un reçu de 437 500 FG, sauf `extra`. */
function session(extra: Partial<CashSession> = {}): CashSession {
  return {
    id: ID,
    cashier: 'agent',
    status: 'OPEN',
    currency: 'GNF',
    openingFloat: 50000,
    openedAt: '2027-01-10T08:00:00Z',
    cashTotal: 437500,
    receiptCount: 1,
    expectedAmount: 487500,
    version: 0,
    receipts: [
      {
        paymentId: '0194c3d4-0000-7000-8000-0000000000e3',
        reference: 'PAI-9H3N2RW5VC',
        receiptNumber: 'REC-2027-000001',
        subjectType: 'QUOTE',
        quote: { id: READY_TO_BIND.id, reference: 'DEV-2027-000001 R1' },
        amount: 437500,
        currency: 'GNF',
        payerName: 'Aïssatou Bah',
        confirmedAt: '2027-01-10T09:30:00Z',
        _links: { payment: { href: '/api/v1/payment-requests/0194c3d4-0000-7000-8000-0000000000e3' } },
      },
    ],
    _links: { self: { href: SELF }, close: { href: `${SELF}/closure` } },
    ...extra,
  };
}

const CLOSED = session({
  status: 'CLOSED',
  closedAt: '2027-01-10T18:00:00Z',
  countedAmount: 486500,
  discrepancy: -1000,
  justification: 'Billet de 1 000 rendu en trop.',
  depositReference: 'BRD-1',
  version: 1,
  _links: { self: { href: SELF } },
});

function page(items: CashSession[]): CashSessionPage {
  return { items: items.map(({ receipts: _receipts, ...item }) => item), nextCursor: null, _links: { self: { href: '/x' } } };
}

interface Call {
  path: string;
  ifMatch: string | null;
  body: unknown;
}

describe('caisse agence', () => {
  it('l_agent_ouvre_sa_caisse_et_la_cloture_avec_un_ecart_justifie', async () => {
    let current: CashSession | null = null;
    const calls: Call[] = [];
    server.use(
      http.get(SESSIONS, ({ request }) => {
        const query = new URL(request.url).searchParams;
        expect(query.get('mine')).toBe('true');
        const mine = current ? [current] : [];
        return HttpResponse.json(page(query.get('status') === 'OPEN' ? mine.filter((item) => item.status === 'OPEN') : mine));
      }),
      http.post(SESSIONS, async ({ request }) => {
        calls.push({ path: '/api/v1/cash-sessions', ifMatch: null, body: await request.json() });
        current = session();
        return HttpResponse.json(current, { status: 201, headers: { ETag: '"0"' } });
      }),
      http.get(`${SESSIONS}/:id`, () => HttpResponse.json(current, { headers: { ETag: `"${current!.version}"` } })),
      http.post(`${SESSIONS}/:id/closure`, async ({ request }) => {
        calls.push({ path: `${SELF}/closure`, ifMatch: request.headers.get('If-Match'), body: await request.json() });
        current = CLOSED;
        return HttpResponse.json(current, { headers: { ETag: '"1"' } });
      }),
    );

    renderSubscription('/souscription/caisse');
    const mine = await screen.findByRole('region', { name: 'Ma caisse' });
    expect(screen.queryByRole('region', { name: 'Caisses à valider' })).not.toBeInTheDocument();
    await userEvent.type(await within(mine).findByLabelText('Fonds de caisse'), '50 000');
    await userEvent.click(within(mine).getByRole('button', { name: 'Ouvrir la caisse' }));

    const receipts = await within(mine).findByRole('table', { name: 'Reçus' });
    expect(text(receipts)).toContain('REC-2027-000001');
    expect(text(receipts)).toContain('Aïssatou Bah');
    expect(within(receipts).getByRole('link', { name: 'DEV-2027-000001 R1' })).toHaveAttribute(
      'href',
      `/souscription/devis/${READY_TO_BIND.id}`,
    );
    expect(text(mine)).toContain('Attendu en caisse487 500 FG');

    await userEvent.type(within(mine).getByLabelText('Montant compté'), '486500');
    expect(text(mine)).toContain('Écart avec le montant attendu : -1 000 FG');
    await userEvent.click(within(mine).getByRole('button', { name: 'Clôturer la caisse' }));
    expect(await within(mine).findByText('Justifiez l’écart avant de clôturer.')).toBeInTheDocument();
    await userEvent.type(within(mine).getByLabelText('Justification de l’écart'), 'Billet de 1 000 rendu en trop.');
    await userEvent.type(within(mine).getByLabelText('Bordereau de dépôt (facultatif)'), 'BRD-1');
    await userEvent.click(within(mine).getByRole('button', { name: 'Clôturer la caisse' }));

    expect(await within(mine).findByText(/Caisse close le .* : en attente d’approbation/)).toBeInTheDocument();
    expect(within(mine).getByRole('button', { name: 'Ouvrir la caisse' })).toBeInTheDocument();
    const history = await screen.findByRole('table', { name: 'Mes caisses précédentes' });
    expect(text(history)).toContain('Close, à approuver');
    expect(text(history)).toContain('-1 000 FG');
    expect(calls).toEqual([
      { path: '/api/v1/cash-sessions', ifMatch: null, body: { openingFloat: 50000 } },
      {
        path: `${SELF}/closure`,
        ifMatch: '"0"',
        body: { countedAmount: 486500, justification: 'Billet de 1 000 rendu en trop.', depositReference: 'BRD-1' },
      },
    ]);
  });

  it('le_recu_d_une_echeance_porte_le_numero_de_sa_quittance', async () => {
    const open = session();
    const [first] = open.receipts ?? [];
    const { quote: _quote, ...receipt } = first!;
    const current = session({
      receipts: [{ ...receipt, subjectType: 'INVOICE', invoice: { id: '0194e5f6-0000-7000-8000-0000000000c2', number: 'QUI-2027-000002' } }],
    });
    server.use(
      http.get(SESSIONS, () => HttpResponse.json(page([current]))),
      http.get(`${SESSIONS}/:id`, () => HttpResponse.json(current, { headers: { ETag: '"0"' } })),
    );

    renderSubscription('/souscription/caisse');
    const mine = await screen.findByRole('region', { name: 'Ma caisse' });
    const receipts = await within(mine).findByRole('table', { name: 'Reçus' });

    expect(text(receipts)).toContain('Quittance QUI-2027-000002');
    expect(within(receipts).queryByRole('link')).not.toBeInTheDocument();
  });

  it('l_administrateur_approuve_une_cloture', async () => {
    let current: CashSession = { ...CLOSED, _links: { self: { href: SELF }, approve: { href: `${SELF}/approval` } } };
    const calls: Call[] = [];
    server.use(
      http.get(SESSIONS, ({ request }) => {
        const query = new URL(request.url).searchParams;
        return HttpResponse.json(page(query.get('status') === 'CLOSED' && current.status === 'CLOSED' ? [current] : []));
      }),
      http.get(`${SESSIONS}/:id`, () => HttpResponse.json(current, { headers: { ETag: `"${current.version}"` } })),
      http.post(`${SESSIONS}/:id/approval`, async ({ request }) => {
        calls.push({ path: `${SELF}/approval`, ifMatch: request.headers.get('If-Match'), body: await request.json() });
        current = {
          ...CLOSED,
          status: 'APPROVED',
          approvedAt: '2027-01-11T09:00:00Z',
          approvedBy: 'adm',
          approvalComment: 'Conforme au bordereau.',
          version: 2,
        };
        return HttpResponse.json(current, { headers: { ETag: '"2"' } });
      }),
    );

    renderSubscription('/souscription/caisse', ['TENANT_ADMIN']);
    const pending = await screen.findByRole('region', { name: 'Caisses à valider' });
    await userEvent.click(await within(pending).findByRole('link', { name: /Caisse de agent du/ }));

    const region = await screen.findByRole('region', { name: /Caisse de agent du/ });
    expect(await within(region).findByText('Billet de 1 000 rendu en trop.')).toBeInTheDocument();
    expect(text(region)).toContain('Écart-1 000 FG');
    expect(text(region)).toContain('Bordereau de dépôtBRD-1');
    expect(within(region).queryByRole('button', { name: 'Clôturer la caisse' })).not.toBeInTheDocument();
    await userEvent.type(within(region).getByLabelText('Commentaire (facultatif)'), 'Conforme au bordereau.');
    await userEvent.click(within(region).getByRole('button', { name: 'Approuver la clôture' }));

    expect(await within(region).findByText(/Approuvée le .* par adm/)).toBeInTheDocument();
    expect(within(region).queryByRole('button', { name: 'Approuver la clôture' })).not.toBeInTheDocument();
    expect(calls).toEqual([{ path: `${SELF}/approval`, ifMatch: '"1"', body: { comment: 'Conforme au bordereau.' } }]);
  });

  it('le_lien_caisse_n_apparait_qu_aux_encaisseurs', async () => {
    server.use(http.get(`${API}/api/v1/quotes`, () => HttpResponse.json({ items: [], _links: { self: { href: '/x' } } })));
    renderSubscription('/souscription/devis', ['BROKER']);
    const nav = await screen.findByRole('navigation');
    expect(within(nav).queryByRole('link', { name: 'Caisse' })).not.toBeInTheDocument();
    cleanup();

    renderSubscription('/souscription/devis', ['UNDERWRITER']);
    expect(within(await screen.findByRole('navigation')).getByRole('link', { name: 'Caisse' })).toHaveAttribute(
      'href',
      '/souscription/caisse',
    );
  });

  it('la_caisse_s_approuve_au_nom_d_un_autre_administrateur', async () => {
    const reason = 'Seul administrateur de l’agence, écart vérifié au coffre';
    let current: CashSession = { ...CLOSED, _links: { self: { href: SELF }, approveOnBehalf: { href: `${SELF}/approval` } } };
    const calls: Call[] = [];
    server.use(
      http.get(SESSIONS, ({ request }) => {
        const query = new URL(request.url).searchParams;
        return HttpResponse.json(page(query.get('status') === 'CLOSED' && current.status === 'CLOSED' ? [current] : []));
      }),
      http.get(`${SESSIONS}/:id`, () => HttpResponse.json(current, { headers: { ETag: `"${current.version}"` } })),
      http.post(`${SESSIONS}/:id/approval`, async ({ request }) => {
        calls.push({ path: `${SELF}/approval`, ifMatch: request.headers.get('If-Match'), body: await request.json() });
        current = {
          ...CLOSED,
          status: 'APPROVED',
          approvedAt: '2027-01-11T09:00:00Z',
          approvedBy: 'agent',
          approvalComment: 'Conforme au bordereau.',
          onBehalfReason: reason,
          version: 2,
        };
        return HttpResponse.json(current, { headers: { ETag: '"2"' } });
      }),
    );

    renderSubscription('/souscription/caisse', ['TENANT_ADMIN']);
    const pending = await screen.findByRole('region', { name: 'Caisses à valider' });
    await userEvent.click(await within(pending).findByRole('link', { name: /Caisse de agent du/ }));
    const region = await screen.findByRole('region', { name: /Caisse de agent du/ });
    expect(await within(region).findByText('Billet de 1 000 rendu en trop.')).toBeInTheDocument();
    expect(within(region).queryByRole('button', { name: 'Approuver la clôture' })).not.toBeInTheDocument();
    await userEvent.type(within(region).getByLabelText('Commentaire (facultatif)'), 'Conforme au bordereau.');
    await userEvent.click(within(region).getByRole('button', { name: 'Approuver au nom d’un autre administrateur…' }));
    const dialog = screen.getByRole('dialog', { name: 'Approuver la clôture au nom d’un autre administrateur' });
    expect(text(dialog)).toContain('Vous agissez au nom de : un autre administrateur');
    await validateOnBehalf(dialog, reason);

    expect(
      await within(region).findByText(
        /^Approuvée le .* par agent au nom d’un autre administrateur — motif : Seul administrateur de l’agence, écart vérifié au coffre\.$/,
      ),
    ).toBeInTheDocument();
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    expect(calls).toEqual([
      { path: `${SELF}/approval`, ifMatch: '"1"', body: { comment: 'Conforme au bordereau.', onBehalf: { reason, code: ADMIN_CODE } } },
    ]);
  });
});
