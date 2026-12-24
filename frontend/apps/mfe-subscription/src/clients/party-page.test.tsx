import type { Party } from '@skyrocket/api-client';
import { party } from '@skyrocket/api-client/testing';
import { screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';
import { setupServer } from 'msw/node';
import { afterAll, afterEach, beforeAll, describe, expect, it } from 'vitest';
import { API, DIALLO, renderSubscription } from './test-support';

/** La fiche client lit aussi les devis et les contrats du client : aucun par défaut. */
const server = setupServer(
  http.get(`${API}/api/v1/quotes`, () =>
    HttpResponse.json({ items: [], nextCursor: null, _links: { self: { href: '/api/v1/quotes' } } }),
  ),
  http.get(`${API}/api/v1/policies`, () =>
    HttpResponse.json({ items: [], nextCursor: null, _links: { self: { href: '/api/v1/policies' } } }),
  ),
);
beforeAll(() => server.listen({ onUnhandledFrame: 'error' }));
afterEach(() => server.resetHandlers());
afterAll(() => server.close());

const PATH = `/souscription/clients/${DIALLO.id}`;

describe('fiche client', () => {
  it('la_fiche_montre_l_identite_les_contacts_et_le_kyc', async () => {
    server.use(
      http.get(`${API}/api/v1/parties/${DIALLO.id}`, () => HttpResponse.json(DIALLO, { headers: { ETag: '"0"' } })),
    );

    renderSubscription(PATH);

    expect(await screen.findByRole('heading', { level: 1, name: 'Mamadou DIALLO' })).toBeInTheDocument();
    const identity = screen.getByRole('region', { name: 'Identité' });
    expect(identity).toHaveTextContent('Mamadou');
    expect(identity).toHaveTextContent('12 mars 1985');
    expect(identity).toHaveTextContent('Masculin');
    const contacts = screen.getByRole('region', { name: 'Contacts' });
    expect(contacts).toHaveTextContent('+224 622 12 34 56');
    expect(contacts).toHaveTextContent('Principal');
    expect(contacts).toHaveTextContent('WhatsApp');
    const identifiers = screen.getByRole('region', { name: 'Pièces d’identité' });
    expect(identifiers).toHaveTextContent('Carte d’identité');
    expect(identifiers).toHaveTextContent('GN19850312');
    expect(screen.getByRole('region', { name: 'Adresse' })).toHaveTextContent('Quartier Almamya');
    const kyc = screen.getByRole('region', { name: 'Connaissance du client' });
    expect(kyc).toHaveTextContent('Identifié');
    expect(kyc).toHaveTextContent('Pièce d’identité en cours de validité.');
    expect(screen.getByRole('link', { name: 'Modifier' })).toHaveAttribute('href', `${PATH}/modifier`);
  });

  it('retirer_un_consentement_l_envoie_sous_if_match_et_met_a_jour_l_historique', async () => {
    const sent: { ifMatch: string | null; key: string | null; body: unknown }[] = [];
    const withdrawn: Party = party({
      consents: {
        current: [
          DIALLO.consents.current[0]!,
          { purpose: 'MARKETING', granted: false, channel: 'PAPER', recordedAt: '2026-12-24T10:00:00Z', recordedBy: 'courtier' },
        ],
        history: [
          ...DIALLO.consents.history,
          { purpose: 'MARKETING', granted: false, channel: 'PAPER', recordedAt: '2026-12-24T10:00:00Z', recordedBy: 'courtier' },
        ],
      },
    });
    server.use(
      http.get(`${API}/api/v1/parties/${DIALLO.id}`, () => HttpResponse.json(DIALLO, { headers: { ETag: '"0"' } })),
      http.post(`${API}/api/v1/parties/${DIALLO.id}/consents`, async ({ request }) => {
        sent.push({
          ifMatch: request.headers.get('If-Match'),
          key: request.headers.get('Idempotency-Key'),
          body: await request.json(),
        });
        return HttpResponse.json(withdrawn, { headers: { ETag: '"1"' } });
      }),
    );

    renderSubscription(PATH, ['BROKER']);
    const consents = await screen.findByRole('table', { name: 'Consentements en vigueur' });
    const marketing = within(consents).getByRole('row', { name: /Communications commerciales/ });
    expect(marketing).toHaveTextContent('Accordé');
    const automated = within(consents).getByRole('row', { name: /Traitement automatisé des pièces/ });
    expect(automated).toHaveTextContent('Non recueilli');
    expect(within(automated).getByRole('button', { name: 'Accorder' })).toBeInTheDocument();

    await userEvent.selectOptions(screen.getByLabelText('Recueilli'), 'PAPER');
    await userEvent.click(within(marketing).getByRole('button', { name: 'Retirer' }));

    const history = await screen.findByRole('table', { name: 'Historique des consentements' });
    expect(await within(history).findAllByRole('row')).toHaveLength(4);
    expect(within(history).getAllByRole('row')[3]).toHaveTextContent('Refusé');
    expect(within(history).getAllByRole('row')[3]).toHaveTextContent('courtier');
    expect(within(screen.getByRole('table', { name: 'Consentements en vigueur' })).getByRole('row', {
      name: /Communications commerciales/,
    })).toHaveTextContent('Refusé');
    expect(screen.getByRole('status')).toHaveTextContent('Consentement enregistré.');
    expect(sent).toEqual([
      { ifMatch: '"0"', key: expect.any(String), body: { purpose: 'MARKETING', granted: false, channel: 'PAPER' } },
    ]);
  });

  it('une_fiche_modifiee_entre_temps_est_relue', async () => {
    let reads = 0;
    server.use(
      http.get(`${API}/api/v1/parties/${DIALLO.id}`, () => {
        reads += 1;
        return HttpResponse.json(DIALLO, { headers: { ETag: `"${reads - 1}"` } });
      }),
      http.post(`${API}/api/v1/parties/${DIALLO.id}/consents`, () =>
        HttpResponse.json(
          {
            type: 'https://api.skyrocket.example/problems/precondition-failed',
            title: 'Ressource modifiée entre-temps',
            status: 412,
            code: 'PRECONDITION_FAILED',
            retryable: false,
          },
          { status: 412, headers: { 'Content-Type': 'application/problem+json' } },
        ),
      ),
    );

    renderSubscription(PATH);
    const consents = await screen.findByRole('table', { name: 'Consentements en vigueur' });
    await userEvent.click(within(within(consents).getByRole('row', { name: /Communications commerciales/ })).getByRole('button', { name: 'Retirer' }));

    expect(await screen.findByRole('alert')).toHaveTextContent('La fiche a changé entre-temps : elle vient d’être relue, recommencez.');
    expect(reads).toBe(2);
  });
});
