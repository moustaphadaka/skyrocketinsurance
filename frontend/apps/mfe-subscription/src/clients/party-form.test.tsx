import type { Party } from '@skyrocket/api-client';
import { screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';
import { setupServer } from 'msw/node';
import { afterAll, afterEach, beforeAll, describe, expect, it } from 'vitest';
import { API, DIALLO, renderSubscription, summary } from './test-support';

/** La fiche client lit aussi les devis du client : aucun par défaut. */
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

const NEW = '/souscription/clients/nouveau';
const BAH = summary({
  id: '0194a1b2-0000-7000-8000-0000000000c2',
  displayName: 'Mamadou BAH',
  primaryPhone: '+224622000001',
  kycLevel: 'BASIC',
  score: 0.42,
  matchedOn: ['PHONETIC', 'BIRTH_DATE'],
  _links: { self: { href: '/api/v1/parties/0194a1b2-0000-7000-8000-0000000000c2' } },
});

function problem(status: number, code: string, extra: object = {}) {
  return HttpResponse.json(
    { type: `https://api.skyrocket.example/problems/${code}`, title: code, status, code, retryable: false, ...extra },
    { status, headers: { 'Content-Type': 'application/problem+json' } },
  );
}

async function fillPerson() {
  await userEvent.type(await screen.findByLabelText('Prénom'), 'Mamadou');
  await userEvent.type(screen.getByLabelText('Nom'), 'Diallo');
  await userEvent.type(screen.getByLabelText('Date de naissance (facultative)'), '1985-03-12');
  await userEvent.selectOptions(screen.getByLabelText('Sexe (facultatif)'), 'M');
  await userEvent.type(screen.getByLabelText('Téléphone 1'), '622 12 34 56');
  await userEvent.click(screen.getByLabelText('Joignable par WhatsApp (téléphone 1)'));
}

describe('création de client', () => {
  it('creer_une_personne_envoie_la_saisie_et_ouvre_la_fiche', async () => {
    const checked: unknown[] = [];
    const created: unknown[] = [];
    server.use(
      http.post(`${API}/api/v1/parties/duplicate-checks`, async ({ request }) => {
        checked.push(await request.json());
        return HttpResponse.json({ items: [], _links: { self: { href: '/api/v1/parties/duplicate-checks' } } });
      }),
      http.post(`${API}/api/v1/parties`, async ({ request }) => {
        created.push(await request.json());
        return HttpResponse.json(DIALLO, { status: 201, headers: { ETag: '"0"', Location: `/api/v1/parties/${DIALLO.id}` } });
      }),
      http.get(`${API}/api/v1/parties/${DIALLO.id}`, () => HttpResponse.json(DIALLO, { headers: { ETag: '"0"' } })),
    );

    renderSubscription(NEW);
    expect(await screen.findByRole('heading', { level: 1, name: 'Nouveau client' })).toBeInTheDocument();
    await fillPerson();
    await userEvent.click(screen.getByRole('button', { name: 'Ajouter une pièce' }));
    await userEvent.type(screen.getByLabelText('Numéro (pièce 1)'), 'GN-1985-0312');
    await userEvent.type(screen.getByLabelText('Valable jusqu’au (pièce 1)'), '2030-03-12');
    await userEvent.type(screen.getByLabelText('Division administrative'), 'GN-C-KAL');
    await userEvent.type(screen.getByLabelText('Adresse (quartier, repère)'), 'Quartier Almamya');
    await userEvent.click(screen.getByLabelText('Traitement des données personnelles (obligatoire)'));
    await userEvent.click(screen.getByLabelText('Communications commerciales'));
    await userEvent.click(screen.getByRole('button', { name: 'Créer le client' }));

    expect(await screen.findByRole('heading', { level: 1, name: 'Mamadou DIALLO' })).toBeInTheDocument();
    expect(window.location.pathname).toBe(`/souscription/clients/${DIALLO.id}`);
    const input = {
      kind: 'PERSON',
      person: { firstName: 'Mamadou', lastName: 'Diallo', birthDate: '1985-03-12', gender: 'M' },
      address: { divisionCode: 'GN-C-KAL', line: 'Quartier Almamya' },
      identifiers: [{ type: 'NATIONAL_ID', country: 'GN', value: 'GN-1985-0312', validUntil: '2030-03-12' }],
      contacts: [{ kind: 'PHONE', value: '+224 622 12 34 56', primary: true, whatsapp: true }],
      preferredLanguage: 'fr',
      preferredChannel: 'WHATSAPP',
    };
    expect(checked).toEqual([input]);
    expect(created).toEqual([
      {
        ...input,
        consents: [
          { purpose: 'DATA_PROCESSING', granted: true, channel: 'ASSISTED' },
          { purpose: 'MARKETING', granted: true, channel: 'ASSISTED' },
          { purpose: 'AUTOMATED_DOCUMENT_PROCESSING', granted: false, channel: 'ASSISTED' },
        ],
        acknowledgedDuplicates: [],
      },
    ]);
  });

  it('le_canal_prefere_se_choisit_a_la_creation', async () => {
    const created: { preferredChannel?: string }[] = [];
    server.use(
      http.post(`${API}/api/v1/parties/duplicate-checks`, () =>
        HttpResponse.json({ items: [], _links: { self: { href: '/api/v1/parties/duplicate-checks' } } }),
      ),
      http.post(`${API}/api/v1/parties`, async ({ request }) => {
        created.push((await request.json()) as { preferredChannel?: string });
        return HttpResponse.json(DIALLO, { status: 201, headers: { ETag: '"0"', Location: `/api/v1/parties/${DIALLO.id}` } });
      }),
      http.get(`${API}/api/v1/parties/${DIALLO.id}`, () => HttpResponse.json(DIALLO, { headers: { ETag: '"0"' } })),
    );

    renderSubscription(NEW);
    await screen.findByRole('heading', { level: 1, name: 'Nouveau client' });
    await fillPerson();
    const channel = screen.getByRole('group', { name: 'Canal préféré des messages' });
    expect(within(channel).getByLabelText('WhatsApp')).toBeChecked();
    await userEvent.click(within(channel).getByLabelText('SMS'));
    await userEvent.click(screen.getByLabelText('Traitement des données personnelles (obligatoire)'));
    await userEvent.click(screen.getByRole('button', { name: 'Créer le client' }));

    expect(await screen.findByRole('heading', { level: 1, name: 'Mamadou DIALLO' })).toBeInTheDocument();
    expect(created[0]?.preferredChannel).toBe('SMS');
  });

  it('un_doublon_possible_affiche_l_alerte_puis_creer_quand_meme', async () => {
    const created: { acknowledgedDuplicates?: unknown }[] = [];
    server.use(
      http.post(`${API}/api/v1/parties/duplicate-checks`, () =>
        HttpResponse.json({ items: [BAH], _links: { self: { href: '/api/v1/parties/duplicate-checks' } } }),
      ),
      http.post(`${API}/api/v1/parties`, async ({ request }) => {
        created.push((await request.json()) as { acknowledgedDuplicates?: unknown });
        return HttpResponse.json(DIALLO, { status: 201, headers: { ETag: '"0"' } });
      }),
      http.get(`${API}/api/v1/parties/${DIALLO.id}`, () => HttpResponse.json(DIALLO, { headers: { ETag: '"0"' } })),
    );

    renderSubscription(NEW, ['BROKER']);
    await fillPerson();
    await userEvent.click(screen.getByLabelText('Traitement des données personnelles (obligatoire)'));
    await userEvent.click(screen.getByRole('button', { name: 'Créer le client' }));

    const alert = await screen.findByRole('alert');
    expect(within(alert).getByRole('heading', { name: 'Ce client existe peut-être déjà' })).toBeInTheDocument();
    expect(alert).toHaveTextContent('Mamadou BAH');
    expect(alert).toHaveTextContent('+224 622 00 00 01');
    expect(alert).toHaveTextContent('nom qui se prononce pareil, date de naissance');
    expect(within(alert).getByRole('link', { name: 'Ouvrir la fiche de Mamadou BAH' })).toHaveAttribute(
      'href',
      `/souscription/clients/${BAH.id}`,
    );
    expect(created).toEqual([]);

    await userEvent.click(within(alert).getByRole('button', { name: 'Créer quand même' }));

    expect(await screen.findByRole('heading', { level: 1, name: 'Mamadou DIALLO' })).toBeInTheDocument();
    expect(created.map((body) => body.acknowledgedDuplicates)).toEqual([[BAH.id]]);
  });

  it('les_erreurs_400_s_affichent_sous_leur_champ', async () => {
    let checks = 0;
    server.use(
      http.post(`${API}/api/v1/parties/duplicate-checks`, () => {
        checks += 1;
        return problem(400, 'VALIDATION_FAILED', {
          detail: 'La demande est invalide (2 erreur(s)) : voir errors.',
          errors: [
            { pointer: '/person/lastName', code: 'TOO_LONG', message: 'Au plus 100 caractères.' },
            { pointer: '/contacts/0/value', code: 'INVALID_FORMAT', message: 'Numéro de téléphone invalide (exemple : +224 622 12 34 56).' },
          ],
        });
      }),
    );

    renderSubscription(NEW);
    await userEvent.type(await screen.findByLabelText('Prénom'), 'Mamadou');
    await userEvent.type(screen.getByLabelText('Nom'), 'Diallo');
    await userEvent.type(screen.getByLabelText('Téléphone 1'), '12');
    await userEvent.click(screen.getByRole('button', { name: 'Créer le client' }));

    const consent = screen.getByLabelText('Traitement des données personnelles (obligatoire)');
    expect(consent).toHaveAccessibleDescription('Le consentement au traitement des données est nécessaire pour créer le client.');
    expect(checks).toBe(0);

    await userEvent.click(consent);
    await userEvent.click(screen.getByRole('button', { name: 'Créer le client' }));

    expect(await screen.findByText('Au plus 100 caractères.')).toBeInTheDocument();
    expect(screen.getByLabelText('Nom')).toHaveAttribute('aria-invalid', 'true');
    expect(screen.getByLabelText('Nom')).toHaveAccessibleDescription('Au plus 100 caractères.');
    expect(screen.getByLabelText('Téléphone 1')).toHaveAccessibleDescription(
      'Numéro de téléphone invalide (exemple : +224 622 12 34 56).',
    );
    expect(screen.getByRole('alert')).toHaveTextContent('Corrigez les champs signalés.');
  });
});

describe('modification de client', () => {
  it('modifier_envoie_if_match_et_propose_de_recharger_sur_412', async () => {
    let reads = 0;
    const sent: { ifMatch: string | null; body: { person?: { lastName?: string } } }[] = [];
    server.use(
      http.get(`${API}/api/v1/parties/${DIALLO.id}`, () => {
        reads += 1;
        const current: Party = reads === 1 ? DIALLO : { ...DIALLO, preferredLanguage: 'en' };
        return HttpResponse.json(current, { headers: { ETag: `"${reads + 2}"` } });
      }),
      http.put(`${API}/api/v1/parties/${DIALLO.id}`, async ({ request }) => {
        sent.push({ ifMatch: request.headers.get('If-Match'), body: (await request.json()) as never });
        return sent.length === 1
          ? problem(412, 'PRECONDITION_FAILED')
          : HttpResponse.json({ ...DIALLO, displayName: 'Mamadou DIALLO-BARRY' }, { headers: { ETag: '"5"' } });
      }),
    );

    renderSubscription(`/souscription/clients/${DIALLO.id}/modifier`);
    expect(await screen.findByRole('heading', { level: 1, name: 'Modifier Mamadou DIALLO' })).toBeInTheDocument();
    expect(screen.getByLabelText('Téléphone 1')).toHaveValue('622123456');
    expect(screen.getByRole('radio', { name: 'Personne physique' })).toBeDisabled();
    const lastName = screen.getByLabelText('Nom');
    await userEvent.clear(lastName);
    await userEvent.type(lastName, 'Diallo-Barry');
    await userEvent.click(screen.getByRole('button', { name: 'Enregistrer' }));

    const alert = await screen.findByRole('alert');
    expect(alert).toHaveTextContent('La fiche a changé entre-temps');
    await userEvent.click(within(alert).getByRole('button', { name: 'Recharger la fiche' }));

    expect(await screen.findByRole('radio', { name: 'Anglais' })).toBeChecked();
    expect(screen.getByLabelText('Nom')).toHaveValue('Diallo');
    await userEvent.clear(screen.getByLabelText('Nom'));
    await userEvent.type(screen.getByLabelText('Nom'), 'Diallo-Barry');
    await userEvent.click(screen.getByRole('button', { name: 'Enregistrer' }));

    expect(await screen.findByRole('heading', { level: 1, name: 'Mamadou DIALLO-BARRY' })).toBeInTheDocument();
    expect(sent.map((call) => call.ifMatch)).toEqual(['"3"', '"4"']);
    expect(sent[1]?.body.person?.lastName).toBe('Diallo-Barry');
  });

  it('modifier_depuis_la_fiche_repart_de_la_derniere_version', async () => {
    // La fiche est lue une première fois, puis modifiée ailleurs (un courtier) avant l'ouverture du formulaire.
    let reads = 0;
    const sent: (string | null)[] = [];
    server.use(
      http.get(`${API}/api/v1/parties/${DIALLO.id}`, () => {
        reads += 1;
        const current: Party = reads === 1 ? DIALLO : { ...DIALLO, preferredLanguage: 'en' };
        return HttpResponse.json(current, { headers: { ETag: `"${reads}"` } });
      }),
      http.put(`${API}/api/v1/parties/${DIALLO.id}`, ({ request }) => {
        sent.push(request.headers.get('If-Match'));
        return HttpResponse.json(DIALLO, { headers: { ETag: '"9"' } });
      }),
    );

    renderSubscription(`/souscription/clients/${DIALLO.id}`);
    await userEvent.click(await screen.findByRole('link', { name: 'Modifier' }));

    expect(await screen.findByRole('radio', { name: 'Anglais' })).toBeChecked();
    await userEvent.click(screen.getByRole('button', { name: 'Enregistrer' }));
    await screen.findByRole('heading', { level: 1, name: 'Mamadou DIALLO' });
    expect(sent).toEqual(['"2"']);
  });
});
