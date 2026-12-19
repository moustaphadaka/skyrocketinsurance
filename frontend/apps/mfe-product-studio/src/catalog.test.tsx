import type { CatalogProduct, CatalogProductPage, Problem } from '@skyrocket/api-client';
import type { Locale } from '@skyrocket/i18n';
import { render, screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';
import { setupServer } from 'msw/node';
import { afterAll, afterEach, beforeAll, describe, expect, it } from 'vitest';
import App from './App';

const API = 'http://api.test';
const server = setupServer();
beforeAll(() => server.listen({ onUnhandledFrame: 'error' }));
afterEach(() => server.resetHandlers());
afterAll(() => server.close());

function product(code: string, fr: string, en: string, lineOfBusiness: string): CatalogProduct & { names: Record<Locale, string> } {
  return {
    code,
    name: fr,
    names: { fr, en },
    lineOfBusiness,
    jurisdiction: 'GN',
    currentVersion: { number: '0.1', status: 'PUBLISHED', commercialStart: '2027-09-01' },
    _links: { version: { href: `/api/v1/catalog/products/${code}/versions/0.1` } },
  };
}

const PRODUCTS = [
  product('AUTO-PART-GN', 'Auto Particulier Guinée', 'Private Car Guinea', 'AUTOMOBILE'),
  product('DEUX-TROIS-ROUES-GN', 'Deux et trois roues Guinée', 'Two- and Three-Wheelers Guinea', 'DEUX_TROIS_ROUES'),
  product('MRH-GN', 'Multirisque Habitation Guinée', 'Home Insurance Guinea', 'HABITATION'),
];

/** Catalogue servi comme le ferait l'API : nom selon Accept-Language, pages de deux produits. */
function catalogApi(pageSize = 50) {
  return http.get(`${API}/api/v1/catalog/products`, ({ request }) => {
    const locale: Locale = request.headers.get('accept-language') === 'en' ? 'en' : 'fr';
    const cursor = new URL(request.url).searchParams.get('cursor');
    const start = cursor ? Number(atob(cursor)) : 0;
    const items = PRODUCTS.slice(start, start + pageSize).map(({ names, ...item }) => ({ ...item, name: names[locale] }));
    const next = start + pageSize < PRODUCTS.length ? btoa(String(start + pageSize)) : null;
    const page: CatalogProductPage = { items, nextCursor: next, _links: { self: { href: '/api/v1/catalog/products' } } };
    return HttpResponse.json(page, { headers: { 'Content-Language': locale } });
  });
}

function renderStudio(locale: Locale = 'fr', path = '/produits/catalogue') {
  window.history.replaceState(null, '', path);
  render(<App apiBaseUrl={API} locale={locale} getAccessToken={async () => 'jeton'} basePath="/produits" />);
}

describe('catalogue publié', () => {
  it('affiche les trois produits publiés du locataire', async () => {
    server.use(catalogApi());
    renderStudio();

    expect(await screen.findByRole('heading', { level: 1, name: 'Catalogue publié' })).toBeInTheDocument();
    const table = await screen.findByRole('table');
    const rows = within(table).getAllByRole('row').slice(1);
    expect(rows).toHaveLength(3);
    expect(rows[0]).toHaveTextContent('Auto Particulier Guinée');
    expect(rows[0]).toHaveTextContent('AUTO-PART-GN');
    expect(rows[0]).toHaveTextContent('Automobile');
    expect(rows[0]).toHaveTextContent('Publiée');
    expect(rows[0]).toHaveTextContent('1 sept. 2027');
    expect(rows[1]).toHaveTextContent('Deux et trois roues');
    expect(rows[2]).toHaveTextContent('Habitation');
  });

  it('charge la page suivante à la demande', async () => {
    server.use(catalogApi(2));
    renderStudio();

    const table = await screen.findByRole('table');
    expect(within(table).getAllByRole('row')).toHaveLength(3);
    await userEvent.click(screen.getByRole('button', { name: 'Afficher plus' }));

    expect(await within(table).findByText('Multirisque Habitation Guinée')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Afficher plus' })).not.toBeInTheDocument();
  });

  it('affiche le message du problème renvoyé par l’API', async () => {
    const problem: Problem = {
      type: 'https://api.skyrocket.example/problems/tenant-context-missing',
      title: 'Locataire inconnu',
      status: 403,
      detail: 'Le jeton d’accès ne porte pas de locataire valide (revendication tenant_id).',
      code: 'TENANT_CONTEXT_MISSING',
      retryable: false,
    };
    server.use(
      http.get(`${API}/api/v1/catalog/products`, () =>
        HttpResponse.json(problem, { status: 403, headers: { 'Content-Type': 'application/problem+json' } }),
      ),
    );
    renderStudio();

    const alert = await screen.findByRole('alert');
    expect(alert).toHaveTextContent('Locataire inconnu');
    expect(alert).toHaveTextContent('revendication tenant_id');
  });

  it('parle anglais quand le shell est en anglais', async () => {
    server.use(catalogApi());
    renderStudio('en');

    expect(await screen.findByRole('heading', { level: 1, name: 'Published catalogue' })).toBeInTheDocument();
    const table = await screen.findByRole('table');
    expect(within(table).getByRole('columnheader', { name: 'Product' })).toBeInTheDocument();
    const firstRow = within(table).getAllByRole('row')[1];
    expect(firstRow).toHaveTextContent('Private Car Guinea');
    expect(firstRow).toHaveTextContent('Motor');
    expect(firstRow).toHaveTextContent('Published');
    expect(firstRow).toHaveTextContent('Sep 1, 2027');
  });

  it('ouvre le catalogue à la racine du module', async () => {
    server.use(catalogApi());
    renderStudio('fr', '/produits');
    expect(await screen.findByRole('heading', { level: 1, name: 'Catalogue publié' })).toBeInTheDocument();
    expect(window.location.pathname).toBe('/produits/catalogue');
  });

  it('suit les navigations annoncées par le shell', async () => {
    server.use(catalogApi());
    renderStudio('fr', '/produits/inconnu');
    expect(await screen.findByText('Page introuvable dans l’usine à produits.')).toBeInTheDocument();

    window.history.pushState(null, '', '/produits/catalogue');
    window.dispatchEvent(new PopStateEvent('popstate', { state: null }));

    expect(await screen.findByRole('heading', { level: 1, name: 'Catalogue publié' })).toBeInTheDocument();
  });
});
