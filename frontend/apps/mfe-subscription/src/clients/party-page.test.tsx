import type { Party, PartyMessage } from '@skyrocket/api-client';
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
  http.get(`${API}/api/v1/parties/:id/messages`, () =>
    HttpResponse.json({ items: [], nextCursor: null, _links: { self: { href: '/' } } }),
  ),
);
beforeAll(() => server.listen({ onUnhandledFrame: 'error' }));
afterEach(() => server.resetHandlers());
afterAll(() => server.close());

const PATH = `/souscription/clients/${DIALLO.id}`;

/** Message remis sur WhatsApp ; omitted retire des champs facultatifs (texte expurgé, pas encore remis). */
function message(overrides: Partial<PartyMessage>, omitted: (keyof PartyMessage)[] = []): PartyMessage {
  const value: PartyMessage = {
    id: '0194f0a1-0000-7000-8000-0000000000d1',
    channel: 'WHATSAPP',
    template: 'QUOTE_ISSUED',
    purpose: 'CLIENT_NOTIFICATION',
    status: 'DELIVERED',
    recipient: '•••••••••3456',
    text: 'SkyRocket : votre devis DEV-2026-000042 R1 est prêt.',
    createdAt: '2026-12-26T09:00:00Z',
    sentAt: '2026-12-26T09:00:01Z',
    deliveredAt: '2026-12-26T09:00:04Z',
    ...overrides,
  };
  for (const key of omitted) {
    delete value[key];
  }
  return value;
}

function messages(items: PartyMessage[]) {
  server.use(
    http.get(`${API}/api/v1/parties/${DIALLO.id}`, () => HttpResponse.json(DIALLO, { headers: { ETag: '"0"' } })),
    http.get(`${API}/api/v1/parties/${DIALLO.id}/messages`, () =>
      HttpResponse.json({ items, nextCursor: null, _links: { self: { href: '/' } } }),
    ),
  );
}

describe('messages envoyés au client', () => {
  it('la_fiche_liste_les_messages_envoyes', async () => {
    messages([
      message({}),
      message({
        id: '0194f0a1-0000-7000-8000-0000000000d0',
        channel: 'SMS',
        template: 'QUOTE_ACCEPTANCE_CODE',
        purpose: 'QUOTE_ACCEPTANCE',
        status: 'SENT',
        createdAt: '2026-12-26T08:55:00Z',
      }, ['text', 'deliveredAt']),
    ]);

    renderSubscription(PATH);

    expect(await screen.findByRole('heading', { level: 1, name: 'Mamadou DIALLO' })).toBeInTheDocument();
    expect(screen.getByRole('region', { name: 'Identité' })).toHaveTextContent('Canal préféréWhatsApp');
    const section = screen.getByRole('region', { name: 'Messages envoyés' });
    const rows = await within(section).findAllByRole('row');
    expect(rows).toHaveLength(3);
    expect(rows[1]).toHaveTextContent('WhatsApp');
    expect(rows[1]).toHaveTextContent('Devis émis');
    expect(rows[1]).toHaveTextContent('Remis');
    expect(rows[1]).toHaveTextContent('•••••••••3456');
    expect(rows[1]).toHaveTextContent('SkyRocket : votre devis DEV-2026-000042 R1 est prêt.');
    expect(rows[2]).toHaveTextContent('SMS');
    expect(rows[2]).toHaveTextContent('Code d’acceptation du devis');
    expect(rows[2]).toHaveTextContent('Envoyé');
    expect(rows[2]).toHaveTextContent('Texte masqué après l’envoi');
  });

  it('un_message_bascule_le_dit', async () => {
    messages([
      message({ id: '0194f0a1-0000-7000-8000-0000000000d3', channel: 'SMS', status: 'SENT', fallbackOf: '0194f0a1-0000-7000-8000-0000000000d2' }),
      message({
        id: '0194f0a1-0000-7000-8000-0000000000d2',
        status: 'FALLBACK',
        failedAt: '2026-12-26T09:00:30Z',
        error: '131026 : destinataire injoignable sur WhatsApp',
      }, ['deliveredAt']),
      message({ id: '0194f0a1-0000-7000-8000-0000000000d1', template: 'POLICY_ISSUED', status: 'FAILED', error: 'numéro invalide' }),
    ]);

    renderSubscription(PATH);

    const section = await screen.findByRole('region', { name: 'Messages envoyés' });
    const rows = await within(section).findAllByRole('row');
    expect(rows[1]).toHaveTextContent('Relais d’un WhatsApp non remis');
    expect(rows[2]).toHaveTextContent('Basculé en SMS');
    expect(rows[2]).toHaveTextContent('131026 : destinataire injoignable sur WhatsApp');
    expect(rows[3]).toHaveTextContent('Contrat émis');
    expect(rows[3]).toHaveTextContent('Échec');
    expect(rows[3]).toHaveTextContent('numéro invalide');
  });

  it('revenir_sur_la_fiche_relit_les_messages', async () => {
    messages([]);

    renderSubscription(PATH);
    const before = await screen.findByRole('region', { name: 'Messages envoyés' });
    await within(before).findByText('Aucun message envoyé à ce client.');
    await userEvent.click(screen.getByRole('link', { name: 'Retour à la recherche' }));
    messages([message({})]);
    window.history.back();

    const after = await screen.findByRole('region', { name: 'Messages envoyés' });
    expect(await within(after).findByText('Devis émis')).toBeInTheDocument();
  });

  it('sans_message_la_section_le_dit', async () => {
    messages([]);

    renderSubscription(PATH);

    const section = await screen.findByRole('region', { name: 'Messages envoyés' });
    expect(await within(section).findByText('Aucun message envoyé à ce client.')).toBeInTheDocument();
  });
});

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
