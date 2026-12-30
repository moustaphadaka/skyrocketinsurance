import { cleanup, screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';
import { setupServer } from 'msw/node';
import { afterAll, afterEach, beforeAll, describe, expect, it } from 'vitest';
import { API, renderSubscription } from '../clients/test-support';
import { text } from '../quotes/fixtures';
import { receivable, receivablePage } from './policy-fixtures';

const server = setupServer();
beforeAll(() => server.listen({ onUnhandledFrame: 'error' }));
afterEach(() => {
  cleanup();
  server.resetHandlers();
});
afterAll(() => server.close());

/** Lignes du tableau des impayés, sans l'en-tête. */
async function rows(): Promise<HTMLElement[]> {
  const table = await screen.findByRole('table', { name: 'Impayés' });
  return within(table).getAllByRole('row').slice(1);
}

describe('portefeuille des impayés', () => {
  it('la_page_trie_les_impayes_par_retard', async () => {
    server.use(
      http.get(`${API}/api/v1/receivables`, () =>
        HttpResponse.json(
          receivablePage([
            receivable(1, 45, 'SUSPENDED', { step: 'CANCELLATION', on: '2027-06-04' }),
            receivable(2, 20, 'FORMAL_NOTICE', { step: 'SUSPENSION', on: '2027-05-25' }),
            receivable(3, 5, 'OVERDUE', { step: 'FORMAL_NOTICE', on: '2027-04-25' }),
            receivable(4, 1, 'OVERDUE'),
          ]),
        ),
      ),
    );
    renderSubscription('/souscription/impayes');

    expect(screen.getByRole('link', { name: 'Impayés' }).getAttribute('href')).toBe('/souscription/impayes');
    const [suspended, notice, overdue, waiting] = await rows();
    expect([suspended, notice, overdue, waiting].map((row) => within(row!).getByRole('rowheader').textContent)).toEqual([
      'POL-2027-000101',
      'POL-2027-000102',
      'POL-2027-000103',
      'POL-2027-000104',
    ]);
    expect(within(notice!).getByRole('link', { name: 'POL-2027-000102' }).getAttribute('href')).toBe(
      '/souscription/contrats/0194e5f6-0000-7000-8000-000000000202',
    );
    expect(text(notice!)).toContain('Client 2');
    expect(text(notice!)).toContain('QUI-2027-000102 · échéance 2/4');
    expect(text(notice!)).toContain('15 avril 2027');
    expect(text(notice!)).toContain('20 jours');
    expect(text(notice!)).toContain('40 500');
    expect(text(notice!)).toContain('Mise en demeure');
    expect(text(notice!)).toContain('Suspension le 25 mai 2027');
    expect(text(suspended!)).toContain('45 jours');
    expect(text(suspended!)).toContain('Garantie suspendue');
    expect(text(suspended!)).toContain('Résiliation le 4 juin 2027');
    expect(text(overdue!)).toContain('En retard');
    expect(text(overdue!)).toContain('Mise en demeure le 25 avril 2027');
    expect(text(waiting!)).toContain('1 jour');
    expect(text(waiting!)).toContain('Aucune étape prévue');
  });

  it('voir_plus_suit_le_curseur', async () => {
    const requests: string[] = [];
    server.use(
      http.get(`${API}/api/v1/receivables`, ({ request }) => {
        const url = new URL(request.url);
        requests.push(url.search);
        return HttpResponse.json(
          url.searchParams.get('cursor') === 'suite'
            ? receivablePage([receivable(2, 3, 'OVERDUE')])
            : receivablePage([receivable(1, 20, 'FORMAL_NOTICE', { step: 'SUSPENSION', on: '2027-05-25' })], 'suite'),
        );
      }),
    );
    renderSubscription('/souscription/impayes');

    expect(await rows()).toHaveLength(1);
    await userEvent.click(screen.getByRole('button', { name: 'Voir plus' }));
    expect(await screen.findByRole('link', { name: 'POL-2027-000102' })).toBeTruthy();
    expect(screen.queryByRole('button', { name: 'Voir plus' })).toBeNull();
    expect(requests).toEqual(['?limit=50', '?cursor=suite&limit=50']);
  });

  it('sans_impaye_la_page_le_dit', async () => {
    server.use(http.get(`${API}/api/v1/receivables`, () => HttpResponse.json(receivablePage([]))));
    renderSubscription('/souscription/impayes', ['TENANT_ADMIN']);

    expect(await screen.findByText('Aucune échéance impayée.')).toBeTruthy();
    expect(screen.getByRole('link', { name: 'Impayés' })).toBeTruthy();
  });

  it('le_courtier_n_a_pas_la_page', async () => {
    server.use(
      http.get(`${API}/api/v1/parties`, () =>
        HttpResponse.json({ items: [], nextCursor: null, _links: { self: { href: '/api/v1/parties' } } }),
      ),
    );
    renderSubscription('/souscription/clients', ['BROKER']);

    expect(await screen.findByRole('link', { name: 'Clients' })).toBeTruthy();
    expect(screen.queryByRole('link', { name: 'Impayés' })).toBeNull();
  });
});
