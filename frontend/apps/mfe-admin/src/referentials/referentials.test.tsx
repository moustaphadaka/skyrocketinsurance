import type {
  Problem,
  Referential,
  ReferentialItem,
  ReferentialItemPage,
  ReferentialPage,
  ReferentialScope,
} from '@skyrocket/api-client';
import { render, screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';
import { setupServer } from 'msw/node';
import { afterAll, afterEach, beforeAll, describe, expect, it } from 'vitest';
import App from '../App';

const API = 'http://api.test';
const server = setupServer();
beforeAll(() => server.listen({ onUnhandledFrame: 'error' }));
afterEach(() => server.resetHandlers());
afterAll(() => server.close());

const DIVISIONS: Referential = {
  code: 'ADMIN_DIVISION',
  label: 'Découpage administratif',
  labels: { fr: 'Découpage administratif', en: 'Administrative divisions' },
  description: 'Régions, préfectures et communes.',
  parentList: 'ADMIN_DIVISION',
  hierarchical: true,
  attributes: [{ code: 'level', type: 'TEXT', label: 'Niveau', labels: { fr: 'Niveau', en: 'Level' }, required: true }],
  scopes: [
    {
      jurisdiction: 'GN',
      status: 'TO_VALIDATE',
      source: 'Découpage à vérifier auprès de l’Institut national de la statistique.',
      revision: 1,
      itemCount: 46,
    },
  ],
  _links: { self: { href: '/api/v1/referentials/ADMIN_DIVISION' } },
};

const DOCUMENTS: Referential = {
  code: 'DOCUMENT_TYPE',
  label: 'Types de pièces',
  labels: { fr: 'Types de pièces', en: 'Document types' },
  description: null,
  parentList: null,
  hierarchical: false,
  attributes: [],
  scopes: [{ jurisdiction: '*', status: 'VALIDATED', source: null, revision: 3, itemCount: 6 }],
  _links: { self: { href: '/api/v1/referentials/DOCUMENT_TYPE' } },
};

function item(code: string, label: string, parent: string | null, level: string): ReferentialItem {
  return { code, parent, label, labels: { fr: label, en: label }, attributes: { level }, validFrom: null, validTo: null };
}

const REGIONS = [item('R-BOKE', 'Boké', null, 'REGION'), item('R-CONAKRY', 'Conakry', null, 'REGION')];
const COMMUNES = ['Kaloum', 'Dixinn', 'Matam', 'Ratoma', 'Matoto'].map((name) =>
  item(`C-${name.toUpperCase()}`, name, 'R-CONAKRY', 'COMMUNE'),
);

function page<T>(items: T[]): { items: T[]; nextCursor: null; _links: { self: { href: string } } } {
  return { items, nextCursor: null, _links: { self: { href: '/' } } };
}

/** API des référentiels : listes, détail et éléments filtrés comme le ferait le serveur. */
function referentialsApi() {
  return [
    http.get(`${API}/api/v1/referentials`, () => HttpResponse.json<ReferentialPage>(page([DIVISIONS, DOCUMENTS]))),
    http.get(`${API}/api/v1/referentials/ADMIN_DIVISION`, () => HttpResponse.json(DIVISIONS)),
    http.get(`${API}/api/v1/referentials/ADMIN_DIVISION/items`, ({ request }) => {
      const query = new URL(request.url).searchParams;
      const all = [...REGIONS, ...COMMUNES];
      let items = all;
      if (query.get('q')) {
        const text = query.get('q')!.toLowerCase();
        items = all.filter((candidate) => candidate.label.toLowerCase().includes(text));
      } else if (query.get('parent')) {
        items = all.filter((candidate) => candidate.parent === query.get('parent'));
      } else if (query.get('roots') === 'true') {
        items = all.filter((candidate) => candidate.parent === null);
      }
      return HttpResponse.json<ReferentialItemPage>(page(items));
    }),
  ];
}

function renderAdmin(path: string, roles: string[] = ['PLATFORM_ADMIN']) {
  window.history.replaceState(null, '', path);
  render(
    <App apiBaseUrl={API} locale="fr" getAccessToken={async () => 'jeton'} basePath="/administration" roles={roles} />,
  );
}

function bodyRows(table: HTMLElement): HTMLElement[] {
  return within(table).getAllByRole('row').slice(1);
}

describe('référentiels', () => {
  it('liste les référentiels avec leurs juridictions et le statut « À valider »', async () => {
    server.use(...referentialsApi());
    renderAdmin('/administration/referentiels');

    expect(await screen.findByRole('heading', { level: 1, name: 'Référentiels' })).toBeInTheDocument();
    const rows = bodyRows(await screen.findByRole('table'));
    expect(rows).toHaveLength(2);
    expect(rows[0]).toHaveTextContent('Découpage administratif');
    expect(rows[0]).toHaveTextContent('GN');
    expect(rows[0]).toHaveTextContent('46 éléments');
    expect(rows[0]).toHaveTextContent('À valider');
    expect(rows[1]).toHaveTextContent('Toutes les juridictions');
    expect(rows[1]).toHaveTextContent('Validé');
    expect(within(rows[0]!).getByRole('link', { name: 'Découpage administratif' })).toHaveAttribute(
      'href',
      '/administration/referentiels/ADMIN_DIVISION',
    );
  });

  it('descend de la Guinée à Conakry puis à ses cinq communes', async () => {
    server.use(...referentialsApi());
    renderAdmin('/administration/referentiels/ADMIN_DIVISION');

    expect(await screen.findByRole('heading', { level: 1, name: 'Découpage administratif' })).toBeInTheDocument();
    expect(screen.getByRole('combobox', { name: 'Juridiction' })).toHaveValue('GN');
    expect(screen.getByRole('note')).toHaveTextContent('À valider');
    expect(screen.getByRole('note')).toHaveTextContent('Institut national de la statistique');
    const regions = bodyRows(await screen.findByRole('table', { name: 'Éléments' }));
    expect(regions.map((row) => within(row).getAllByRole('cell')[1]?.textContent)).toEqual(['Boké', 'Conakry']);

    await userEvent.click(screen.getByRole('button', { name: 'Voir les éléments rattachés à Conakry' }));

    const trail = screen.getByRole('navigation', { name: 'Fil d’Ariane' });
    expect(within(trail).getByText('Conakry')).toHaveAttribute('aria-current', 'location');
    expect(await screen.findByText('Kaloum')).toBeInTheDocument();
    const communes = bodyRows(screen.getByRole('table', { name: 'Éléments' }));
    expect(communes).toHaveLength(5);
    expect(communes[0]).toHaveTextContent('COMMUNE');

    await userEvent.click(within(trail).getByRole('button', { name: 'Racine' }));
    expect(await screen.findByText('Boké')).toBeInTheDocument();
  });

  it('cherche dans toute la liste, sans tenir compte du niveau', async () => {
    server.use(...referentialsApi());
    renderAdmin('/administration/referentiels/ADMIN_DIVISION');
    await screen.findByText('Boké');

    await userEvent.type(screen.getByRole('searchbox', { name: 'Rechercher' }), 'kal');

    expect(await screen.findByText('Kaloum')).toBeInTheDocument();
    expect(bodyRows(screen.getByRole('table', { name: 'Éléments' }))).toHaveLength(1);
  });

  it('propose l’import au seul administrateur de la plateforme, l’export à tous', async () => {
    server.use(...referentialsApi());
    renderAdmin('/administration/referentiels/ADMIN_DIVISION', ['TENANT_ADMIN']);
    await screen.findByText('Boké');

    expect(screen.getByRole('button', { name: 'Exporter (Excel)' })).toBeInTheDocument();
    expect(screen.queryByLabelText('Classeur à importer')).not.toBeInTheDocument();
  });

  it('liste les cellules d’un classeur refusé', async () => {
    const refused: Problem = {
      type: 'https://api.skyrocket.example/problems/validation-failed',
      title: 'Requête invalide',
      status: 400,
      code: 'VALIDATION_FAILED',
      retryable: false,
      errors: [
        {
          pointer: '/workbook/0/B12',
          code: 'UNKNOWN_PARENT',
          message: 'Feuille « Éléments », cellule B12 : le parent R-KINDYA n’existe pas dans ADMIN_DIVISION (GN).',
        },
      ],
    };
    server.use(
      ...referentialsApi(),
      http.put(`${API}/api/v1/referentials/ADMIN_DIVISION/workbook`, () =>
        HttpResponse.json(refused, { status: 400, headers: { 'Content-Type': 'application/problem+json' } }),
      ),
    );
    renderAdmin('/administration/referentiels/ADMIN_DIVISION');
    await screen.findByText('Boké');

    await userEvent.upload(screen.getByLabelText('Classeur à importer'), new File(['x'], 'decoupage.xlsx'));

    const alert = await screen.findByRole('alert');
    expect(alert).toHaveTextContent('Classeur refusé');
    expect(alert).toHaveTextContent('cellule B12 : le parent R-KINDYA');
  });

  it('annonce le nombre d’éléments importés et envoie la révision lue', async () => {
    let ifMatch: string | null = null;
    const replaced: ReferentialScope = { jurisdiction: 'GN', status: 'TO_VALIDATE', source: null, revision: 2, itemCount: 47 };
    server.use(
      ...referentialsApi(),
      http.put(`${API}/api/v1/referentials/ADMIN_DIVISION/workbook`, ({ request }) => {
        ifMatch = request.headers.get('if-match');
        return HttpResponse.json(replaced, { headers: { ETag: '"2"' } });
      }),
    );
    renderAdmin('/administration/referentiels/ADMIN_DIVISION');
    await screen.findByText('Boké');

    await userEvent.upload(screen.getByLabelText('Classeur à importer'), new File(['x'], 'decoupage.xlsx'));

    expect(await screen.findByRole('status')).toHaveTextContent('Import réussi : 47 éléments (révision 2).');
    expect(ifMatch).toBe('"1"');
  });
});
