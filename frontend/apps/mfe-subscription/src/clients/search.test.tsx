import { screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';
import { setupServer } from 'msw/node';
import { afterAll, afterEach, beforeAll, describe, expect, it } from 'vitest';
import { API, DIALLO, renderSubscription, summary } from './test-support';

const server = setupServer();
beforeAll(() => server.listen({ onUnhandledFrame: 'error' }));
afterEach(() => server.resetHandlers());
afterAll(() => server.close());

describe('recherche de clients', () => {
  it('une nouvelle recherche remplace les raisons de correspondance de la précédente', async () => {
    server.use(
      http.post(`${API}/api/v1/parties/search`, async ({ request }) => {
        const body = await request.json() as { text: string };
        if (body.text === '622 12 34 56') {
          return HttpResponse.json({
            items: [summary({ matchedOn: ['PHONE'] })],
            _links: { self: { href: '/api/v1/parties/search' } },
          });
        }
        return HttpResponse.json({
          items: [summary({ matchedOn: ['NAME', 'PHONETIC'] })],
          _links: { self: { href: '/api/v1/parties/search' } },
        });
      }),
    );

    renderSubscription('/souscription/clients');
    const input = await screen.findByLabelText('Rechercher un client (nom, téléphone, pièce)');
    await userEvent.type(input, 'Mamadou Dialo');
    await userEvent.click(screen.getByRole('button', { name: 'Rechercher' }));
    expect(await screen.findByText('nom approché, nom qui se prononce pareil')).toBeInTheDocument();

    await userEvent.clear(input);
    await userEvent.type(input, '622 12 34 56');
    await userEvent.click(screen.getByRole('button', { name: 'Rechercher' }));

    const table = await screen.findByRole('table', { name: 'Clients trouvés' });
    expect(within(table).getByRole('row', { name: /Mamadou DIALLO/ })).toHaveTextContent('téléphone');
  });

  it('chercher_affiche_les_clients_et_pourquoi_ils_correspondent', async () => {
    const bodies: unknown[] = [];
    server.use(
      http.post(`${API}/api/v1/parties/search`, async ({ request }) => {
        bodies.push(await request.json());
        return HttpResponse.json({
          items: [
            summary(),
            summary({
              id: '0194a1b2-0000-7000-8000-0000000000c2',
              displayName: 'Mamadou BAH',
              primaryPhone: '+224622000001',
              kycLevel: 'BASIC',
              score: 0.4,
              matchedOn: ['PHONETIC'],
              _links: { self: { href: '/api/v1/parties/0194a1b2-0000-7000-8000-0000000000c2' } },
            }),
          ],
          _links: { self: { href: '/api/v1/parties/search' } },
        });
      }),
    );

    renderSubscription('/souscription/clients');
    expect(await screen.findByRole('heading', { level: 1, name: 'Clients' })).toBeInTheDocument();
    await userEvent.type(screen.getByLabelText('Rechercher un client (nom, téléphone, pièce)'), 'Mamadou Dialo');
    await userEvent.click(screen.getByRole('button', { name: 'Rechercher' }));

    const table = await screen.findByRole('table', { name: 'Clients trouvés' });
    const [first, second] = within(table).getAllByRole('row').slice(1);
    expect(within(first!).getByRole('link', { name: 'Mamadou DIALLO' })).toHaveAttribute(
      'href',
      `/souscription/clients/${DIALLO.id}`,
    );
    expect(first).toHaveTextContent('+224 622 12 34 56');
    expect(first).toHaveTextContent('12 mars 1985');
    expect(first).toHaveTextContent('Identifié');
    expect(first).toHaveTextContent('nom approché, nom qui se prononce pareil');
    expect(second).toHaveTextContent('Mamadou BAH');
    expect(second).toHaveTextContent('Basique');
    expect(second).toHaveTextContent('nom qui se prononce pareil');
    expect(bodies).toEqual([{ text: 'Mamadou Dialo' }]);
    expect(window.location.search).toBe('?q=Mamadou+Dialo');
  });

  it('aucun_resultat_propose_de_creer_le_client', async () => {
    server.use(
      http.post(`${API}/api/v1/parties/search`, () =>
        HttpResponse.json({ items: [], _links: { self: { href: '/api/v1/parties/search' } } }),
      ),
    );

    renderSubscription('/souscription/clients?q=Ibrahima%20Sow');

    expect(await screen.findByText('Aucun client trouvé.')).toBeInTheDocument();
    expect(screen.getByLabelText('Rechercher un client (nom, téléphone, pièce)')).toHaveValue('Ibrahima Sow');
    expect(screen.getByRole('link', { name: 'Nouveau client' })).toHaveAttribute('href', '/souscription/clients/nouveau');
  });

  it('un_texte_trop_court_n_interroge_pas_l_api', async () => {
    renderSubscription('/souscription/clients');
    await userEvent.type(await screen.findByLabelText('Rechercher un client (nom, téléphone, pièce)'), 'M');
    await userEvent.click(screen.getByRole('button', { name: 'Rechercher' }));

    expect(await screen.findByText('Saisissez au moins 2 caractères.')).toBeInTheDocument();
    expect(screen.queryByRole('table')).not.toBeInTheDocument();
  });
});
