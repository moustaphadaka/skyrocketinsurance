import type { Policy, PolicyRenewal, PolicyRenewalSimulation, ProductOffer } from '@skyrocket/api-client';
import { cleanup, screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';
import { setupServer } from 'msw/node';
import { afterAll, afterEach, beforeAll, describe, expect, it } from 'vitest';
import { API, renderSubscription } from '../clients/test-support';
import { ANSWERS, QUESTIONNAIRE_OFFER, text } from '../quotes/fixtures';
import {
  attestation,
  NEW_BUSINESS,
  policy,
  POLICY_ID,
  RENEWAL,
  RENEWAL_INVOICE,
  RENEWAL_SIMULATION,
  renewalCandidate,
  renewalPage,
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

const POLICY = `${API}/api/v1/policies/${POLICY_ID}`;

/** Offre à questionnaire avec ses conditions de vente : la remise commerciale, non contractuelle. */
const RENEWAL_OFFER: ProductOffer = (() => {
  const questionnaire = QUESTIONNAIRE_OFFER.questionnaire!;
  return {
    ...QUESTIONNAIRE_OFFER,
    questionnaire: {
      steps: [...questionnaire.steps, { code: 'CONDITIONS', title: 'Conditions de vente', purpose: 'SALE' }],
      questions: [
        ...questionnaire.questions,
        {
          code: 'remise',
          step: 'CONDITIONS',
          type: 'NUMBER',
          label: 'Remise commerciale (%)',
          required: false,
          contractual: false,
          minimum: '-10',
          maximum: '0',
        },
      ],
    },
  };
})();

/** Contrat annuel en vigueur, au terme 1, déclaré par le questionnaire avec une remise de 5 %. */
function annual(extra: Partial<Policy> = {}): Policy {
  return policy({
    term: 1,
    termStartsOn: '2027-01-15',
    endsOn: '2028-01-14',
    termMonths: 12,
    answers: { ...ANSWERS, remise: -5 },
    version: 1,
    _templates: templates('preparePolicyRenewal', 'declinePolicyRenewal'),
    ...extra,
  });
}

/** Le même contrat une fois le renouvellement proposé : proposition ouverte, échéance du terme 2 émise. */
function proposed(): Policy {
  const base = annual();
  return {
    ...base,
    version: 2,
    renewal: {
      id: RENEWAL.id,
      term: 2,
      state: 'PROPOSED',
      mode: 'TACIT',
      startsOn: '2028-01-15',
      endsOn: '2029-01-14',
      total: RENEWAL.total,
    },
    invoices: [...base.invoices, RENEWAL_INVOICE],
    _templates: templates('preparePolicyRenewal', 'declinePolicyRenewal'),
  };
}

interface Calls {
  simulations: unknown[];
  prepares: { ifMatch: string | null; body: unknown }[];
  declines: { ifMatch: string | null; body: unknown }[];
}

/** Sert le contrat (relu à chaque appel), son offre, son attestation, son historique et les actes de renouvellement. */
function serve(read: () => Policy, after: () => Policy = read, simulation: PolicyRenewalSimulation = RENEWAL_SIMULATION): Calls {
  const calls: Calls = { simulations: [], prepares: [], declines: [] };
  let current = read;
  server.use(
    http.get(`${API}/api/v1/catalog/products/AUTO-PART-GN/versions/0.1/offer`, () => HttpResponse.json(RENEWAL_OFFER)),
    http.get(POLICY, () => {
      const value = current();
      return HttpResponse.json(value, { headers: { ETag: `"${value.version}"` } });
    }),
    http.get(`${POLICY}/attestation`, () => HttpResponse.json(attestation(), { headers: { ETag: '"0"' } })),
    http.get(`${POLICY}/commissions`, () => HttpResponse.json(policyCommissions())),
    http.get(`${POLICY}/transactions`, () => HttpResponse.json(transactions(NEW_BUSINESS))),
    http.post(`${POLICY}/renewal-simulations`, async ({ request }) => {
      calls.simulations.push(await request.json());
      return HttpResponse.json(simulation);
    }),
    http.post(`${POLICY}/renewals`, async ({ request }) => {
      calls.prepares.push({ ifMatch: request.headers.get('If-Match'), body: await request.json() });
      current = after;
      return HttpResponse.json(RENEWAL satisfies PolicyRenewal, { headers: { ETag: '"2"' } });
    }),
    http.post(`${POLICY}/non-renewal`, async ({ request }) => {
      calls.declines.push({ ifMatch: request.headers.get('If-Match'), body: await request.json() });
      current = after;
      const value = after();
      return HttpResponse.json(value, { headers: { ETag: `"${value.version}"` } });
    }),
  );
  return calls;
}

/** Section Renouvellement de la page du contrat. */
async function renewalSection(): Promise<HTMLElement> {
  return screen.findByRole('region', { name: 'Renouvellement' });
}

/** Valeur d'un fait (dt/dd) d'une région, par son libellé. */
function fact(region: HTMLElement, label: string): string {
  const term = within(region).getByText(label, { selector: 'dt' });
  return text(term.nextElementSibling as HTMLElement);
}

describe('renouvellement du contrat', () => {
  it('la_section_annonce_l_ouverture_de_la_fenetre', async () => {
    serve(() => annual({ _templates: templates('declinePolicyRenewal') }));
    renderSubscription(`/souscription/contrats/${POLICY_ID}`);

    let section = await renewalSection();
    expect(text(section)).toContain('La proposition de renouvellement s’ouvrira avant l’échéance du 14 janvier 2028.');
    expect(within(section).queryByRole('button', { name: 'Préparer le renouvellement' })).toBeNull();
    expect(within(section).getByRole('button', { name: 'Ne pas renouveler' })).toBeTruthy();
    cleanup();
    server.resetHandlers();

    serve(() => annual());
    renderSubscription(`/souscription/contrats/${POLICY_ID}`);
    section = await renewalSection();
    expect(text(section)).toContain('Le renouvellement est ouvert : le contrat arrive à échéance le 14 janvier 2028.');
    expect(within(section).getByRole('button', { name: 'Préparer le renouvellement' })).toBeTruthy();
  });

  it('preparer_montre_la_periode_la_prime_et_l_echeance', async () => {
    const calls = serve(() => annual(), proposed);
    renderSubscription(`/souscription/contrats/${POLICY_ID}`);

    const section = await renewalSection();
    await userEvent.click(within(section).getByRole('button', { name: 'Préparer le renouvellement' }));
    expect(within(section).queryByRole('button', { name: 'Proposer le renouvellement' })).toBeNull();
    await within(section).findByLabelText('Remise commerciale (%) (facultatif)');
    await userEvent.click(within(section).getByRole('button', { name: 'Simuler le renouvellement' }));

    const simulated = await within(section).findByRole('region', { name: 'Renouvellement simulé' });
    expect(fact(simulated, 'Terme proposé')).toBe('Terme 2');
    expect(fact(simulated, 'Période')).toBe('du 15 janvier 2028 au 14 janvier 2029');
    expect(fact(simulated, 'Mode')).toBe('Tacite reconduction : renouvelé à l’échéance même impayé');
    expect(fact(simulated, 'Version')).toBe('0.1');
    expect(fact(simulated, 'Prime TTC du terme actuel')).toBe('162 000 FG');
    expect(fact(simulated, 'Prime TTC du terme proposé')).toBe('145 800 FG');
    expect(calls.simulations).toEqual([{}]);

    await userEvent.click(within(section).getByRole('button', { name: 'Proposer le renouvellement' }));
    expect(await screen.findByText('Proposition de renouvellement émise : le paiement de la première échéance du terme 2 renouvelle le contrat.')).toBeTruthy();
    expect(calls.prepares).toEqual([{ ifMatch: '"1"', body: {} }]);
    const refreshed = await renewalSection();
    expect(await within(refreshed).findByText('Proposée', { selector: 'dd' })).toBeTruthy();
    expect(fact(refreshed, 'Période proposée')).toBe('du 15 janvier 2028 au 14 janvier 2029');
    expect(fact(refreshed, 'Prime TTC du terme')).toBe('145 800 FG');
    const invoices = screen.getByRole('table', { name: 'Quittances' });
    const row = within(invoices).getByRole('row', { name: /QUI-2027-000007/ });
    expect(text(row)).toContain('Renouvellement — échéance 1 sur 1');
    expect(text(row)).toContain('15 janvier 2028');
  });

  it('la_remise_se_revoit_mais_pas_l_usage', async () => {
    const calls = serve(() => annual());
    renderSubscription(`/souscription/contrats/${POLICY_ID}`);

    const section = await renewalSection();
    await userEvent.click(within(section).getByRole('button', { name: 'Préparer le renouvellement' }));
    const discount = (await within(section).findByLabelText('Remise commerciale (%) (facultatif)')) as HTMLInputElement;
    // Seules les conditions de vente se revoient : ni le besoin (usage) ni le risque (puissance).
    expect(within(section).queryByLabelText(/^Usage du véhicule/)).toBeNull();
    expect(within(section).queryByLabelText(/^Puissance fiscale/)).toBeNull();
    expect(discount.value).toBe('-5');
    await userEvent.clear(discount);
    await userEvent.type(discount, '-10');
    await userEvent.click(within(section).getByRole('button', { name: 'Simuler le renouvellement' }));

    const simulated = await within(section).findByRole('region', { name: 'Renouvellement simulé' });
    const changes = within(simulated).getByRole('table', { name: 'Conditions revues' });
    expect(text(within(changes).getAllByRole('row')[1]!)).toBe('Remise commerciale (%)-5-10');
    expect(calls.simulations).toEqual([{ answers: { remise: -10 } }]);
  });

  it('ne_pas_renouveler_demande_un_motif', async () => {
    const declined = () => ({ ...annual(), version: 2, _templates: {} });
    const calls = serve(() => annual(), declined);
    renderSubscription(`/souscription/contrats/${POLICY_ID}`);

    const section = await renewalSection();
    await userEvent.click(within(section).getByRole('button', { name: 'Ne pas renouveler' }));
    expect(text(section)).toContain('La décision de l’assureur demande le pouvoir de résilier de votre délégation.');
    await userEvent.click(within(section).getByRole('button', { name: 'Confirmer le non-renouvellement' }));
    expect(within(section).getByText('Choisissez le motif.')).toBeTruthy();
    expect(calls.declines).toEqual([]);

    await userEvent.selectOptions(within(section).getByLabelText('Motif'), 'Demande de l’assuré');
    await userEvent.type(within(section).getByLabelText('Note (facultative)'), 'Vend le véhicule');
    await userEvent.click(within(section).getByRole('button', { name: 'Confirmer le non-renouvellement' }));
    expect(await screen.findByText('Non-renouvellement enregistré : le contrat prendra fin à son échéance.')).toBeTruthy();
    expect(calls.declines).toEqual([{ ifMatch: '"1"', body: { reason: 'INSURED_REQUEST', note: 'Vend le véhicule' } }]);
  });
});

describe('portefeuille à renouveler', () => {
  it('le_portefeuille_trie_par_jours_restants', async () => {
    const requests: string[] = [];
    const brief = { ...proposed().renewal! };
    server.use(
      http.get(`${API}/api/v1/renewals`, ({ request }) => {
        const url = new URL(request.url);
        requests.push(url.search);
        return HttpResponse.json(
          url.searchParams.get('cursor') === 'suite'
            ? renewalPage([renewalCandidate(4, 29, '120000')])
            : renewalPage(
                [renewalCandidate(1, 1, '300000', brief), renewalCandidate(2, 5, '162000'), renewalCandidate(3, -1, '90000', brief)],
                'suite',
              ),
        );
      }),
    );
    renderSubscription('/souscription/renouvellements');

    expect(screen.getByRole('link', { name: 'À renouveler' })).toBeTruthy();
    const table = await screen.findByRole('table', { name: 'À renouveler' });
    const rows = within(table).getAllByRole('row').slice(1);
    expect(rows.map((row) => within(row).getByRole('rowheader').textContent)).toEqual([
      'POL-2027-000001',
      'POL-2027-000002',
      'POL-2027-000003',
    ]);
    expect(text(rows[0]!)).toContain('1 jour');
    expect(text(rows[0]!)).toContain('Proposée');
    expect(text(rows[1]!)).toContain('5 jours');
    expect(text(rows[1]!)).toContain('À proposer');
    expect(text(rows[2]!)).toContain('Échu depuis 1 jour');
    expect(within(rows[0]!).getByRole('link', { name: 'POL-2027-000001' }).getAttribute('href')).toBe(
      '/souscription/contrats/0194e5f6-0000-7000-8000-000000000101',
    );

    await userEvent.click(screen.getByRole('button', { name: 'Voir plus' }));
    expect(await within(table).findByText('POL-2027-000004')).toBeTruthy();
    expect(requests).toEqual(['?limit=50', '?cursor=suite&limit=50']);
  });

  it('le_courtier_n_a_pas_de_portefeuille_a_renouveler', async () => {
    server.use(http.get(`${API}/api/v1/parties`, () => HttpResponse.json({ items: [], nextCursor: null, _links: { self: { href: '/api/v1/parties' } } })));
    renderSubscription('/souscription/clients', ['BROKER']);
    expect(await screen.findByRole('link', { name: 'Clients' })).toBeTruthy();
    expect(screen.queryByRole('link', { name: 'À renouveler' })).toBeNull();
  });
});
