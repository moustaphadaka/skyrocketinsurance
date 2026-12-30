import type { PortalPolicyDetail, PortalPolicyPage } from '@skyrocket/api-client';
import { cleanup, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';
import { setupServer } from 'msw/node';
import { afterAll, afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';
import { brandHandler, PORTAL, problem, renderAt, signedIn, storedDevice, storedSession, TENANT, trustedDevice } from './testing';

const server = setupServer();
beforeAll(() => server.listen({ onUnhandledFrame: 'error' }));
afterEach(() => server.resetHandlers());
afterAll(() => server.close());

const ID = '0194e5f6-0000-7000-8000-0000000000a1';
const DOCUMENT = '0194e5f6-0000-7000-8000-0000000000c1';
const VERIFY = 'https://api.skyrocket.example/verify/attestations/0194e5f6-0000-7000-8000-0000000000b1?s=k3Jd9Qw';

const PAGE: PortalPolicyPage = {
  items: [
    {
      id: ID,
      number: 'POL-2027-000001',
      product: 'Auto Particulier Guinée',
      status: 'IN_FORCE',
      holder: 'Fatoumata CAMARA',
      plate: 'RC-4521-AB',
      startsAt: '2027-01-15T00:00:00Z',
      endsOn: '2028-01-14',
      totalPremium: '162000',
      currency: 'GNF',
      attestation: { number: 'ATT-2027-000001', status: 'VALID' },
      _links: { self: { href: `/api/v1/portal/policies/${ID}` } },
    },
  ],
  nextCursor: null,
  _links: { self: { href: '/api/v1/portal/policies' } },
};

const DETAIL: PortalPolicyDetail = {
  id: ID,
  number: 'POL-2027-000001',
  product: 'Auto Particulier Guinée',
  plan: 'TIERS',
  status: 'IN_FORCE',
  holder: 'Fatoumata CAMARA',
  plate: 'RC-4521-AB',
  startsAt: '2027-01-15T00:00:00Z',
  term: 1,
  termStartsOn: '2027-01-15',
  endsOn: '2028-01-14',
  totalPremium: '162000',
  currency: 'GNF',
  attestation: { number: 'ATT-2027-000001', status: 'VALID', verificationUrl: VERIFY },
  documents: [
    {
      id: DOCUMENT,
      kind: 'POLICY_SCHEDULE',
      title: 'Conditions particulières',
      mediaType: 'application/pdf',
      size: 48211,
      href: `/api/v1/portal/policies/${ID}/documents/${DOCUMENT}`,
    },
  ],
  invoices: [
    {
      number: 'QUI-2027-000001',
      kind: 'PREMIUM',
      instalment: 1,
      instalments: 1,
      dueDate: '2027-01-15',
      status: 'PAID',
      overdue: false,
      total: '162000',
      currency: 'GNF',
      paidAt: '2027-01-11T09:58:00Z',
    },
  ],
  payments: [{ reference: 'PAI-2027-000001', method: 'CASH', amount: '162000', currency: 'GNF', confirmedAt: '2027-01-11T09:58:00Z' }],
};

function text(element: HTMLElement): string {
  return (element.textContent ?? '').replace(/\s+/g, ' ');
}

describe('contrats du client', () => {
  beforeEach(() => {
    URL.createObjectURL = vi.fn(() => 'blob:document');
    URL.revokeObjectURL = vi.fn();
  });

  it('la_liste_montre_les_contrats_du_client', async () => {
    signedIn();
    const authorizations: (string | null)[] = [];
    server.use(
      brandHandler,
      http.get(`${PORTAL}/policies`, ({ request }) => {
        authorizations.push(request.headers.get('Authorization'));
        return HttpResponse.json(PAGE);
      }),
    );

    renderAt(`/${TENANT}/contrats`);

    const link = await screen.findByRole('link', { name: /POL-2027-000001/ });
    expect(link).toHaveAttribute('href', `/${TENANT}/contrats/${ID}`);
    const item = link.closest('li') as HTMLElement;
    expect(text(item)).toContain('Auto Particulier Guinée');
    expect(text(item)).toContain('RC-4521-AB');
    expect(text(item)).toContain('En vigueur');
    expect(text(item)).toContain('15 janv. 2027');
    expect(text(item)).toContain('14 janv. 2028');
    expect(text(item)).toContain('Attestation ATT-2027-000001 : valide');
    expect(authorizations).toEqual(['Bearer jeton-portail']);
  });

  it('un_contrat_resilie_ou_suspendu_le_dit', async () => {
    signedIn();
    const first = PAGE.items[0]!;
    server.use(
      brandHandler,
      http.get(`${PORTAL}/policies`, () =>
        HttpResponse.json({
          ...PAGE,
          items: [
            { ...first, status: 'CANCELLED' },
            { ...first, id: DOCUMENT, number: 'POL-2027-000002', status: 'SUSPENDED' },
          ],
        }),
      ),
    );

    renderAt(`/${TENANT}/contrats`);

    const cancelled = (await screen.findByRole('link', { name: /POL-2027-000001/ })).closest('li') as HTMLElement;
    const suspended = screen.getByRole('link', { name: /POL-2027-000002/ }).closest('li') as HTMLElement;
    expect(text(cancelled)).toContain('Résilié');
    expect(text(suspended)).toContain('Suspendu');
  });

  it('le_contrat_annule_se_lit_annule', async () => {
    signedIn();
    const first = PAGE.items[0]!;
    const voided = { status: 'VOID' as const, attestation: { number: 'ATT-2027-000001', status: 'REVOKED' as const } };
    server.use(
      brandHandler,
      http.get(`${PORTAL}/policies`, () => HttpResponse.json({ ...PAGE, items: [{ ...first, ...voided }] })),
      http.get(`${PORTAL}/policies/${ID}`, () =>
        HttpResponse.json({
          ...DETAIL,
          ...voided,
          attestation: { ...voided.attestation, verificationUrl: VERIFY },
          documents: [
            ...DETAIL.documents,
            {
              id: '0194e5f6-0000-7000-8000-0000000000c2',
              kind: 'ENDORSEMENT',
              title: 'Avenant',
              mediaType: 'application/pdf',
              size: 18000,
              href: `/api/v1/portal/policies/${ID}/documents/0194e5f6-0000-7000-8000-0000000000c2`,
            },
          ],
        }),
      ),
    );

    renderAt(`/${TENANT}/contrats`);
    const item = (await screen.findByRole('link', { name: /POL-2027-000001/ })).closest('li') as HTMLElement;
    expect(text(item)).toContain('Annulé');
    await userEvent.click(within(item).getByRole('link', { name: /POL-2027-000001/ }));

    expect(await screen.findByRole('heading', { name: 'Contrat POL-2027-000001', level: 1 })).toBeVisible();
    expect(text(document.body)).toContain('Annulé');
    expect(text(screen.getByRole('region', { name: 'Attestation d’assurance' }))).toContain('Annulée');
    expect(screen.getByRole('button', { name: /Avenant/ })).toBeTruthy();
  });

  it('sans_contrat_la_page_le_dit', async () => {
    signedIn();
    server.use(brandHandler, http.get(`${PORTAL}/policies`, () => HttpResponse.json({ ...PAGE, items: [] })));

    renderAt(`/${TENANT}/contrats`);

    expect(
      await screen.findByText('Aucun contrat à votre nom pour ce numéro. Si c’est une erreur, contactez votre assureur.'),
    ).toBeVisible();
  });

  it('le_detail_montre_l_attestation_et_son_lien', async () => {
    signedIn();
    server.use(brandHandler, http.get(`${PORTAL}/policies/${ID}`, () => HttpResponse.json(DETAIL)));

    renderAt(`/${TENANT}/contrats/${ID}`);

    expect(await screen.findByRole('heading', { name: 'Contrat POL-2027-000001', level: 1 })).toBeVisible();
    const attestation = screen.getByRole('region', { name: 'Attestation d’assurance' });
    expect(text(attestation)).toContain('ATT-2027-000001');
    expect(text(attestation)).toContain('Valide');
    const verify = within(attestation).getByRole('link', { name: 'Vérifier l’attestation' });
    expect(verify).toHaveAttribute('href', VERIFY);
    expect(verify).toHaveAttribute('target', '_blank');
    expect(verify.getAttribute('rel')).toContain('noopener');
    expect(screen.getByRole('link', { name: 'Mes contrats' })).toHaveAttribute('href', `/${TENANT}/contrats`);
  });

  it('un_contrat_introuvable_le_dit', async () => {
    signedIn();
    server.use(brandHandler, http.get(`${PORTAL}/policies/${ID}`, () => problem(404, 'RESOURCE_NOT_FOUND')));

    renderAt(`/${TENANT}/contrats/${ID}`);

    expect(await screen.findByText('Ce contrat est introuvable dans votre espace.')).toBeVisible();
  });

  it('un_document_se_telecharge', async () => {
    signedIn();
    const downloads: (string | null)[] = [];
    const click = vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(() => {});
    server.use(
      brandHandler,
      http.get(`${PORTAL}/policies/${ID}`, () => HttpResponse.json(DETAIL)),
      http.get(`${PORTAL}/policies/${ID}/documents/${DOCUMENT}`, ({ request }) => {
        downloads.push(request.headers.get('Authorization'));
        return new HttpResponse(new Uint8Array([37, 80, 68, 70]), { headers: { 'Content-Type': 'application/pdf' } });
      }),
    );
    renderAt(`/${TENANT}/contrats/${ID}`);

    await userEvent.click(await screen.findByRole('button', { name: 'Télécharger : Conditions particulières' }));

    await waitFor(() => expect(click).toHaveBeenCalledTimes(1));
    expect(downloads).toEqual(['Bearer jeton-portail']);
    expect(URL.createObjectURL).toHaveBeenCalledTimes(1);
    const anchor = click.mock.contexts[0] as HTMLAnchorElement;
    expect(anchor.download).toBe('POL-2027-000001-conditions-particulieres.pdf');
  });

  it('les_quittances_et_les_paiements_sont_listes', async () => {
    signedIn();
    server.use(brandHandler, http.get(`${PORTAL}/policies/${ID}`, () => HttpResponse.json(DETAIL)));

    renderAt(`/${TENANT}/contrats/${ID}`);

    const invoices = await screen.findByRole('table', { name: 'Quittances' });
    expect(text(invoices)).toContain('QUI-2027-000001');
    expect(text(invoices)).toContain('Payée');
    expect(text(invoices)).toMatch(/162\s000/);
    const payments = screen.getByRole('table', { name: 'Paiements' });
    expect(text(payments)).toContain('PAI-2027-000001');
    expect(text(payments)).toContain('Espèces');
    expect(text(payments)).toContain('11 janv. 2027');
  });

  it('les_echeances_d_un_contrat_trimestriel_disent_quoi_payer_et_quand', async () => {
    signedIn();
    const instalment = (n: number, extra: Record<string, unknown> = {}) => ({
      number: `QUI-2027-00000${n}`,
      kind: 'PREMIUM',
      instalment: n,
      instalments: 4,
      dueDate: ['2027-01-15', '2027-04-15', '2027-07-15', '2027-10-15'][n - 1],
      status: 'ISSUED',
      overdue: false,
      total: '40500',
      currency: 'GNF',
      ...extra,
    });
    const quarterly = {
      ...DETAIL,
      invoices: [
        instalment(1, { status: 'PAID', paidAt: '2027-01-11T09:58:00Z' }),
        instalment(2),
        instalment(3, { overdue: true }),
        instalment(4, { status: 'CANCELLED' }),
        { number: 'QUI-2027-000005', kind: 'REFUND', dueDate: '2027-01-18', status: 'ISSUED', overdue: false, total: '19600', currency: 'GNF' },
      ],
    };
    server.use(brandHandler, http.get(`${PORTAL}/policies/${ID}`, () => HttpResponse.json(quarterly)));

    renderAt(`/${TENANT}/contrats/${ID}`);

    const invoices = await screen.findByRole('table', { name: 'Quittances' });
    const row = (number: string) => text(within(invoices).getByText(number).closest('tr') as HTMLElement);
    expect(row('QUI-2027-000001')).toContain('Échéance 1/4');
    expect(row('QUI-2027-000001')).toContain('Payée');
    expect(row('QUI-2027-000002')).toContain('Échéance 2/4 à payer avant le 15 avr. 2027');
    expect(row('QUI-2027-000003')).toContain('Échéance 3/4');
    expect(row('QUI-2027-000003')).toContain('En retard');
    expect(row('QUI-2027-000004')).toContain('Annulée');
    expect(row('QUI-2027-000005')).toContain('Remboursement');
    expect(row('QUI-2027-000005')).toContain('À rembourser');
    expect(row('QUI-2027-000005')).toMatch(/19\s600/);
  });

  it('la_prime_complementaire_d_un_avenant_dit_quoi_payer', async () => {
    signedIn();
    const endorsed = {
      ...DETAIL,
      invoices: [
        ...DETAIL.invoices,
        {
          number: 'QUI-2027-000002',
          kind: 'PREMIUM',
          endorsement: 2,
          dueDate: '2027-04-15',
          status: 'ISSUED',
          overdue: false,
          total: '20500',
          currency: 'GNF',
        },
        { number: 'QUI-2027-000003', kind: 'REFUND', endorsement: 3, status: 'ISSUED', overdue: false, total: '8000', currency: 'GNF' },
      ],
    };
    server.use(brandHandler, http.get(`${PORTAL}/policies/${ID}`, () => HttpResponse.json(endorsed)));

    renderAt(`/${TENANT}/contrats/${ID}`);

    const invoices = await screen.findByRole('table', { name: 'Quittances' });
    const row = (number: string) => text(within(invoices).getByText(number).closest('tr') as HTMLElement);
    expect(row('QUI-2027-000002')).toContain('Prime complémentaire — avenant n°2, à payer avant le 15 avr. 2027');
    expect(row('QUI-2027-000002')).toMatch(/20\s500/);
    expect(row('QUI-2027-000003')).toContain('Ristourne — avenant n°3');
    expect(row('QUI-2027-000003')).toContain('À rembourser');
  });

  it('une_echeance_de_renouvellement_dit_quoi_payer', async () => {
    signedIn();
    const proposed = {
      ...DETAIL,
      invoices: [
        ...DETAIL.invoices,
        {
          number: 'QUI-2027-000007',
          kind: 'PREMIUM',
          term: 2,
          instalment: 1,
          instalments: 1,
          dueDate: '2028-01-15',
          status: 'ISSUED',
          overdue: false,
          total: '145800',
          currency: 'GNF',
        },
        {
          number: 'QUI-2027-000008',
          kind: 'PREMIUM',
          term: 2,
          instalment: 1,
          instalments: 4,
          dueDate: '2028-01-15',
          status: 'CANCELLED',
          overdue: false,
          total: '40500',
          currency: 'GNF',
        },
      ],
    };
    server.use(brandHandler, http.get(`${PORTAL}/policies/${ID}`, () => HttpResponse.json(proposed)));

    renderAt(`/${TENANT}/contrats/${ID}`);

    const invoices = await screen.findByRole('table', { name: 'Quittances' });
    const row = (number: string) => text(within(invoices).getByText(number).closest('tr') as HTMLElement);
    expect(row('QUI-2027-000007')).toContain('Renouvellement — prime à payer avant le 15 janv. 2028');
    expect(row('QUI-2027-000007')).toMatch(/145\s800/);
    expect(row('QUI-2027-000008')).toContain('Renouvellement — échéance 1/4');
    expect(row('QUI-2027-000001')).toContain('Prime du contrat');
    cleanup();

    // Une fois renouvelé, la période est celle du terme en cours, et le client voit depuis quand il est assuré.
    server.use(
      http.get(`${PORTAL}/policies/${ID}`, () =>
        HttpResponse.json({ ...DETAIL, term: 2, termStartsOn: '2028-01-15', endsOn: '2029-01-14' }),
      ),
    );
    renderAt(`/${TENANT}/contrats/${ID}`);
    const contract = await screen.findByRole('region', { name: 'Contrat' });
    expect(text(contract)).toContain('Du 15 janv. 2028 au 14 janv. 2029');
    expect(text(contract)).toContain('Assuré depuis le 15 janv. 2027');
  });

  it('une_mise_en_demeure_dit_la_date_de_suspension', async () => {
    signedIn();
    const overdue = (n: number, extra: Record<string, unknown> = {}) => ({
      number: `QUI-2027-00000${n}`,
      kind: 'PREMIUM',
      instalment: n,
      instalments: 4,
      dueDate: ['2027-01-15', '2027-04-15', '2027-07-15'][n - 1],
      status: 'ISSUED',
      overdue: true,
      total: '40500',
      currency: 'GNF',
      ...extra,
    });
    const dunned = {
      ...DETAIL,
      invoices: [overdue(2, { formalNoticeOn: '2027-04-25', suspensionOn: '2027-05-25' }), overdue(3)],
    };
    server.use(brandHandler, http.get(`${PORTAL}/policies/${ID}`, () => HttpResponse.json(dunned)));

    renderAt(`/${TENANT}/contrats/${ID}`);

    const invoices = await screen.findByRole('table', { name: 'Quittances' });
    const row = (number: string) => text(within(invoices).getByText(number).closest('tr') as HTMLElement);
    expect(row('QUI-2027-000002')).toContain('Mise en demeure : votre garantie sera suspendue le 25 mai 2027 sans paiement');
    expect(row('QUI-2027-000003')).not.toContain('Mise en demeure');
    cleanup();

    // Une fois la garantie suspendue, le client lit depuis quand et comment la rétablir.
    server.use(
      http.get(`${PORTAL}/policies/${ID}`, () => HttpResponse.json({ ...dunned, status: 'SUSPENDED' })),
    );
    vi.useFakeTimers({ toFake: ['Date'] });
    try {
      vi.setSystemTime(new Date('2027-05-26T09:00:00Z'));
      signedIn();
      renderAt(`/${TENANT}/contrats/${ID}`);
      const suspended = await screen.findByRole('table', { name: 'Quittances' });
      expect(text(within(suspended).getByText('QUI-2027-000002').closest('tr') as HTMLElement)).toContain(
        'Garantie suspendue le 25 mai 2027 faute de paiement : réglez cette échéance pour la rétablir',
      );
      cleanup();

      // Suspendu pour une autre cause avant la date prévue : la suspension faute de paiement reste à venir.
      vi.setSystemTime(new Date('2027-05-01T09:00:00Z'));
      signedIn();
      renderAt(`/${TENANT}/contrats/${ID}`);
      const before = await screen.findByRole('table', { name: 'Quittances' });
      expect(text(within(before).getByText('QUI-2027-000002').closest('tr') as HTMLElement)).toContain(
        'Mise en demeure : votre garantie sera suspendue le 25 mai 2027 sans paiement',
      );
    } finally {
      vi.useRealTimers();
    }
  });

  it('la_session_expiree_revient_a_la_connexion', async () => {
    signedIn();
    server.use(brandHandler, http.get(`${PORTAL}/policies`, () => problem(401, 'AUTHENTICATION_REQUIRED')));

    renderAt(`/${TENANT}/contrats`);

    expect(await screen.findByLabelText('Numéro de téléphone')).toBeVisible();
    expect(window.location.pathname).toBe(`/${TENANT}/connexion`);
    expect(storedSession()).toBeNull();
  });

  it('oublier_l_appareil_le_revoque_et_garde_la_session', async () => {
    signedIn();
    trustedDevice('appareil-123');
    const bodies: unknown[] = [];
    server.use(
      brandHandler,
      http.get(`${PORTAL}/policies`, () => HttpResponse.json(PAGE)),
      http.post(`${PORTAL}/sign-out`, async ({ request }) => {
        bodies.push(await request.json());
        return new HttpResponse(null, { status: 204 });
      }),
    );
    renderAt(`/${TENANT}/contrats`);

    await userEvent.click(await screen.findByRole('button', { name: 'Oublier cet appareil' }));

    expect(await screen.findByText('Cet appareil ne vous reconnaîtra plus : la prochaine fois, connectez-vous avec un code.')).toBeVisible();
    expect(bodies).toEqual([{ deviceToken: 'appareil-123' }]);
    expect(storedDevice()).toBeNull();
    expect(storedSession()).not.toBeNull();
    expect(screen.queryByRole('button', { name: 'Oublier cet appareil' })).not.toBeInTheDocument();
    expect(screen.getByRole('link', { name: /POL-2027-000001/ })).toBeVisible();
  });

  it('sans_appareil_de_confiance_rien_a_oublier', async () => {
    signedIn();
    server.use(brandHandler, http.get(`${PORTAL}/policies`, () => HttpResponse.json(PAGE)));

    renderAt(`/${TENANT}/contrats`);

    await screen.findByRole('link', { name: /POL-2027-000001/ });
    expect(screen.queryByRole('button', { name: 'Oublier cet appareil' })).not.toBeInTheDocument();
  });
});
