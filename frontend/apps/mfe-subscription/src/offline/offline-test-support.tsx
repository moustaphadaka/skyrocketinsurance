import { openVault } from '@skyrocket/offline';
import { render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { IDBFactory } from 'fake-indexeddb';
import { http, HttpResponse } from 'msw';
import type { SetupServer } from 'msw/node';
import { beforeEach, expect, vi } from 'vitest';
import App from '../App';
import { API, DIALLO } from '../clients/test-support';
import { CATALOG, OFFER } from '../quotes/fixtures';
import type { OfflineDraft } from './drafts';

export const NEW_QUOTE = `/souscription/devis/nouveau?client=${DIALLO.id}`;

let online = true;

/** IndexedDB neuve et navigateur en ligne avant chaque test ; goOffline() coupe le réseau. */
export function useOfflineEnvironment() {
  beforeEach(() => {
    globalThis.indexedDB = new IDBFactory();
    online = true;
    vi.spyOn(navigator, 'onLine', 'get').mockImplementation(() => online);
  });
}

export function renderApp(path: string, offline = false, userId = 'agent-1') {
  window.history.replaceState(null, '', path);
  return render(app(offline, userId));
}

/** La souscription telle que le shell la monte, en ligne ou en session hors ligne. */
export function app(offline: boolean, userId = 'agent-1') {
  return (
    <App
      apiBaseUrl={API}
      locale="fr"
      getAccessToken={async () => (offline ? undefined : 'jeton')}
      basePath="/souscription"
      roles={['UNDERWRITER']}
      userId={userId}
      offline={offline}
    />
  );
}

export function serveOffer(server: SetupServer) {
  server.use(
    http.get(`${API}/api/v1/catalog/products`, () => HttpResponse.json(CATALOG)),
    http.get(`${API}/api/v1/catalog/products/AUTO-PART-GN/versions/0.1/offer`, () => HttpResponse.json(OFFER)),
    http.get(`${API}/api/v1/parties/${DIALLO.id}`, () => HttpResponse.json(DIALLO, { headers: { ETag: '"0"' } })),
  );
}

/** Le réseau est coupé : le navigateur le sait, et toute requête échoue comme un fetch sans réseau. */
export function goOffline(server: SetupServer) {
  online = false;
  server.use(http.all('*', () => HttpResponse.error()));
}

/** Le réseau revient : le navigateur le dit, et les réponses factices sont à redéfinir. */
export function goOnline(server: SetupServer) {
  online = true;
  server.resetHandlers();
}

/** Ouvre une fois le formulaire en ligne : catalogue, offre et client sont gardés sur l'appareil. */
export async function prime(server: SetupServer) {
  serveOffer(server);
  const view = renderApp(NEW_QUOTE);
  expect(await screen.findByLabelText('Puissance fiscale')).toBeInTheDocument();
  expect(await screen.findByText(/Mamadou DIALLO/)).toBeInTheDocument();
  view.unmount();
}

export async function fillQuote() {
  await userEvent.type(await screen.findByLabelText('Puissance fiscale'), '7');
  await userEvent.selectOptions(screen.getByLabelText('Énergie'), 'ESSENCE');
  await userEvent.selectOptions(screen.getByLabelText('Zone de circulation'), 'CONAKRY');
  await userEvent.type(screen.getByLabelText('Valeur vénale'), '5 000 000');
  await userEvent.clear(screen.getByLabelText('Date d’effet'));
  await userEvent.type(screen.getByLabelText('Date d’effet'), '2027-01-15');
}

/** Saisit un devis hors ligne et l'enregistre : la page du brouillon s'ouvre. */
export async function keepDraftOffline(server: SetupServer) {
  await prime(server);
  goOffline(server);
  const view = renderApp(NEW_QUOTE, true);
  await fillQuote();
  await userEvent.click(screen.getByRole('button', { name: 'Enregistrer' }));
  expect(await screen.findByRole('heading', { level: 1, name: 'Brouillon de devis' })).toBeInTheDocument();
  return view;
}

export async function drafts(): Promise<OfflineDraft[]> {
  return (await (await openVault('agent-1')).list<OfflineDraft>('draft')).map(({ value }) => value);
}
