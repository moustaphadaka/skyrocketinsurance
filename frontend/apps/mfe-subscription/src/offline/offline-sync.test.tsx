import { createApiClient, type QuoteInput } from '@skyrocket/api-client';
import { openVault } from '@skyrocket/offline';
import { act, screen } from '@testing-library/react';
import { http, HttpResponse } from 'msw';
import { setupServer } from 'msw/node';
import { afterAll, afterEach, beforeAll, describe, expect, it, vi } from 'vitest';
import { API, DIALLO } from '../clients/test-support';
import { DRAFT, piece, problem } from '../quotes/fixtures';
import { emptyDraft } from '../quotes/quote-form-state';
import { newDraft, resumeDraft, saveDraft, type OfflineDraft } from './drafts';
import { app, drafts, goOffline, goOnline, keepDraftOffline, useOfflineEnvironment } from './offline-test-support';
import { synchronize, type SentQuote } from './sync';

const server = setupServer();
beforeAll(() => server.listen({ onUnhandledFrame: 'error' }));
afterEach(() => server.resetHandlers());
afterAll(() => server.close());
useOfflineEnvironment();

/** Client créé dans chaque test, une fois fetch intercepté par msw. */
const client = () => createApiClient({ baseUrl: API, getAccessToken: async () => 'jeton', locale: 'fr' });

const INPUT: QuoteInput = {
  partyId: DIALLO.id,
  productCode: 'AUTO-PART-GN',
  versionNumber: '0.1',
  plan: 'TIERS',
  options: [],
  inputs: { puissanceFiscale: 7, energie: 'ESSENCE', zone: 'CONAKRY', valeurVenale: 5_000_000, antivol: false },
  effectiveDate: '2027-01-15',
};

/** Brouillon gardé hors ligne avec ses pièces (octets au coffre). */
async function seedDraft(pieceTypes: ('IDENTITY' | 'VEHICLE_REGISTRATION')[] = []): Promise<OfflineDraft> {
  const vault = await openVault('agent-1');
  const pieces = [];
  for (const type of pieceTypes) {
    const id = crypto.randomUUID();
    await vault.putBlob(id, new Blob([new Uint8Array([1, 2, 3])], { type: 'image/jpeg' }));
    pieces.push({ id, type, fileName: `${type.toLowerCase()}.jpg`, mimeType: 'image/jpeg', size: 3 });
  }
  const draft: OfflineDraft = {
    ...newDraft({
      partyId: DIALLO.id,
      partyName: 'Mamadou DIALLO',
      productName: 'Auto Particulier Guinée',
      draft: emptyDraft('2027-01-15'),
      input: INPUT,
    }),
    pieces,
  };
  await saveDraft(vault, draft);
  return draft;
}

interface Seen {
  key: string | null;
  body?: unknown;
  type?: string | null;
  file?: string;
}

/** Serveur qui crée le devis et reçoit les pièces, en notant chaque envoi. */
function serveSync(seen: { quotes: Seen[]; pieces: Seen[] }) {
  server.use(
    http.post(`${API}/api/v1/quotes`, async ({ request }) => {
      seen.quotes.push({ key: request.headers.get('Idempotency-Key'), body: await request.json() });
      return HttpResponse.json(DRAFT, { status: 201, headers: { ETag: '"0"' } });
    }),
    http.post(`${API}/api/v1/quotes/${DRAFT.id}/documents`, async ({ request }) => {
      const form = await request.formData();
      const type = form.get('type') as string;
      seen.pieces.push({ key: request.headers.get('Idempotency-Key'), type, file: (form.get('file') as File).name });
      return HttpResponse.json(piece(type as 'IDENTITY', { status: 'PENDING' }), { status: 201, headers: { ETag: '"0"' } });
    }),
  );
}

async function sentQuotes(): Promise<SentQuote[]> {
  return (await (await openVault('agent-1')).list<SentQuote>('sent')).map(({ value }) => value);
}

