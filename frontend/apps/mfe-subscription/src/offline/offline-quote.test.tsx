import { openVault } from '@skyrocket/offline';
import { render, screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { IDBFactory } from 'fake-indexeddb';
import { http, HttpResponse } from 'msw';
import { setupServer } from 'msw/node';
import { afterAll, afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';
import App from '../App';
import { API, DIALLO } from '../clients/test-support';
import { CATALOG, OFFER } from '../quotes/fixtures';
import type { OfflineDraft } from './drafts';

const server = setupServer();
beforeAll(() => server.listen({ onUnhandledFrame: 'error' }));
afterEach(() => server.resetHandlers());
afterAll(() => server.close());

let online = true;
beforeEach(() => {
  globalThis.indexedDB = new IDBFactory();
  online = true;
  vi.spyOn(navigator, 'onLine', 'get').mockImplementation(() => online);
});

const NEW_QUOTE = `/souscription/devis/nouveau?client=${DIALLO.id}`;

function renderApp(path: string, offline = false) {
  window.history.replaceState(null, '', path);
  return render(
    <App
      apiBaseUrl={API}
      locale="fr"
      getAccessToken={async () => (offline ? undefined : 'jeton')}
      basePath="/souscription"
      roles={['UNDERWRITER']}
      userId="agent-1"
      offline={offline}
    />,
  );
}

function serveOffer() {
  server.use(
    http.get(`${API}/api/v1/catalog/products`, () => HttpResponse.json(CATALOG)),
    http.get(`${API}/api/v1/catalog/products/AUTO-PART-GN/versions/0.1/offer`, () => HttpResponse.json(OFFER)),
    http.get(`${API}/api/v1/parties/${DIALLO.id}`, () => HttpResponse.json(DIALLO, { headers: { ETag: '"0"' } })),
  );
}

/** Le réseau est coupé : toute requête échoue comme un fetch sans réseau. */
function cutNetwork() {
  online = false;
  server.use(http.all('*', () => HttpResponse.error()));
}

/** Ouvre une fois le formulaire en ligne : catalogue, offre et client sont gardés sur l'appareil. */
async function prime() {
  serveOffer();
  const view = renderApp(NEW_QUOTE);
  expect(await screen.findByLabelText('Puissance fiscale')).toBeInTheDocument();
  expect(await screen.findByText(/Mamadou DIALLO/)).toBeInTheDocument();
  view.unmount();
}

async function fillQuote() {
  await userEvent.type(await screen.findByLabelText('Puissance fiscale'), '7');
  await userEvent.selectOptions(screen.getByLabelText('Énergie'), 'ESSENCE');
  await userEvent.selectOptions(screen.getByLabelText('Zone de circulation'), 'CONAKRY');
  await userEvent.type(screen.getByLabelText('Valeur vénale'), '5 000 000');
  await userEvent.clear(screen.getByLabelText('Date d’effet'));
  await userEvent.type(screen.getByLabelText('Date d’effet'), '2027-01-15');
}

async function drafts(): Promise<OfflineDraft[]> {
  return (await (await openVault('agent-1')).list<OfflineDraft>('draft')).map(({ value }) => value);
}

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
