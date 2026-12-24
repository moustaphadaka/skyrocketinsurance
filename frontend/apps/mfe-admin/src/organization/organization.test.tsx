import type { Brand, LegalEntity, Organization } from '@skyrocket/api-client';
import { screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';
import { setupServer } from 'msw/node';
import { afterAll, afterEach, beforeAll, describe, expect, it } from 'vitest';
import { API, page, problem, renderAdmin } from '../test-support';

const server = setupServer();
beforeAll(() => server.listen({ onUnhandledFrame: 'error' }));
afterEach(() => server.resetHandlers());
afterAll(() => server.close());

const ENTITIES: LegalEntity[] = [
  { code: 'PORTEUR-GN', name: 'Assureur porteur Guinée (fictif)', country: 'GN', currency: 'GNF', role: 'CARRIER' },
  { code: 'SKYROCKET-GN', name: 'SkyRocket Guinée', country: 'GN', currency: 'GNF', role: 'DISTRIBUTOR' },
];

function organization(code: string, name: string, kind: Organization['kind'], legalEntity: string, parent: string | null, depth: number): Organization {
  return {
    code,
    name,
    kind,
    legalEntity,
    ...(parent ? { parent } : {}),
    status: 'ACTIVE',
    depth,
    version: 1,
    _links: { self: { href: `/api/v1/organizations/${code}` } },
  };
}

const TREE: Organization[] = [
  organization('PORTEUR-SIEGE', 'Siège du porteur', 'HEAD_OFFICE', 'PORTEUR-GN', null, 0),
  organization('SIEGE', 'Siège SkyRocket Guinée', 'HEAD_OFFICE', 'SKYROCKET-GN', null, 0),
  organization('AG-KALOUM', 'Agence générale de Kaloum', 'GENERAL_AGENT', 'SKYROCKET-GN', 'SIEGE', 1),
  organization('PV-MADINA', 'Point de vente de Madina', 'POINT_OF_SALE', 'SKYROCKET-GN', 'AG-KALOUM', 2),
];

function organizationApi(tree: Organization[] = TREE) {
  return [
    http.get(`${API}/api/v1/legal-entities`, () => HttpResponse.json(page(ENTITIES))),
    http.get(`${API}/api/v1/organizations`, () => HttpResponse.json(page(tree))),
  ];
}

describe('organisation', () => {
  it('l_arbre_montre_les_organisations_par_entite_et_par_niveau', async () => {
    server.use(...organizationApi());
    renderAdmin('/administration/organisation');

    expect(await screen.findByRole('heading', { level: 1, name: 'Organisation' })).toBeInTheDocument();
    const distributor = screen.getByRole('region', { name: 'SkyRocket Guinée' });
    expect(distributor).toHaveTextContent('Distributeur · GN · GNF');
    const items = within(within(distributor).getByRole('tree')).getAllByRole('treeitem');
    expect(items.map((item) => item.getAttribute('aria-level'))).toEqual(['1', '2', '3']);
    expect(items[1]).toHaveTextContent('Agence générale de Kaloum');
    expect(items[1]).toHaveTextContent('Agent général');
    const carrier = screen.getByRole('region', { name: 'Assureur porteur Guinée (fictif)' });
    expect(within(carrier).getAllByRole('treeitem')).toHaveLength(1);
    expect(carrier).toHaveTextContent('Porteur de risque');
  });

  it('creer_une_organisation_l_ajoute_a_l_arbre', async () => {
    let sent: unknown;
    let key: string | null = null;
    let tree = TREE;
    server.use(
      http.get(`${API}/api/v1/legal-entities`, () => HttpResponse.json(page(ENTITIES))),
      http.get(`${API}/api/v1/organizations`, () => HttpResponse.json(page(tree))),
      http.post(`${API}/api/v1/organizations`, async ({ request }) => {
        sent = await request.json();
        key = request.headers.get('Idempotency-Key');
        const created = organization('AG-MATOTO', 'Agence de Matoto', 'AGENCY', 'SKYROCKET-GN', 'SIEGE', 1);
        tree = [...TREE.slice(0, 3), created, TREE[3]!];
        return HttpResponse.json(created, { status: 201, headers: { ETag: '"1"' } });
      }),
    );
    renderAdmin('/administration/organisation');
    await screen.findByText('Agence générale de Kaloum');

    await userEvent.click(screen.getByRole('button', { name: 'Nouvelle organisation' }));
    const form = screen.getByRole('form', { name: 'Nouvelle organisation' });
    await userEvent.type(within(form).getByRole('textbox', { name: 'Code' }), 'AG-MATOTO');
    await userEvent.type(within(form).getByRole('textbox', { name: 'Nom' }), 'Agence de Matoto');
    await userEvent.selectOptions(within(form).getByRole('combobox', { name: 'Type' }), 'AGENCY');
    await userEvent.selectOptions(within(form).getByRole('combobox', { name: 'Entité légale' }), 'SKYROCKET-GN');
    await userEvent.selectOptions(within(form).getByRole('combobox', { name: 'Parent' }), 'SIEGE');
    await userEvent.click(within(form).getByRole('button', { name: 'Créer' }));

    expect(await screen.findByText('Agence de Matoto')).toBeInTheDocument();
    expect(sent).toEqual({ code: 'AG-MATOTO', name: 'Agence de Matoto', kind: 'AGENCY', legalEntity: 'SKYROCKET-GN', parent: 'SIEGE' });
    expect(key).toBeTruthy();
    expect(screen.queryByRole('form', { name: 'Nouvelle organisation' })).not.toBeInTheDocument();
  });

  it('une_erreur_sur_le_parent_s_affiche_sous_le_champ', async () => {
    let ifMatch: string | null = null;
    server.use(
      ...organizationApi(),
      http.put(`${API}/api/v1/organizations/AG-KALOUM`, ({ request }) => {
        ifMatch = request.headers.get('If-Match');
        return problem(400, 'VALIDATION_FAILED', [
          { pointer: '/parent', code: 'CYCLE', message: 'PV-MADINA est un descendant de AG-KALOUM : choisissez un autre parent.' },
        ]);
      }),
    );
    renderAdmin('/administration/organisation');
    await screen.findByText('Agence générale de Kaloum');

    await userEvent.click(screen.getByRole('button', { name: 'Modifier Agence générale de Kaloum' }));
    const form = screen.getByRole('form', { name: 'Modifier Agence générale de Kaloum' });
    await userEvent.selectOptions(within(form).getByRole('combobox', { name: 'Parent' }), 'PV-MADINA');
    await userEvent.click(within(form).getByRole('button', { name: 'Enregistrer' }));

    const parent = within(form).getByRole('combobox', { name: 'Parent' });
    await expect.poll(() => parent.getAttribute('aria-invalid')).toBe('true');
    expect(parent).toHaveAccessibleDescription('PV-MADINA est un descendant de AG-KALOUM : choisissez un autre parent.');
    expect(ifMatch).toBe('"1"');
  });

  it('la_marque_se_modifie_avec_apercu', async () => {
    let sent: unknown;
    let ifMatch: string | null = null;
    const brand: Brand = { displayName: 'SkyRocket Guinée', primaryColor: '#0B3D91', version: 0 };
    server.use(
      http.get(`${API}/api/v1/brand`, () => HttpResponse.json(brand, { headers: { ETag: '"0"' } })),
      http.put(`${API}/api/v1/brand`, async ({ request }) => {
        sent = await request.json();
        ifMatch = request.headers.get('If-Match');
        return HttpResponse.json({ ...(sent as Brand), version: 1 }, { headers: { ETag: '"1"' } });
      }),
    );
    renderAdmin('/administration/marque');

    const name = await screen.findByRole('textbox', { name: 'Nom affiché' });
    await userEvent.clear(name);
    await userEvent.type(name, 'SkyRocket Assurances');
    const color = screen.getByRole('textbox', { name: 'Couleur principale' });
    await userEvent.clear(color);
    await userEvent.type(color, '#C2410C');

    const preview = screen.getByRole('figure', { name: 'Aperçu' });
    expect(preview).toHaveTextContent('SkyRocket Assurances');
    expect(within(preview).getByTestId('brand-swatch')).toHaveStyle({ backgroundColor: '#C2410C' });

    await userEvent.click(screen.getByRole('button', { name: 'Enregistrer la marque' }));

    expect(await screen.findByRole('status')).toHaveTextContent('Marque enregistrée.');
    expect(sent).toEqual({ displayName: 'SkyRocket Assurances', primaryColor: '#C2410C' });
    expect(ifMatch).toBe('"0"');
  });
});
