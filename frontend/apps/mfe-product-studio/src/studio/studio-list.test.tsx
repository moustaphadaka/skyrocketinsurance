import type { StudioVersionPage } from '@skyrocket/api-client';
import { screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';
import { setupServer } from 'msw/node';
import { afterAll, afterEach, beforeAll, describe, expect, it } from 'vitest';
import { API, renderStudio, summary, template } from './test-utils';

const server = setupServer();
beforeAll(() => server.listen({ onUnhandledFrame: 'error' }));
afterEach(() => server.resetHandlers());
afterAll(() => server.close());

const PAGE: StudioVersionPage = {
  items: [
    summary('AUTO-PART-GN', 'Auto Particulier Guinée', 'PUBLISHED'),
    summary('AUTO-TEST-GN', 'Auto Test Guinée', 'SUBMITTED', {
      approveLegal: template('legal-review/approve', 'Donner le visa juridique'),
    }),
    summary('MRH-GN', 'Multirisque Habitation Guinée', 'REJECTED'),
  ],
  nextCursor: null,
  _links: { self: { href: '/api/v1/product-studio/versions' } },
  _templates: {},
};

function versionsApi() {
  return http.get(`${API}/api/v1/product-studio/versions`, () => HttpResponse.json(PAGE));
}

async function rows() {
  const table = await screen.findByRole('table');
  return within(table).getAllByRole('row').slice(1);
}

describe('atelier : liste des versions', () => {
  it('montre par défaut les seules versions qui attendent une action', async () => {
    server.use(versionsApi());
    renderStudio('fr', '/produits/atelier');

    expect(await screen.findByRole('heading', { level: 1, name: 'Atelier' })).toBeInTheDocument();
    expect(await screen.findByRole('button', { name: 'À traiter' })).toHaveAttribute('aria-pressed', 'true');
    const shown = await rows();
    expect(shown).toHaveLength(1);
    expect(shown[0]).toHaveTextContent('Auto Test Guinée');
    expect(shown[0]).toHaveTextContent('Soumise');
    expect(within(shown[0]!).getByRole('link', { name: 'Auto Test Guinée' })).toHaveAttribute(
      'href',
      '/produits/atelier/AUTO-TEST-GN/1.0',
    );
  });

  it('montre toutes les versions avec le filtre « Tout »', async () => {
    server.use(versionsApi());
    renderStudio('fr', '/produits/atelier');

    await rows();
    await userEvent.click(screen.getByRole('button', { name: 'Tout' }));

    const shown = await rows();
    expect(shown).toHaveLength(3);
    expect(shown[0]).toHaveTextContent('Publiée');
    expect(shown[1]).toHaveTextContent('Soumise');
    expect(shown[2]).toHaveTextContent('Rejetée');
  });

  it('passe d’un module à l’autre par les onglets Catalogue et Atelier', async () => {
    server.use(versionsApi());
    renderStudio('fr', '/produits/atelier');

    const nav = await screen.findByRole('navigation', { name: 'Usine à produits' });
    expect(within(nav).getByRole('link', { name: 'Atelier' })).toHaveAttribute('aria-current', 'page');
    expect(within(nav).getByRole('link', { name: 'Catalogue' })).toHaveAttribute('href', '/produits/catalogue');
  });

  it('parle anglais quand le shell est en anglais', async () => {
    server.use(versionsApi());
    renderStudio('en', '/produits/atelier');

    expect(await screen.findByRole('heading', { level: 1, name: 'Studio' })).toBeInTheDocument();
    await userEvent.click(await screen.findByRole('button', { name: 'All' }));
    const shown = await rows();
    expect(shown[0]).toHaveTextContent('Published');
    expect(shown[2]).toHaveTextContent('Rejected');
  });
});
