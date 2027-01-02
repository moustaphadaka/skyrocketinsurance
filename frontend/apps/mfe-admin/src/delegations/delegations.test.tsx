import type {
  CatalogProduct,
  Delegation,
  DelegationAgreement,
  DelegationPowers,
  DirectoryUser,
  Me,
  Organization,
  PermissionDecision,
} from '@skyrocket/api-client';
import { screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';
import { setupServer } from 'msw/node';
import { afterAll, afterEach, beforeAll, describe, expect, it } from 'vitest';
import { API, page, renderAdmin } from '../test-support';

const server = setupServer();
beforeAll(() => server.listen({ onUnhandledFrame: 'error' }));
afterEach(() => server.resetHandlers());
afterAll(() => server.close());

const PRODUCTS = [
  { code: 'AUTO-PART-GN', name: 'Automobile particuliers Guinée', lineOfBusiness: 'MOTOR', jurisdiction: 'GN' },
  { code: 'MRH-GN', name: 'Multirisque habitation Guinée', lineOfBusiness: 'PROPERTY', jurisdiction: 'GN' },
] as unknown as CatalogProduct[];

const USERS: DirectoryUser[] = [
  { username: 'adm', firstName: 'Aminata', lastName: 'Administration', enabled: true, roles: ['TENANT_ADMIN'] },
  { username: 'adm2', firstName: 'Alseny', lastName: 'Administration', enabled: true, roles: ['TENANT_ADMIN'] },
  { username: 'agent.matoto', firstName: 'Mariama', lastName: 'Camara', enabled: true, roles: ['UNDERWRITER'], organization: 'AG-MATOTO' },
];

const POWERS: DelegationPowers = {
  products: ['AUTO-PART-GN'],
  maxSumInsured: '400000000',
  maxDiscountPercent: '20',
  referralLevel: 1,
  canIssue: true,
  canCancel: false,
};

function delegation(id: string, status: Delegation['status'], extra: Partial<Delegation> = {}): Delegation {
  return {
    id,
    holderType: 'USER',
    holder: 'agent.matoto',
    validFrom: '2026-01-01',
    powers: POWERS,
    status,
    proposedBy: 'adm',
    proposedAt: '2025-12-20T10:00:00Z',
    _links: { self: { href: `/api/v1/delegations/${id}` } },
    ...extra,
  };
}

const APPROVED = delegation('0193f6d0-0000-7000-8000-0000000000a1', 'APPROVED', { decidedBy: 'adm2', decidedAt: '2025-12-21T09:00:00Z' });
const PENDING = delegation('0193f6d0-0000-7000-8000-0000000000a2', 'PENDING', {
  validFrom: '2027-01-01',
  proposedBy: 'adm2',
  powers: { ...POWERS, maxSumInsured: '600000000' },
});
const REJECTED = delegation('0193f6d0-0000-7000-8000-0000000000a3', 'REJECTED', {
  validFrom: '2026-06-01',
  decidedBy: 'adm2',
  reason: 'Plafond trop élevé pour une agence ouverte en juin.',
});

function delegationsApi({ me = 'adm', history = [PENDING, REJECTED, APPROVED] }: { me?: string; history?: Delegation[] } = {}) {
  const profile: Me = { username: me, roles: ['TENANT_ADMIN'] };
  return [
    http.get(`${API}/api/v1/me`, () => HttpResponse.json(profile)),
    http.get(`${API}/api/v1/users`, () => HttpResponse.json(page(USERS))),
    http.get(`${API}/api/v1/organizations`, () => HttpResponse.json(page([]))),
    http.get(`${API}/api/v1/delegation-agreements`, () => HttpResponse.json(page([]))),
    http.get(`${API}/api/v1/catalog/products`, () => HttpResponse.json(page(PRODUCTS))),
    http.get(`${API}/api/v1/delegations`, ({ request }) => {
      const query = new URL(request.url).searchParams;
      const mine = query.get('holderType') === 'USER' && query.get('holder') === 'agent.matoto';
      return HttpResponse.json(page(mine ? history : []));
    }),
  ];
}

const HOLDER = '/administration/delegations?type=USER&holder=agent.matoto';

function historyRow(status: string): HTMLElement {
  const table = screen.getByRole('table', { name: 'Historique' });
  return within(table).getAllByRole('row').find((row) => row.textContent?.includes(status))!;
}

describe('délégations', () => {
  it('la_delegation_en_vigueur_et_l_historique_s_affichent', async () => {
    server.use(...delegationsApi());
    renderAdmin(HOLDER);

    expect(await screen.findByRole('heading', { level: 1, name: 'Délégations' })).toBeInTheDocument();
    const effective = await screen.findByRole('region', { name: 'Délégation en vigueur' });
    expect(effective).toHaveTextContent('Automobile particuliers Guinée');
    expect(effective).toHaveTextContent(/Capital assuré maximal\s*400\s000\s000/);
    expect(effective).toHaveTextContent(/Remise maximale\s*20\s%/);
    expect(effective).toHaveTextContent(/Règlement de sinistre maximal\s*Sans limite/);
    expect(effective).toHaveTextContent(/Émettre\s*Oui/);
    expect(effective).toHaveTextContent(/Résilier\s*Non/);
    expect(effective).toHaveTextContent('Depuis le 01/01/2026');

    const rows = within(screen.getByRole('table', { name: 'Historique' })).getAllByRole('row').slice(1);
    expect(rows).toHaveLength(3);
    expect(historyRow('Approuvée')).toHaveTextContent('adm2');
    expect(historyRow('Rejetée')).toHaveTextContent('Plafond trop élevé');
    expect(historyRow('En attente')).toHaveTextContent('01/01/2027');
  });

  it('proposer_une_delegation_envoie_les_pouvoirs_sans_limite_pour_les_champs_vides', async () => {
    let sent: unknown;
    let key: string | null = null;
    server.use(
      ...delegationsApi(),
      http.post(`${API}/api/v1/delegations`, async ({ request }) => {
        sent = await request.json();
        key = request.headers.get('Idempotency-Key');
        return HttpResponse.json(delegation('0193f6d0-0000-7000-8000-0000000000a4', 'PENDING'), { status: 201 });
      }),
    );
    renderAdmin(HOLDER);
    await screen.findByRole('region', { name: 'Délégation en vigueur' });

    await userEvent.click(screen.getByRole('button', { name: 'Proposer une délégation' }));
    const form = screen.getByRole('form', { name: 'Proposer une délégation à agent.matoto' });
    const date = within(form).getByLabelText('Date d’effet');
    await userEvent.clear(date);
    await userEvent.type(date, '2027-02-01');
    await userEvent.click(within(form).getByRole('checkbox', { name: 'Automobile particuliers Guinée' }));
    await userEvent.type(within(form).getByRole('textbox', { name: 'Capital assuré maximal' }), '350000000');
    await userEvent.selectOptions(within(form).getByRole('combobox', { name: 'Niveau de renvoi' }), '2');
    await userEvent.click(within(form).getByRole('checkbox', { name: 'Émettre' }));
    expect(within(form).getByRole('textbox', { name: 'Remise maximale' })).toHaveAccessibleDescription('Vide : sans limite.');
    await userEvent.click(within(form).getByRole('button', { name: 'Proposer' }));

    expect(await screen.findByRole('status')).toHaveTextContent('Proposition enregistrée : elle attend un second administrateur.');
    expect(sent).toEqual({
      holderType: 'USER',
      holder: 'agent.matoto',
      validFrom: '2027-02-01',
      powers: { products: ['AUTO-PART-GN'], maxSumInsured: '350000000', referralLevel: 2, canIssue: true, canCancel: false },
    });
    expect(key).toBeTruthy();
  });

  it('l_auteur_d_une_proposition_ne_voit_pas_approuver', async () => {
    server.use(...delegationsApi({ me: 'adm2' }));
    renderAdmin(HOLDER);
    await screen.findByRole('table', { name: 'Historique' });

    const pending = historyRow('En attente');
    expect(await within(pending).findByText('En attente d’un second administrateur')).toBeInTheDocument();
    expect(within(pending).queryByRole('button', { name: /Approuver/ })).not.toBeInTheDocument();
    expect(within(pending).queryByRole('button', { name: /Rejeter/ })).not.toBeInTheDocument();
  });

  it('un_autre_administrateur_approuve', async () => {
    let approved = false;
    server.use(
      ...delegationsApi(),
      http.post(`${API}/api/v1/delegations/${PENDING.id}/approve`, () => {
        approved = true;
        return HttpResponse.json({ ...PENDING, status: 'APPROVED', decidedBy: 'adm' });
      }),
    );
    renderAdmin(HOLDER);
    await screen.findByRole('table', { name: 'Historique' });

    await userEvent.click(await within(historyRow('En attente')).findByRole('button', { name: 'Approuver la délégation du 01/01/2027' }));

    expect(await screen.findByRole('status')).toHaveTextContent('Délégation approuvée.');
    expect(approved).toBe(true);
  });

  it('le_proposant_approuve_sa_delegation_au_nom_d_un_autre_administrateur', async () => {
    const reason = 'Alseny en mission, accord donné par téléphone';
    const mine = {
      ...PENDING,
      _links: {
        self: { href: `/api/v1/delegations/${PENDING.id}` },
        approveOnBehalf: { href: `/api/v1/delegations/${PENDING.id}/approve` },
        rejectOnBehalf: { href: `/api/v1/delegations/${PENDING.id}/reject` },
      },
    } as Delegation;
    let history: Delegation[] = [mine, REJECTED, APPROVED];
    const sent: unknown[] = [];
    server.use(
      // Placée avant les autres, cette lecture de l'historique l'emporte sur celle de delegationsApi.
      http.get(`${API}/api/v1/delegations`, () => HttpResponse.json(page(history))),
      ...delegationsApi({ me: 'adm2' }),
      http.post(`${API}/api/v1/delegations/${PENDING.id}/approve`, async ({ request }) => {
        sent.push(await request.json());
        const decided: Delegation = { ...PENDING, status: 'APPROVED', decidedBy: 'adm2', onBehalfReason: reason };
        history = [decided, REJECTED, APPROVED];
        return HttpResponse.json(decided);
      }),
    );
    renderAdmin(HOLDER);
    await screen.findByRole('table', { name: 'Historique' });

    const pending = historyRow('En attente');
    expect(within(pending).queryByRole('button', { name: 'Approuver la délégation du 01/01/2027' })).not.toBeInTheDocument();
    await userEvent.click(
      await within(pending).findByRole('button', {
        name: 'Approuver au nom d’un autre administrateur la délégation du 01/01/2027',
      }),
    );
    const dialog = screen.getByRole('dialog', { name: 'Approuver la délégation au nom d’un autre administrateur' });
    expect(dialog).toHaveTextContent('Vous agissez au nom de : un autre administrateur');
    await userEvent.type(within(dialog).getByLabelText('Motif du recours'), reason);
    await userEvent.type(within(dialog).getByLabelText('Votre code de validation'), '482913');
    await userEvent.click(within(dialog).getByRole('button', { name: 'Valider au nom de' }));

    expect(await screen.findByRole('status')).toHaveTextContent('Délégation approuvée au nom d’un autre administrateur.');
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    expect(sent).toEqual([{ onBehalf: { reason, code: '482913' } }]);
    const approved = await screen.findByText(`approuvée au nom d’un autre administrateur — motif : ${reason}`);
    expect(approved.closest('tr')).toHaveTextContent('adm2');
  });

  it('rejeter_demande_un_motif', async () => {
    let sent: unknown;
    server.use(
      ...delegationsApi(),
      http.post(`${API}/api/v1/delegations/${PENDING.id}/reject`, async ({ request }) => {
        sent = await request.json();
        return HttpResponse.json({ ...PENDING, status: 'REJECTED', decidedBy: 'adm', reason: 'Trop élevé.' });
      }),
    );
    renderAdmin(HOLDER);
    await screen.findByRole('table', { name: 'Historique' });

    await userEvent.click(await within(historyRow('En attente')).findByRole('button', { name: 'Rejeter la délégation du 01/01/2027' }));
    const form = screen.getByRole('form', { name: 'Rejeter la délégation du 01/01/2027' });
    await userEvent.click(within(form).getByRole('button', { name: 'Confirmer le rejet' }));

    const reason = within(form).getByRole('textbox', { name: 'Motif du rejet' });
    expect(reason).toHaveAccessibleDescription('Indiquez le motif du rejet.');
    expect(sent).toBeUndefined();

    await userEvent.type(reason, 'Trop élevé.');
    await userEvent.click(within(form).getByRole('button', { name: 'Confirmer le rejet' }));

    expect(await screen.findByRole('status')).toHaveTextContent('Délégation rejetée.');
    expect(sent).toEqual({ reason: 'Trop élevé.' });
  });

  it('la_verification_affiche_la_decision_et_sa_raison', async () => {
    let query: URLSearchParams | undefined;
    const decision: PermissionDecision = {
      action: 'GRANT_DISCOUNT',
      allowed: false,
      source: 'AGREEMENT',
      limit: '15',
      reason: 'Remise de 18 % au-delà de votre délégation (15 %, convention CONV-PORTEUR-GN).',
      user: 'agent.matoto',
      product: 'AUTO-PART-GN',
      value: '18',
      date: '2026-12-23',
    };
    server.use(
      ...delegationsApi(),
      http.get(`${API}/api/v1/permissions/check`, ({ request }) => {
        query = new URL(request.url).searchParams;
        return HttpResponse.json(decision);
      }),
    );
    renderAdmin('/administration/delegations');

    const checker = await screen.findByRole('form', { name: 'Vérifier une délégation' });
    await userEvent.selectOptions(await within(checker).findByRole('combobox', { name: 'Utilisateur' }), 'agent.matoto');
    await userEvent.selectOptions(within(checker).getByRole('combobox', { name: 'Action' }), 'GRANT_DISCOUNT');
    await userEvent.selectOptions(await within(checker).findByRole('combobox', { name: 'Produit' }), 'AUTO-PART-GN');
    await userEvent.type(within(checker).getByRole('textbox', { name: 'Valeur' }), '18');
    await userEvent.click(within(checker).getByRole('button', { name: 'Vérifier' }));

    const result = await screen.findByRole('region', { name: 'Décision' });
    expect(result).toHaveTextContent('Refusé');
    expect(result).toHaveTextContent('Remise de 18 % au-delà de votre délégation (15 %, convention CONV-PORTEUR-GN).');
    expect(result).toHaveTextContent(/Limite\s*15\s%/);
    expect(result).toHaveTextContent(/Source\s*Convention de délégation/);
    expect(Object.fromEntries(query!)).toEqual({ action: 'GRANT_DISCOUNT', product: 'AUTO-PART-GN', value: '18', user: 'agent.matoto' });
  });
});

const ORGANIZATIONS: Organization[] = (
  [
    ['DIR-COM', 'Direction commerciale', 'DIRECTION'],
    ['AG-KALOUM', 'Agence générale de Kaloum', 'GENERAL_AGENT'],
  ] as const
).map(([code, name, kind]) => ({
  code,
  name,
  kind,
  legalEntity: 'DIST',
  status: 'ACTIVE',
  depth: 1,
  version: 1,
  _links: { self: { href: `/api/v1/organizations/${code}` } },
}));

function intermediaryApi(history: Delegation[] = []) {
  return [
    http.get(`${API}/api/v1/me`, () => HttpResponse.json({ username: 'adm', roles: ['TENANT_ADMIN'] } satisfies Me)),
    http.get(`${API}/api/v1/users`, () => HttpResponse.json(page(USERS))),
    http.get(`${API}/api/v1/organizations`, () => HttpResponse.json(page(ORGANIZATIONS))),
    http.get(`${API}/api/v1/delegation-agreements`, () => HttpResponse.json(page([]))),
    http.get(`${API}/api/v1/catalog/products`, () => HttpResponse.json(page(PRODUCTS))),
    http.get(`${API}/api/v1/delegations`, ({ request }) => {
      const query = new URL(request.url).searchParams;
      return HttpResponse.json(page(query.get('holder') === 'AG-KALOUM' ? history : []));
    }),
  ];
}

describe('règle de commission', () => {
  it('propose_une_regle_pour_une_organisation', async () => {
    let sent: unknown;
    server.use(
      ...intermediaryApi(),
      http.post(`${API}/api/v1/delegations`, async ({ request }) => {
        sent = await request.json();
        return HttpResponse.json(delegation('0193f6d0-0000-7000-8000-0000000000b1', 'PENDING'), { status: 201 });
      }),
    );
    renderAdmin('/administration/delegations?type=ORGANIZATION&holder=DIR-COM');
    await screen.findByRole('region', { name: 'Délégation en vigueur' });
    await userEvent.click(screen.getByRole('button', { name: 'Proposer une délégation' }));
    expect(screen.queryByRole('combobox', { name: 'Acquisition des commissions' })).not.toBeInTheDocument();
    await userEvent.click(screen.getByRole('button', { name: 'Annuler' }));

    await userEvent.selectOptions(screen.getByRole('combobox', { name: 'Titulaire' }), 'AG-KALOUM');
    await screen.findByRole('region', { name: 'Délégation en vigueur' });
    await userEvent.click(screen.getByRole('button', { name: 'Proposer une délégation' }));
    const form = screen.getByRole('form', { name: 'Proposer une délégation à AG-KALOUM' });
    const acquisition = within(form).getByRole('combobox', { name: 'Acquisition des commissions' });
    expect(acquisition).toHaveValue('');
    expect(within(acquisition).getAllByRole('option').map((option) => option.textContent)).toEqual([
      'Sans règle (à l’encaissement)',
      'À l’émission',
      'À l’encaissement',
    ]);
    await userEvent.selectOptions(acquisition, 'ISSUANCE');
    await userEvent.click(within(form).getByRole('checkbox', { name: 'Automobile particuliers Guinée' }));
    await userEvent.click(within(form).getByRole('button', { name: 'Proposer' }));

    expect(await screen.findByRole('status')).toHaveTextContent('Proposition enregistrée');
    expect(sent).toMatchObject({
      holderType: 'ORGANIZATION',
      holder: 'AG-KALOUM',
      commission: { acquisition: 'ISSUANCE' },
    });
  });

  it('une_proposition_sans_regle_n_envoie_pas_de_commission', async () => {
    let sent: Record<string, unknown> = {};
    server.use(
      ...intermediaryApi(),
      http.post(`${API}/api/v1/delegations`, async ({ request }) => {
        sent = (await request.json()) as Record<string, unknown>;
        return HttpResponse.json(delegation('0193f6d0-0000-7000-8000-0000000000b2', 'PENDING'), { status: 201 });
      }),
    );
    renderAdmin('/administration/delegations?type=ORGANIZATION&holder=AG-KALOUM');
    await screen.findByRole('region', { name: 'Délégation en vigueur' });
    await userEvent.click(screen.getByRole('button', { name: 'Proposer une délégation' }));
    await userEvent.click(screen.getByRole('button', { name: 'Proposer' }));

    expect(await screen.findByRole('status')).toHaveTextContent('Proposition enregistrée');
    expect(sent).not.toHaveProperty('commission');
  });

  it('affiche_la_regle_dans_le_tableau', async () => {
    server.use(
      ...intermediaryApi([
        delegation('0193f6d0-0000-7000-8000-0000000000b3', 'APPROVED', {
          holderType: 'ORGANIZATION',
          holder: 'AG-KALOUM',
          decidedBy: 'adm2',
          commission: { acquisition: 'ISSUANCE' },
        }),
      ]),
    );
    renderAdmin('/administration/delegations?type=ORGANIZATION&holder=AG-KALOUM');

    const effective = await screen.findByRole('region', { name: 'Délégation en vigueur' });
    expect(effective).toHaveTextContent(/Acquisition des commissions\s*À l’émission/);
  });
});

describe('convention', () => {
  it('la_convention_montre_ses_plafonds', async () => {
    const agreement: DelegationAgreement = {
      code: 'CONV-PORTEUR-GN',
      reference: 'CONV-2026-001',
      carrier: 'PORTEUR-GN',
      distributor: 'SKYROCKET-GN',
      signedOn: '2026-01-15',
      commissionPercent: '12.5',
      remittanceDays: 30,
      bordereauFrequency: 'MONTHLY',
      effective: delegation('0193f6d0-0000-7000-8000-0000000000b1', 'APPROVED', {
        holderType: 'AGREEMENT',
        holder: 'CONV-PORTEUR-GN',
        powers: { products: ['AUTO-PART-GN', 'MRH-GN'], maxSumInsured: '500000000', maxDiscountPercent: '15', referralLevel: 2, canIssue: true, canCancel: true },
        decidedBy: 'adm2',
      }),
      pending: [
        delegation('0193f6d0-0000-7000-8000-0000000000b2', 'PENDING', {
          holderType: 'AGREEMENT',
          holder: 'CONV-PORTEUR-GN',
          validFrom: '2027-01-01',
          proposedBy: 'adm2',
        }),
      ],
      _links: { self: { href: '/api/v1/delegation-agreements/CONV-PORTEUR-GN' } },
    };
    server.use(
      ...delegationsApi(),
      http.get(`${API}/api/v1/delegation-agreements/CONV-PORTEUR-GN`, () => HttpResponse.json(agreement)),
    );
    renderAdmin('/administration/convention/CONV-PORTEUR-GN');

    expect(await screen.findByRole('heading', { level: 1, name: 'Convention CONV-2026-001' })).toBeInTheDocument();
    const terms = screen.getByRole('region', { name: 'Conditions' });
    expect(terms).toHaveTextContent(/Porteur de risque\s*PORTEUR-GN/);
    expect(terms).toHaveTextContent(/Distributeur\s*SKYROCKET-GN/);
    expect(terms).toHaveTextContent(/Signée le\s*15\/01\/2026/);
    expect(terms).toHaveTextContent(/Commission\s*12,5\s%/);
    expect(terms).toHaveTextContent(/Reversement des primes\s*30 jours/);
    expect(terms).toHaveTextContent(/Bordereaux\s*Mensuels/);
    const ceilings = screen.getByRole('region', { name: 'Délégation en vigueur' });
    expect(ceilings).toHaveTextContent(/Capital assuré maximal\s*500\s000\s000/);
    expect(ceilings).toHaveTextContent(/Remise maximale\s*15\s%/);
    expect(ceilings).toHaveTextContent('Multirisque habitation Guinée');
    const pending = screen.getByRole('region', { name: 'Propositions en attente' });
    expect(await within(pending).findByRole('button', { name: 'Approuver la délégation du 01/01/2027' })).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Historique et nouvelle proposition' })).toHaveAttribute(
      'href',
      '/administration/delegations?type=AGREEMENT&holder=CONV-PORTEUR-GN',
    );
  });
});
