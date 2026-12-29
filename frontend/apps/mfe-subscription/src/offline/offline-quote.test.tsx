import { openVault } from '@skyrocket/offline';
import { screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';
import { setupServer } from 'msw/node';
import { afterAll, afterEach, beforeAll, describe, expect, it, vi } from 'vitest';
import { API, DIALLO } from '../clients/test-support';
import {
  drafts,
  fillQuote,
  goOffline,
  NEW_QUOTE,
  prime as primeWith,
  renderApp,
  serveOffer as serveOfferWith,
  useOfflineEnvironment,
} from './offline-test-support';

const server = setupServer();
beforeAll(() => server.listen({ onUnhandledFrame: 'error' }));
afterEach(() => server.resetHandlers());
afterAll(() => server.close());
useOfflineEnvironment();

const prime = () => primeWith(server);
const serveOffer = () => serveOfferWith(server);
const cutNetwork = () => goOffline(server);

describe('brouillon de devis hors ligne', () => {
  it('hors_ligne_le_devis_est_garde_sur_l_appareil', async () => {
    await prime();
    cutNetwork();
    renderApp(NEW_QUOTE, true);

    await fillQuote();
    await userEvent.click(screen.getByRole('button', { name: 'Enregistrer' }));

    expect(await screen.findByRole('heading', { level: 1, name: 'Brouillon de devis' })).toBeInTheDocument();
    expect(screen.getByRole('status')).toHaveTextContent('Gardé sur cet appareil : le devis partira au retour du réseau.');
    const summary = within(screen.getByRole('region', { name: 'Saisie' }));
    expect(summary.getByText('Mamadou DIALLO')).toBeInTheDocument();
    expect(summary.getByText('Auto Particulier Guinée')).toBeInTheDocument();
    const [saved, ...others] = await drafts();
    expect(others).toEqual([]);
    expect(saved).toMatchObject({
      partyId: DIALLO.id,
      partyName: 'Mamadou DIALLO',
      productName: 'Auto Particulier Guinée',
      status: 'PENDING',
      errors: {},
      draft: {
        productCode: 'AUTO-PART-GN',
        versionNumber: '0.1',
        plan: 'TIERS',
        inputs: { puissanceFiscale: '7', energie: 'ESSENCE', zone: 'CONAKRY', valeurVenale: '5 000 000', antivol: false },
        effectiveDate: '2027-01-15',
      },
    });
    expect(Date.now() - Date.parse(saved!.capturedAt)).toBeLessThan(60_000);
    expect(window.location.pathname).toBe(`/souscription/brouillons/${saved!.id}`);
  });

  it('une_panne_reseau_a_l_envoi_garde_le_brouillon', async () => {
    serveOffer();
    renderApp(NEW_QUOTE);
    await fillQuote();
    // Le navigateur se croit en ligne, mais la requête n'aboutit pas.
    server.use(http.post(`${API}/api/v1/quotes`, () => HttpResponse.error()));
    await userEvent.click(screen.getByRole('button', { name: 'Enregistrer' }));

    expect(await screen.findByRole('heading', { level: 1, name: 'Brouillon de devis' })).toBeInTheDocument();
    expect(screen.getByRole('status')).toHaveTextContent('Gardé sur cet appareil');
    expect(await drafts()).toHaveLength(1);
  });

  it('un_refus_du_serveur_ne_garde_pas_de_brouillon', async () => {
    serveOffer();
    renderApp(NEW_QUOTE);
    await fillQuote();
    server.use(
      http.post(`${API}/api/v1/quotes`, () =>
        HttpResponse.json(
          { type: 'about:blank', title: 'Invalide', status: 400, code: 'VALIDATION_FAILED', detail: 'Invalide', retryable: false,
            errors: [{ pointer: '/effectiveDate', code: 'IN_THE_PAST', message: 'La date d’effet ne peut pas précéder aujourd’hui.' }] },
          { status: 400, headers: { 'Content-Type': 'application/problem+json' } },
        ),
      ),
    );
    await userEvent.click(screen.getByRole('button', { name: 'Enregistrer' }));

    expect(await screen.findByText('La date d’effet ne peut pas précéder aujourd’hui.')).toBeInTheDocument();
    expect(await drafts()).toEqual([]);
  });

  it('hors_ligne_le_formulaire_se_remplit_depuis_l_offre_gardee', async () => {
    await prime();
    cutNetwork();
    renderApp(NEW_QUOTE, true);

    expect(await screen.findByLabelText('Produit')).toHaveValue('AUTO-PART-GN 0.1');
    expect(await screen.findByText(/Mamadou DIALLO/)).toBeInTheDocument();
    expect(await screen.findByLabelText('Zone de circulation')).toBeInTheDocument();
  });

  it('sans_offre_gardee_le_formulaire_le_dit', async () => {
    cutNetwork();
    renderApp(NEW_QUOTE, true);

    expect(await screen.findByRole('alert')).toHaveTextContent(
      'Ce produit n’a pas encore été ouvert en ligne sur cet appareil : connectez-vous une fois pour pouvoir le saisir hors ligne.',
    );
    expect(screen.queryByRole('button', { name: 'Enregistrer' })).not.toBeInTheDocument();
  });

  it('les_erreurs_de_saisie_bloquent_aussi_hors_ligne', async () => {
    await prime();
    cutNetwork();
    renderApp(NEW_QUOTE, true);

    await userEvent.type(await screen.findByLabelText('Puissance fiscale'), 'sept');
    await userEvent.click(screen.getByRole('button', { name: 'Enregistrer' }));

    expect(await screen.findByText('Corrigez les champs signalés.')).toBeInTheDocument();
    expect(screen.getByLabelText('Puissance fiscale')).toHaveAttribute('aria-invalid', 'true');
    expect(screen.queryByRole('heading', { level: 1, name: 'Brouillon de devis' })).not.toBeInTheDocument();
    expect(await drafts()).toEqual([]);
  });
});

describe('client gardé sur l’appareil', () => {
  it('la_fiche_ouverte_en_ligne_garde_le_client', async () => {
    const empty = { items: [], nextCursor: null, _links: { self: { href: '/x' } } };
    server.use(
      http.get(`${API}/api/v1/parties/${DIALLO.id}`, () => HttpResponse.json(DIALLO, { headers: { ETag: '"0"' } })),
      http.get(`${API}/api/v1/quotes`, () => HttpResponse.json(empty)),
      http.get(`${API}/api/v1/policies`, () => HttpResponse.json(empty)),
      http.get(`${API}/api/v1/parties/:id/messages`, () => HttpResponse.json(empty)),
    );
    renderApp(`/souscription/clients/${DIALLO.id}`);
    expect(await screen.findByRole('heading', { level: 1, name: 'Mamadou DIALLO' })).toBeInTheDocument();

    const vault = await openVault('agent-1');
    await vi.waitFor(async () =>
      expect(await vault.get<{ party: { displayName: string } }>('cache', `party:${DIALLO.id}`)).toMatchObject({
        party: { displayName: 'Mamadou DIALLO' },
      }),
    );
  });
});
