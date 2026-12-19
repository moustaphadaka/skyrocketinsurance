import type { Problem, StudioVersion, StudioVersionPage } from '@skyrocket/api-client';
import { studioVersion } from '@skyrocket/api-client/testing';
import { screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';
import { setupServer } from 'msw/node';
import { afterAll, afterEach, beforeAll, describe, expect, it } from 'vitest';
import { API, renderStudio } from './test-utils';

const server = setupServer();
beforeAll(() => server.listen({ onUnhandledFrame: 'error' }));
afterEach(() => server.resetHandlers());
afterAll(() => server.close());

const PRODUCTS = `${API}/api/v1/product-studio/products`;

function problem(status: number, code: string, title: string, detail?: string): Problem {
  return { type: `https://api.skyrocket.example/problems/${code.toLowerCase()}`, title, status, code, retryable: false, ...(detail ? { detail } : {}) };
}

function versionGet(version: StudioVersion) {
  return http.get(`${API}/api/v1/product-studio/products/${version.code}/versions/${version.number}`, () =>
    HttpResponse.json(version, { headers: { ETag: '"1"' } }),
  );
}

async function fillForm() {
  await userEvent.type(await screen.findByRole('textbox', { name: /Code du produit/ }), 'AUTO-TEST-GN');
  await userEvent.selectOptions(screen.getByRole('combobox', { name: 'Branche' }), 'AUTOMOBILE');
  await userEvent.selectOptions(screen.getByRole('combobox', { name: 'Pays' }), 'GN');
  await userEvent.type(screen.getByRole('textbox', { name: /Nom \(français\)/ }), 'Auto Test Guinée');
  await userEvent.type(screen.getByRole('textbox', { name: /Nom \(anglais\)/ }), 'Test Car Guinea');
  await userEvent.click(screen.getByRole('checkbox', { name: 'Porté par un assureur tiers' }));
}

describe('atelier : création de produit', () => {
  it('ouvre le formulaire depuis la liste quand le serveur propose la création', async () => {
    const page: StudioVersionPage = {
      items: [],
      nextCursor: null,
      _links: { self: { href: '/api/v1/product-studio/versions' } },
      _templates: {
        createProduct: { method: 'POST', target: '/api/v1/product-studio/products', title: 'Créer un produit', properties: [] },
      },
    };
    server.use(http.get(`${API}/api/v1/product-studio/versions`, () => HttpResponse.json(page)));
    renderStudio('fr', '/produits/atelier');

    await userEvent.click(await screen.findByRole('link', { name: 'Créer un produit' }));

    expect(await screen.findByRole('heading', { level: 1, name: 'Nouveau produit' })).toBeInTheDocument();
    expect(window.location.pathname).toBe('/produits/atelier/nouveau');
  });

  it('crée le produit avec une clé d’idempotence puis ouvre sa version 1.0', async () => {
    let sent: { key: string | null; body: unknown } | undefined;
    server.use(
      http.post(PRODUCTS, async ({ request }) => {
        sent = { key: request.headers.get('idempotency-key'), body: await request.json() };
        return HttpResponse.json(studioVersion(), { status: 201, headers: { ETag: '"1"' } });
      }),
      versionGet(studioVersion()),
    );
    renderStudio('fr', '/produits/atelier/nouveau');

    await fillForm();
    await userEvent.click(screen.getByRole('button', { name: 'Créer le produit' }));

    expect(await screen.findByRole('heading', { level: 1, name: 'Auto Test Guinée' })).toBeInTheDocument();
    expect(window.location.pathname).toBe('/produits/atelier/AUTO-TEST-GN/1.0');
    expect(sent?.key).toMatch(/^[0-9a-f-]{36}$/);
    expect(sent?.body).toEqual({
      code: 'AUTO-TEST-GN',
      lineOfBusiness: 'AUTOMOBILE',
      jurisdiction: 'GN',
      currency: 'GNF',
      name: { fr: 'Auto Test Guinée', en: 'Test Car Guinea' },
      thirdPartyCarrier: false,
    });
  });

  it('signale sous le champ code un produit qui existe déjà', async () => {
    server.use(
      http.post(PRODUCTS, () =>
        HttpResponse.json(
          problem(409, 'RESOURCE_ALREADY_EXISTS', 'Ressource existante', 'Le code produit AUTO-TEST-GN est déjà pris dans votre locataire.'),
          { status: 409, headers: { 'Content-Type': 'application/problem+json' } },
        ),
      ),
    );
    renderStudio('fr', '/produits/atelier/nouveau');

    await fillForm();
    await userEvent.click(screen.getByRole('button', { name: 'Créer le produit' }));

    const code = screen.getByRole('textbox', { name: /Code du produit/ });
    expect(await screen.findByText('Le code produit AUTO-TEST-GN est déjà pris dans votre locataire.')).toBeInTheDocument();
    expect(code).toHaveAccessibleDescription('Le code produit AUTO-TEST-GN est déjà pris dans votre locataire.');
    expect(code).toHaveAttribute('aria-invalid', 'true');
    expect(window.location.pathname).toBe('/produits/atelier/nouveau');
  });

  it('affiche chaque erreur de validation à côté de son champ', async () => {
    const invalid: Problem = {
      ...problem(400, 'VALIDATION_FAILED', 'Requête invalide'),
      errors: [{ pointer: '/name/fr', code: 'REQUIRED', message: 'Le nom en français est obligatoire.' }],
    };
    server.use(
      http.post(PRODUCTS, () =>
        HttpResponse.json(invalid, { status: 400, headers: { 'Content-Type': 'application/problem+json' } }),
      ),
    );
    renderStudio('fr', '/produits/atelier/nouveau');

    await fillForm();
    await userEvent.click(screen.getByRole('button', { name: 'Créer le produit' }));

    expect(await screen.findByText('Le nom en français est obligatoire.')).toBeInTheDocument();
    expect(screen.getByRole('textbox', { name: /Nom \(français\)/ })).toHaveAccessibleDescription(
      'Le nom en français est obligatoire.',
    );
  });

  it('propose la devise du pays choisi', async () => {
    renderStudio('fr', '/produits/atelier/nouveau');

    await userEvent.selectOptions(await screen.findByRole('combobox', { name: 'Pays' }), 'SN');

    expect(screen.getByRole('combobox', { name: 'Devise' })).toHaveValue('XOF');
  });
});

describe('atelier : nouvelle version', () => {
  it('ouvre une nouvelle version mineure à partir d’une version publiée', async () => {
    const published = studioVersion({ status: 'PUBLISHED', commercialStart: '2027-09-01' });
    const draft = studioVersion({ number: '1.1', status: 'DRAFT' });
    let sent: { key: string | null; body: unknown } | undefined;
    server.use(
      versionGet(published),
      versionGet(draft),
      http.post(`${PRODUCTS}/AUTO-TEST-GN/versions`, async ({ request }) => {
        sent = { key: request.headers.get('idempotency-key'), body: await request.json() };
        return HttpResponse.json(draft, { status: 201, headers: { ETag: '"1"' } });
      }),
    );
    renderStudio('fr', '/produits/atelier/AUTO-TEST-GN/1.0');

    await userEvent.click(await screen.findByRole('button', { name: 'Nouvelle version' }));
    const dialog = screen.getByRole('dialog', { name: 'Nouvelle version' });
    expect(within(dialog).getByRole('radio', { name: /Mineure/ })).toBeChecked();
    await userEvent.click(within(dialog).getByRole('button', { name: 'Créer la version' }));

    expect(await screen.findByText('AUTO-TEST-GN · version 1.1')).toBeInTheDocument();
    expect(window.location.pathname).toBe('/produits/atelier/AUTO-TEST-GN/1.1');
    expect(sent?.body).toEqual({ basedOn: '1.0', kind: 'MINOR' });
    expect(sent?.key).toMatch(/^[0-9a-f-]{36}$/);
  });

  it('explique pourquoi une nouvelle version est refusée', async () => {
    server.use(
      versionGet(studioVersion({ status: 'PUBLISHED' })),
      http.post(`${PRODUCTS}/AUTO-TEST-GN/versions`, () =>
        HttpResponse.json(
          problem(409, 'OPEN_VERSION_EXISTS', 'Version déjà ouverte', 'La version 1.1 de AUTO-TEST-GN est déjà en cours.'),
          { status: 409, headers: { 'Content-Type': 'application/problem+json' } },
        ),
      ),
    );
    renderStudio('fr', '/produits/atelier/AUTO-TEST-GN/1.0');

    await userEvent.click(await screen.findByRole('button', { name: 'Nouvelle version' }));
    const dialog = screen.getByRole('dialog', { name: 'Nouvelle version' });
    await userEvent.click(within(dialog).getByRole('radio', { name: /Majeure/ }));
    await userEvent.click(within(dialog).getByRole('button', { name: 'Créer la version' }));

    expect(await within(dialog).findByRole('alert')).toHaveTextContent('La version 1.1 de AUTO-TEST-GN est déjà en cours.');
  });

  it('ne propose pas de nouvelle version sur un brouillon', async () => {
    server.use(versionGet(studioVersion()));
    renderStudio('fr', '/produits/atelier/AUTO-TEST-GN/1.0');

    expect(await screen.findByRole('heading', { level: 1, name: 'Auto Test Guinée' })).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Nouvelle version' })).not.toBeInTheDocument();
  });
});
