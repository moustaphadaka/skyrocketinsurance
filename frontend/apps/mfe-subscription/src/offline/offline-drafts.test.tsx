import type { QuoteInput } from '@skyrocket/api-client';
import { openVault } from '@skyrocket/offline';
import { screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';
import { setupServer } from 'msw/node';
import { afterAll, afterEach, beforeAll, describe, expect, it } from 'vitest';
import { API, DIALLO } from '../clients/test-support';
import { DRAFT, problem } from '../quotes/fixtures';
import { emptyDraft } from '../quotes/quote-form-state';
import { newDraft, saveDraft, type OfflineDraft } from './drafts';
import { drafts, goOffline, prime, renderApp, useOfflineEnvironment } from './offline-test-support';
import { SENT_KIND, type SentQuote } from './sync';

const server = setupServer();
beforeAll(() => server.listen({ onUnhandledFrame: 'error' }));
afterEach(() => server.resetHandlers());
afterAll(() => server.close());
useOfflineEnvironment();

const DRAFTS = '/souscription/brouillons';

const INPUT: QuoteInput = {
  partyId: DIALLO.id,
  productCode: 'AUTO-PART-GN',
  versionNumber: '0.1',
  plan: 'TIERS',
  options: [],
  inputs: { puissanceFiscale: 7 },
  effectiveDate: '2027-01-15',
};

async function seed(changes: Partial<OfflineDraft> = {}, userId = 'agent-1'): Promise<OfflineDraft> {
  const vault = await openVault(userId);
  const draft: OfflineDraft = {
    ...newDraft({
      partyId: DIALLO.id,
      partyName: 'Mamadou DIALLO',
      productName: 'Auto Particulier Guinée',
      draft: emptyDraft('2027-01-15'),
      input: INPUT,
    }),
    ...changes,
  };
  await saveDraft(vault, draft);
  return draft;
}

/** Ouverte hors ligne : aucune requête ne part, la liste vient du coffre. */
function renderOffline(path = DRAFTS, userId = 'agent-1') {
  goOffline(server);
  return renderApp(path, true, userId);
}

describe('brouillons hors ligne', () => {
  it('la_liste_montre_les_brouillons_et_leur_etat', async () => {
    await seed({ partyName: 'Mamadou DIALLO', capturedAt: '2026-12-28T08:00:00.000Z' });
    await seed({
      partyName: 'Aïssatou BAH',
      capturedAt: '2026-12-28T09:00:00.000Z',
      status: 'INVALID',
      errors: { '/effectiveDate': 'Date passée.' },
    });
    await seed({
      partyName: 'Ibrahima SOW',
      capturedAt: '2026-12-28T10:00:00.000Z',
      status: 'PARTIAL',
      quoteId: DRAFT.id,
      quoteNumber: 'DEV-2027-000001',
      pieces: [{ id: crypto.randomUUID(), type: 'IDENTITY', fileName: 'cni.jpg', mimeType: 'image/jpeg', size: 9 }],
    });

    renderOffline();

    expect(await screen.findByRole('heading', { level: 1, name: 'Brouillons hors ligne' })).toBeInTheDocument();
    const list = within(await screen.findByRole('list', { name: 'Brouillons sur cet appareil' }));
    const rows = list.getAllByRole('listitem');
    expect(rows.map((row) => within(row).getByRole('link').textContent)).toEqual([
      'Mamadou DIALLO',
      'Aïssatou BAH',
      'Ibrahima SOW',
    ]);
    expect(rows[0]).toHaveTextContent('En attente');
    expect(rows[1]).toHaveTextContent('À corriger');
    expect(rows[2]).toHaveTextContent('Envoi partiel');
    expect(rows[2]).toHaveTextContent('1 pièce');
    expect(screen.getByRole('link', { name: 'Brouillons (3)' })).toHaveAttribute('href', DRAFTS);
    expect(screen.getByRole('button', { name: 'Synchroniser maintenant' })).toBeDisabled();
  });

  it('synchroniser_maintenant_envoie_les_brouillons', async () => {
    const draft = await seed();
    let available = false;
    server.use(
      http.post(`${API}/api/v1/quotes`, () =>
        available
          ? HttpResponse.json(DRAFT, { status: 201, headers: { ETag: '"0"' } })
          : problem(503, 'UNAVAILABLE', { retryable: true }),
      ),
    );
    renderApp(DRAFTS);
    // L'envoi lancé à l'ouverture échoue : le brouillon attend.
    expect(await screen.findByText(/Le serveur ne répond pas/)).toBeInTheDocument();
    expect(await drafts()).toHaveLength(1);

    available = true;
    await userEvent.click(screen.getByRole('button', { name: 'Synchroniser maintenant' }));

    expect(await screen.findByText('Aucun brouillon sur cet appareil.')).toBeInTheDocument();
    const sent = within(await screen.findByRole('list', { name: 'Devis envoyés' }));
    expect(sent.getByRole('link', { name: 'DEV-2027-000001' })).toHaveAttribute('href', `/souscription/devis/${DRAFT.id}`);
    expect(await drafts()).toEqual([]);
    expect(draft.id).toBeTruthy();
  });

  it('un_brouillon_se_supprime_apres_confirmation', async () => {
    const pieceId = crypto.randomUUID();
    const vault = await openVault('agent-1');
    await vault.putBlob(pieceId, new Blob([new Uint8Array([1])], { type: 'image/jpeg' }));
    await seed({ pieces: [{ id: pieceId, type: 'IDENTITY', fileName: 'cni.jpg', mimeType: 'image/jpeg', size: 1 }] });
    renderOffline();

    await userEvent.click(await screen.findByRole('button', { name: 'Supprimer le brouillon de Mamadou DIALLO' }));
    expect(screen.getByRole('alert')).toHaveTextContent('Supprimer ce brouillon et ses pièces de cet appareil ?');
    await userEvent.click(screen.getByRole('button', { name: 'Annuler' }));
    expect(await drafts()).toHaveLength(1);

    await userEvent.click(screen.getByRole('button', { name: 'Supprimer le brouillon de Mamadou DIALLO' }));
    await userEvent.click(screen.getByRole('button', { name: 'Confirmer la suppression' }));

    expect(await screen.findByText('Aucun brouillon sur cet appareil.')).toBeInTheDocument();
    expect(await drafts()).toEqual([]);
    expect(await vault.getBlob(pieceId)).toBeUndefined();
  });

  it('hors_ligne_un_devis_se_commence_pour_un_client_recent', async () => {
    await prime(server);
    renderOffline();

    const recent = within(await screen.findByRole('region', { name: 'Clients récents' }));
    await userEvent.click(recent.getByRole('link', { name: 'Nouveau devis pour Mamadou DIALLO' }));

    expect(await screen.findByRole('heading', { level: 1, name: 'Nouveau devis' })).toBeInTheDocument();
    expect(await screen.findByLabelText('Zone de circulation')).toBeInTheDocument();
  });

  it('les_devis_envoyes_renvoient_au_devis', async () => {
    const vault = await openVault('agent-1');
    const sent: SentQuote = {
      draftId: crypto.randomUUID(),
      quoteId: DRAFT.id,
      quoteNumber: 'DEV-2027-000001',
      partyName: 'Mamadou DIALLO',
      sentAt: new Date().toISOString(),
    };
    await vault.put(SENT_KIND, sent.draftId, sent);
    renderOffline();

    const list = within(await screen.findByRole('list', { name: 'Devis envoyés' }));
    expect(list.getByRole('listitem')).toHaveTextContent('DEV-2027-000001 — Mamadou DIALLO');
    expect(list.getByRole('link', { name: 'DEV-2027-000001' })).toHaveAttribute('href', `/souscription/devis/${DRAFT.id}`);
  });

  it('un_autre_utilisateur_ne_voit_pas_les_brouillons', async () => {
    await seed({}, 'agent-1');

    renderOffline(DRAFTS, 'agent-2');

    expect(await screen.findByText('Aucun brouillon sur cet appareil.')).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Brouillons' })).toBeInTheDocument();
  });

  it('un_brouillon_a_corriger_montre_les_erreurs_a_la_reprise', async () => {
    await prime(server);
    const draft = await seed({
      status: 'INVALID',
      draft: { ...emptyDraft('2026-01-15'), productCode: 'AUTO-PART-GN', versionNumber: '0.1', plan: 'TIERS' },
      errors: { '/effectiveDate': 'La date d’effet ne peut pas précéder aujourd’hui.', '': 'Saisie refusée.' },
    });
    renderOffline(`${DRAFTS}/${draft.id}`);

    expect(await screen.findByText('À corriger : le serveur a refusé ce devis.')).toHaveAttribute('role', 'status');
    await userEvent.click(screen.getByRole('link', { name: 'Reprendre la saisie' }));

    expect(await screen.findByText('La date d’effet ne peut pas précéder aujourd’hui.')).toBeInTheDocument();
    expect(screen.getByText('Saisie refusée.')).toBeInTheDocument();
    expect(screen.getByLabelText('Date d’effet')).toHaveAttribute('aria-invalid', 'true');
  });

  it('une_piece_refusee_montre_son_motif', async () => {
    const draft = await seed({
      status: 'PARTIAL',
      quoteId: DRAFT.id,
      quoteNumber: 'DEV-2027-000001',
      pieces: [
        {
          id: crypto.randomUUID(),
          type: 'IDENTITY',
          fileName: 'cni.jpg',
          mimeType: 'image/jpeg',
          size: 2048,
          error: 'Photo floue : reprenez-la.',
        },
      ],
    });
    renderOffline(`${DRAFTS}/${draft.id}`);

    const pieces = within(await screen.findByRole('list', { name: 'Pièces gardées' }));
    expect(pieces.getByRole('listitem')).toHaveTextContent('Refusée : Photo floue : reprenez-la.');
    expect(screen.getByRole('link', { name: 'Voir le devis DEV-2027-000001' })).toBeInTheDocument();
    expect(screen.queryByRole('link', { name: 'Reprendre la saisie' })).not.toBeInTheDocument();
  });
});
