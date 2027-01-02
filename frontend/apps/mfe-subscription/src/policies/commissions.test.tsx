import { cleanup, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';
import { setupServer } from 'msw/node';
import { afterAll, afterEach, beforeAll, describe, expect, it, vi } from 'vitest';
import type { PolicyCommissions } from '@skyrocket/api-client';
import { API, renderSubscription } from '../clients/test-support';
import { OFFER, text } from '../quotes/fixtures';
import {
  attestation,
  commissionLine,
  commissionReversal,
  commissionStatement,
  KALOUM,
  NEW_BUSINESS,
  organization,
  organizationPage,
  pendingCommissionLine,
  policy,
  policyCommissions,
  POLICY_ID,
  transactions,
} from './policy-fixtures';

const server = setupServer();
beforeAll(() => server.listen({ onUnhandledFrame: 'error' }));
afterEach(() => {
  cleanup();
  server.resetHandlers();
  vi.restoreAllMocks();
});
afterAll(() => server.close());

const POLICY = `${API}/api/v1/policies/${POLICY_ID}`;
const STATEMENTS = `${API}/api/v1/commission-statements`;

/** Contrat, offre, attestation, historique et commissions servis ; renvoie le compteur des lectures des commissions. */
function servePolicy(commissions: PolicyCommissions) {
  const reads = { count: 0 };
  server.use(
    http.get(`${API}/api/v1/catalog/products/AUTO-PART-GN/versions/0.1/offer`, () => HttpResponse.json(OFFER)),
    http.get(POLICY, () => HttpResponse.json(policy(), { headers: { ETag: '"0"' } })),
    http.get(`${POLICY}/attestation`, () => HttpResponse.json(attestation(), { headers: { ETag: '"0"' } })),
    http.get(`${POLICY}/transactions`, () => HttpResponse.json(transactions(NEW_BUSINESS))),
    http.get(`${POLICY}/commissions`, () => {
      reads.count += 1;
      return HttpResponse.json(commissions);
    }),
  );
  return reads;
}

/** Bordereaux servis, par mois demandé (janvier 2027 par défaut) ; renvoie les requêtes reçues. */
function serveStatements(lines = [commissionLine(1), commissionReversal()]) {
  const searches: string[] = [];
  server.use(
    http.get(STATEMENTS, ({ request }) => {
      const url = new URL(request.url);
      searches.push(url.search);
      return HttpResponse.json(commissionStatement(lines, url.searchParams.get('period') ?? '2027-01'));
    }),
  );
  return searches;
}

/** Lignes d'un tableau, sans l'en-tête ni le pied. */
function bodyRows(table: HTMLElement): HTMLElement[] {
  const body = table.querySelector('tbody');
  return body ? within(body as HTMLElement).getAllByRole('row') : [];
}

describe('commissions du contrat', () => {
  it('affiche_les_lignes_du_contrat', async () => {
    servePolicy(policyCommissions([commissionLine(1), pendingCommissionLine(2)]));
    renderSubscription(`/souscription/contrats/${POLICY_ID}`);

    const table = await screen.findByRole('table', { name: 'Commissions' });
    const [acquired, pending] = bodyRows(table);
    expect(text(acquired!)).toContain('QUI-2027-000001');
    expect(text(acquired!)).toContain('Agence générale Kaloum');
    expect(text(acquired!)).toContain('Agent général');
    expect(text(acquired!)).toContain('33 750');
    expect(text(acquired!)).toContain('12 %');
    expect(text(acquired!)).toContain('4 050');
    expect(text(acquired!)).toContain('À l’encaissement');
    expect(text(acquired!)).toContain('Acquise le 11 janvier 2027');
    expect(text(pending!)).toContain('QUI-2027-000002');
    expect(text(pending!)).toContain('En attente d’encaissement');
  });

  it('masquee_sans_ligne', async () => {
    const reads = servePolicy(policyCommissions([]));
    renderSubscription(`/souscription/contrats/${POLICY_ID}`);

    await screen.findByRole('heading', { name: 'Contrat POL-2027-000001' });
    await waitFor(() => expect(reads.count).toBe(1));
    await screen.findByRole('heading', { name: 'Documents' });
    expect(screen.queryByRole('heading', { name: 'Commissions' })).toBeNull();
  });
});

describe('bordereau de commissions', () => {
  it('bordereau_du_mois_courant', async () => {
    const searches = serveStatements();
    renderSubscription('/souscription/commissions');

    expect(await screen.findByRole('heading', { name: 'Bordereau de commissions — janvier 2027' })).toBeTruthy();
    expect(searches).toEqual(['']);
    expect(text(document.body)).toContain('Agence générale Kaloum · Agent général');
    const table = screen.getByRole('table', { name: 'Bordereau de commissions — janvier 2027' });
    const [first] = bodyRows(table);
    expect(bodyRows(table)).toHaveLength(2);
    expect(text(first!)).toContain('11 janvier 2027');
    expect(within(first!).getByRole('link', { name: 'POL-2027-000001' }).getAttribute('href')).toBe(
      `/souscription/contrats/${POLICY_ID}`,
    );
    expect(text(first!)).toContain('QUI-2027-000001');
    expect(text(first!)).toContain('12 %');
    expect(text(first!)).toContain('4 050');
    const total = table.querySelector('tfoot') as HTMLElement;
    expect(text(total)).toContain('Total');
    expect(text(total)).toContain('1 066');
  });

  it('changer_de_mois_recharge_le_bordereau', async () => {
    const user = userEvent.setup();
    const searches = serveStatements();
    renderSubscription('/souscription/commissions');

    await screen.findByRole('heading', { name: 'Bordereau de commissions — janvier 2027' });
    await user.click(screen.getByRole('button', { name: 'Mois précédent' }));

    expect(await screen.findByRole('heading', { name: 'Bordereau de commissions — décembre 2026' })).toBeTruthy();
    await user.click(screen.getByRole('button', { name: 'Mois suivant' }));
    await screen.findByRole('heading', { name: 'Bordereau de commissions — janvier 2027' });
    expect(searches).toEqual(['', '?period=2026-12', '?period=2027-01']);
  });

  it('l_administrateur_choisit_l_organisation', async () => {
    const user = userEvent.setup();
    const searches = serveStatements();
    server.use(
      http.get(`${API}/api/v1/organizations`, () =>
        HttpResponse.json(
          organizationPage([
            organization('SIEGE', 'Siège Conakry', 'HEAD_OFFICE'),
            organization(KALOUM.code, KALOUM.name, 'GENERAL_AGENT'),
            organization('CO-1', 'Courtier Conakry', 'BROKER'),
          ]),
        ),
      ),
    );
    renderSubscription('/souscription/commissions', ['TENANT_ADMIN']);

    const select = await screen.findByRole('combobox', { name: 'Organisation intermédiaire' });
    await waitFor(() => expect(within(select).getAllByRole('option')).toHaveLength(3));
    expect(within(select).getAllByRole('option').map((option) => option.textContent)).toEqual([
      'Choisir…',
      'Agence générale Kaloum (AG-KALOUM)',
      'Courtier Conakry (CO-1)',
    ]);
    expect(screen.getByText('Choisissez l’organisation intermédiaire du bordereau.')).toBeTruthy();
    expect(searches).toEqual([]);

    await user.selectOptions(select, KALOUM.code);

    expect(await screen.findByRole('heading', { name: 'Bordereau de commissions — janvier 2027' })).toBeTruthy();
    expect(searches).toEqual(['?organization=AG-KALOUM']);
    await user.click(screen.getByRole('button', { name: 'Mois précédent' }));
    await screen.findByRole('heading', { name: 'Bordereau de commissions — décembre 2026' });
    expect(searches).toEqual(['?organization=AG-KALOUM', '?period=2026-12&organization=AG-KALOUM']);
  });

  it('une_reprise_s_affiche_en_negatif', async () => {
    serveStatements();
    renderSubscription('/souscription/commissions');

    const table = await screen.findByRole('table', { name: 'Bordereau de commissions — janvier 2027' });
    const reversal = bodyRows(table)[1]!;
    expect(text(reversal)).toContain('28 janvier 2027');
    expect(text(reversal)).toContain('QUI-2027-000005');
    expect(text(reversal)).toContain('-24 870');
    expect(text(reversal)).toContain('-2 984');
    expect(text(reversal)).toContain('Reprise');
  });

  it('bordereau_vide', async () => {
    serveStatements([]);
    renderSubscription('/souscription/commissions');

    expect(await screen.findByText('Aucune commission acquise ce mois-ci.')).toBeTruthy();
    expect(screen.queryByRole('table')).toBeNull();
  });

  it('imprimer_le_bordereau', async () => {
    const user = userEvent.setup();
    const print = vi.spyOn(window, 'print').mockImplementation(() => {});
    serveStatements();
    renderSubscription('/souscription/commissions');

    await screen.findByRole('heading', { name: 'Bordereau de commissions — janvier 2027' });
    await user.click(screen.getByRole('button', { name: 'Imprimer' }));

    expect(print).toHaveBeenCalledTimes(1);
  });
});

describe('navigation', () => {
  it('l_onglet_commissions_figure_dans_la_souscription', async () => {
    serveStatements();
    renderSubscription('/souscription/commissions', ['BROKER']);

    expect(screen.getByRole('link', { name: 'Commissions' }).getAttribute('href')).toBe('/souscription/commissions');
    await screen.findByRole('heading', { name: 'Bordereau de commissions — janvier 2027' });
    cleanup();

    renderSubscription('/souscription/inconnu', ['CASHIER']);
    expect(screen.queryByRole('link', { name: 'Commissions' })).toBeNull();
  });
});