describe('synchronisation des brouillons', () => {
  it('au_retour_du_reseau_le_brouillon_devient_un_devis', async () => {
    const view = await keepDraftOffline(server);
    const [kept] = await drafts();
    // Le shell rouvre la session dès que le réseau revient ; le navigateur se dit encore hors ligne.
    view.rerender(app(false));
    const seen = { quotes: [] as Seen[], pieces: [] as Seen[] };

    goOnline(server);
    serveSync(seen);
    act(() => window.dispatchEvent(new Event('online')));

    await vi.waitFor(async () => expect(await drafts()).toEqual([]));
    // La page du brouillon, restée ouverte, relit le coffre (« Chargement… ») puis mène au devis créé.
    await vi.waitFor(() =>
      expect(screen.getByRole('status')).toHaveTextContent('Envoyé : le devis DEV-2027-000001 est créé.'),
    );
    expect(screen.getByRole('link', { name: 'Voir le devis DEV-2027-000001' })).toHaveAttribute(
      'href',
      `/souscription/devis/${DRAFT.id}`,
    );
    expect(seen.quotes).toEqual([
      {
        key: `${kept!.id}/${kept!.capturedAt}`,
        body: {
          partyId: DIALLO.id,
          productCode: 'AUTO-PART-GN',
          versionNumber: '0.1',
          plan: 'TIERS',
          options: [],
          inputs: { puissanceFiscale: 7, energie: 'ESSENCE', zone: 'CONAKRY', valeurVenale: 5000000, antivol: false },
          effectiveDate: '2027-01-15',
          capturedOfflineAt: kept!.capturedAt,
        },
      },
    ]);
    expect(await sentQuotes()).toEqual([
      {
        draftId: kept!.id,
        quoteId: DRAFT.id,
        quoteNumber: 'DEV-2027-000001',
        partyName: 'Mamadou DIALLO',
        sentAt: expect.any(String),
      },
    ]);
  });

  it('les_pieces_suivent_le_devis_et_quittent_l_appareil', async () => {
    const draft = await seedDraft(['IDENTITY', 'VEHICLE_REGISTRATION']);
    const seen = { quotes: [] as Seen[], pieces: [] as Seen[] };
    serveSync(seen);

    const report = await synchronize(await openVault('agent-1'), client());

    expect(report).toMatchObject({ sent: 1, toCorrect: 0, waiting: 0 });
    expect(seen.pieces).toEqual([
      { key: draft.pieces[0]!.id, type: 'IDENTITY', file: 'identity.jpg' },
      { key: draft.pieces[1]!.id, type: 'VEHICLE_REGISTRATION', file: 'vehicle_registration.jpg' },
    ]);
    const vault = await openVault('agent-1');
    expect(await drafts()).toEqual([]);
    expect(await vault.getBlob(draft.pieces[0]!.id)).toBeUndefined();
    expect(await vault.getBlob(draft.pieces[1]!.id)).toBeUndefined();
  });

  it('un_envoi_interrompu_reprend_sans_doublon', async () => {
    const draft = await seedDraft(['IDENTITY']);
    const quoteKeys: (string | null)[] = [];
    const pieceKeys: (string | null)[] = [];
    let cutQuote = true;
    let cutPiece = true;
    server.use(
      http.post(`${API}/api/v1/quotes`, ({ request }) => {
        quoteKeys.push(request.headers.get('Idempotency-Key'));
        // Le serveur enregistre le devis, mais la réponse se perd en route.
        if (cutQuote) {
          cutQuote = false;
          return HttpResponse.error();
        }
        return HttpResponse.json(DRAFT, { status: 201, headers: { ETag: '"0"' } });
      }),
      http.post(`${API}/api/v1/quotes/${DRAFT.id}/documents`, ({ request }) => {
        pieceKeys.push(request.headers.get('Idempotency-Key'));
        if (cutPiece) {
          cutPiece = false;
          return HttpResponse.error();
        }
        return HttpResponse.json(piece('IDENTITY', { status: 'PENDING' }), { status: 201, headers: { ETag: '"0"' } });
      }),
    );
    const vault = await openVault('agent-1');

    expect(await synchronize(vault, client())).toMatchObject({ sent: 0, stopped: 'unavailable', waiting: 1 });
    expect(await drafts()).toMatchObject([{ id: draft.id, status: 'PENDING' }]);
    expect(await synchronize(vault, client())).toMatchObject({ sent: 0, stopped: 'unavailable', waiting: 1 });
    const [partial] = await drafts();
    expect(partial).toMatchObject({ id: draft.id, status: 'PARTIAL', quoteId: DRAFT.id, quoteNumber: 'DEV-2027-000001' });
    expect(partial!.pieces).toHaveLength(1);

    expect(await synchronize(vault, client())).toMatchObject({ sent: 1, waiting: 0 });

    // Même clé à chaque reprise : le serveur rejoue sa réponse au lieu de créer un second devis ou une seconde pièce.
    expect(quoteKeys).toEqual([quoteKeys[0], quoteKeys[0]]);
    expect(quoteKeys[0]).toContain(draft.id);
    expect(pieceKeys).toEqual([draft.pieces[0]!.id, draft.pieces[0]!.id]);
    expect(await drafts()).toEqual([]);
  });

  it('un_refus_de_validation_rend_le_brouillon_a_corriger', async () => {
    const draft = await seedDraft(['IDENTITY']);
    server.use(
      http.post(`${API}/api/v1/quotes`, () =>
        problem(400, 'VALIDATION_FAILED', {
          detail: 'La saisie est invalide.',
          errors: [{ pointer: '/effectiveDate', code: 'IN_THE_PAST', message: 'La date d’effet ne peut pas précéder aujourd’hui.' }],
        }),
      ),
    );

    const report = await synchronize(await openVault('agent-1'), client());

    expect(report).toMatchObject({ sent: 0, toCorrect: 1 });
    const [invalid] = await drafts();
    expect(invalid).toMatchObject({
      id: draft.id,
      status: 'INVALID',
      errors: { '/effectiveDate': 'La date d’effet ne peut pas précéder aujourd’hui.' },
    });
    expect(invalid!.pieces).toHaveLength(1);
    // À corriger : la synchronisation suivante ne le renvoie pas tel quel.
    expect(await synchronize(await openVault('agent-1'), client())).toMatchObject({ sent: 0, waiting: 0 });
  });

  it('un_brouillon_corrige_repart_sous_une_nouvelle_cle', async () => {
    const draft = await seedDraft();
    // Le serveur garde la réponse de chaque clé, refus compris : la même clé avec une autre saisie est refusée.
    const kept = new Map<string, string>();
    const keys: string[] = [];
    server.use(
      http.post(`${API}/api/v1/quotes`, async ({ request }) => {
        const key = request.headers.get('Idempotency-Key') ?? '';
        const body = await request.text();
        keys.push(key);
        if (kept.has(key) && kept.get(key) !== body) {
          return problem(422, 'IDEMPOTENCY_KEY_REUSED', { detail: 'Cette clé d’idempotence a déjà servi.' });
        }
        kept.set(key, body);
        return (JSON.parse(body) as QuoteInput).effectiveDate === '2027-01-15'
          ? problem(400, 'VALIDATION_FAILED', {
              errors: [{ pointer: '/effectiveDate', code: 'IN_THE_PAST', message: 'Date passée.' }],
            })
          : HttpResponse.json(DRAFT, { status: 201, headers: { ETag: '"0"' } });
      }),
    );
    const vault = await openVault('agent-1');
    await synchronize(vault, client());
    const [invalid] = await drafts();

    await saveDraft(
      vault,
      resumeDraft(invalid!, { input: { ...INPUT, effectiveDate: '2027-02-01' } }, new Date('2026-12-29T09:00:00Z')),
    );

    expect(await synchronize(vault, client())).toMatchObject({ sent: 1, toCorrect: 0, waiting: 0 });
    expect(await drafts()).toEqual([]);
    expect(keys).toHaveLength(2);
    expect(keys[1]).not.toBe(keys[0]);
    expect(keys.every((key) => key.startsWith(draft.id))).toBe(true);
  });

  it('une_requete_identique_en_cours_laisse_le_brouillon_en_attente', async () => {
    const draft = await seedDraft();
    // Un autre onglet envoie le même brouillon au même moment.
    server.use(
      http.post(`${API}/api/v1/quotes`, () => problem(409, 'IDEMPOTENCY_KEY_IN_USE', { retryable: true })),
    );

    const report = await synchronize(await openVault('agent-1'), client());

    expect(report).toMatchObject({ sent: 0, toCorrect: 0, waiting: 1, stopped: 'unavailable' });
    expect(await drafts()).toMatchObject([{ id: draft.id, status: 'PENDING', errors: {} }]);
  });

  it('une_piece_refusee_reste_sur_l_appareil_avec_le_motif', async () => {
    const draft = await seedDraft(['IDENTITY', 'VEHICLE_REGISTRATION']);
    server.use(
      http.post(`${API}/api/v1/quotes`, () => HttpResponse.json(DRAFT, { status: 201, headers: { ETag: '"0"' } })),
      http.post(`${API}/api/v1/quotes/${DRAFT.id}/documents`, async ({ request }) => {
        const type = (await request.formData()).get('type') as string;
        return type === 'IDENTITY'
          ? problem(415, 'UNSUPPORTED_MEDIA_TYPE', { detail: 'Format non accepté : photo JPEG ou PNG, ou PDF.' })
          : HttpResponse.json(piece('VEHICLE_REGISTRATION', { status: 'PENDING' }), { status: 201, headers: { ETag: '"0"' } });
      }),
    );
    const vault = await openVault('agent-1');

    const report = await synchronize(vault, client());

    expect(report).toMatchObject({ sent: 0, toCorrect: 1, waiting: 0 });
    const [partial] = await drafts();
    expect(partial).toMatchObject({ id: draft.id, status: 'PARTIAL', quoteId: DRAFT.id });
    expect(partial!.pieces).toEqual([
      { ...draft.pieces[0], error: 'Format non accepté : photo JPEG ou PNG, ou PDF.' },
    ]);
    expect(await vault.getBlob(draft.pieces[0]!.id)).toBeDefined();
    expect(await vault.getBlob(draft.pieces[1]!.id)).toBeUndefined();
  });

  it('sans_session_la_synchronisation_attend', async () => {
    const draft = await seedDraft();
    server.use(http.post(`${API}/api/v1/quotes`, () => problem(401, 'UNAUTHENTICATED', { detail: 'Session expirée.' })));

    const report = await synchronize(await openVault('agent-1'), client());

    expect(report).toMatchObject({ sent: 0, stopped: 'unauthorized', waiting: 1 });
    expect(await drafts()).toMatchObject([{ id: draft.id, status: 'PENDING', errors: {} }]);
  });

  it('une_panne_serveur_laisse_le_brouillon_en_attente', async () => {
    const draft = await seedDraft();
    server.use(http.post(`${API}/api/v1/quotes`, () => problem(503, 'UNAVAILABLE', { retryable: true })));

    const report = await synchronize(await openVault('agent-1'), client());

    expect(report).toMatchObject({ sent: 0, stopped: 'unavailable', waiting: 1 });
    expect(await drafts()).toMatchObject([{ id: draft.id, status: 'PENDING' }]);
    goOffline(server);
    expect(await synchronize(await openVault('agent-1'), client())).toMatchObject({ stopped: 'unavailable', waiting: 1 });
  });
});
