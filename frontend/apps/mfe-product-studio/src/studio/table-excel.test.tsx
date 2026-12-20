import {
  XLSX_MEDIA_TYPE,
  type Problem,
  type ProductDefinition,
  type RegressionReport,
  type StudioVersion,
} from '@skyrocket/api-client';
import { studioVersion } from '@skyrocket/api-client/testing';
import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';
import { setupServer } from 'msw/node';
import { afterAll, afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';
import { API, draft, packHandler, renderStudio, summary, VERSION_PATH } from './test-utils';

const server = setupServer(packHandler());
beforeAll(() => server.listen({ onUnhandledFrame: 'error' }));
afterEach(() => {
  server.resetHandlers();
  vi.restoreAllMocks();
});
afterAll(() => server.close());

const PAGE = '/produits/atelier/AUTO-TEST-GN/1.0';
const TABLE_PATH = `${API}${VERSION_PATH}/pricing/tables/RC_BASE`;

const DEFINITION: ProductDefinition = {
  name: { fr: 'Auto Test Guinée', en: 'Test Car Guinea' },
  coverages: [{ code: 'RC', name: { fr: 'Responsabilité civile', en: 'Third-party liability' }, nature: 'LIABILITY' }],
  plans: [{ code: 'TIERS', name: { fr: 'Tiers', en: 'Third party' }, coverages: [{ coverageCode: 'RC', inclusion: 'INCLUDED' }] }],
  pricing: {
    variables: [
      { code: 'puissanceFiscale', label: { fr: 'Puissance fiscale', en: 'Fiscal horsepower' }, type: 'NUMBER' },
    ],
    tables: [
      {
        code: 'RC_BASE',
        label: { fr: 'Prime RC de base', en: 'Base liability premium' },
        hitPolicy: 'UNIQUE',
        inputs: ['puissanceFiscale'],
        rows: [
          { when: ['< 8'], result: '100000' },
          { when: ['>= 8'], result: '150000' },
        ],
      },
    ],
    coverages: [{ coverage: 'RC', steps: [{ type: 'TABLE', table: 'RC_BASE', into: 'premium' }] }],
    tests: [],
  },
};

/** Même définition, table importée de trois lignes. */
function imported(): StudioVersion {
  const definition = structuredClone(DEFINITION);
  definition.pricing!.tables![0]!.rows = [
    { when: ['< 5'], result: '90000' },
    { when: ['[5..8['], result: '100000' },
    { when: ['>= 8'], result: '150000' },
  ];
  return draft(definition);
}

/** Version servie (ETag "3") ; brouillon modifiable ou version publiée en lecture. */
function serve(version: StudioVersion) {
  server.use(
    http.get(`${API}${VERSION_PATH}`, () => HttpResponse.json(version, { headers: { ETag: '"3"' } })),
  );
}

async function openPricing() {
  renderStudio('fr', PAGE);
  await userEvent.click(await screen.findByRole('tab', { name: 'Tarification' }));
  return screen.findByRole('group', { name: 'Excel — table RC_BASE' });
}

function workbook(): File {
  return new File([new Uint8Array([80, 75, 3, 4])], 'RC_BASE.xlsx', { type: XLSX_MEDIA_TYPE });
}

describe('atelier : tables de décision en Excel', () => {
  beforeEach(() => {
    URL.createObjectURL = vi.fn(() => 'blob:classeur');
    URL.revokeObjectURL = vi.fn();
  });

  it('exporte une table vers Excel sous le nom du produit, de la version et de la table', async () => {
    serve(studioVersion({ definition: DEFINITION, status: 'PUBLISHED' }));
    let accept: string | null = null;
    server.use(
      http.get(TABLE_PATH, ({ request }) => {
        accept = request.headers.get('accept');
        return new HttpResponse(new Uint8Array([80, 75, 3, 4]), { headers: { 'Content-Type': XLSX_MEDIA_TYPE } });
      }),
    );
    const click = vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(function (this: HTMLAnchorElement) {
      expect(this.download).toBe('AUTO-TEST-GN-1.0-RC_BASE.xlsx');
      expect(this.href).toBe('blob:classeur');
    });

    const group = await openPricing();
    await userEvent.click(within(group).getByRole('button', { name: 'Exporter vers Excel' }));

    await waitFor(() => expect(click).toHaveBeenCalledTimes(1));
    expect(accept).toBe(XLSX_MEDIA_TYPE);
    expect(URL.createObjectURL).toHaveBeenCalledTimes(1);
    expect(URL.revokeObjectURL).toHaveBeenCalledWith('blob:classeur');
  });

  it('ne propose l’import qu’à qui peut modifier la définition', async () => {
    serve(studioVersion({ definition: DEFINITION, status: 'PUBLISHED' }));

    const group = await openPricing();

    expect(within(group).getByRole('button', { name: 'Exporter vers Excel' })).toBeInTheDocument();
    expect(within(group).queryByLabelText('Classeur Excel de la table RC_BASE')).not.toBeInTheDocument();
  });

  it('importe un classeur avec If-Match et annonce le nombre de lignes', async () => {
    let current = draft(DEFINITION);
    server.use(
      http.get(`${API}${VERSION_PATH}`, () => HttpResponse.json(current, { headers: { ETag: '"3"' } })),
      http.get(`${API}${VERSION_PATH}/checks`, () => HttpResponse.json({ passed: true, checks: [] })),
    );
    let ifMatch: string | null = null;
    let contentType: string | null = null;
    server.use(
      http.put(TABLE_PATH, ({ request }) => {
        ifMatch = request.headers.get('if-match');
        contentType = request.headers.get('content-type');
        current = imported();
        return HttpResponse.json(current, { headers: { ETag: '"4"' } });
      }),
    );

    const group = await openPricing();
    await userEvent.upload(within(group).getByLabelText('Classeur Excel de la table RC_BASE'), workbook());

    expect(await within(group).findByRole('status')).toHaveTextContent('Table RC_BASE importée : 3 lignes.');
    expect(ifMatch).toBe('"3"');
    expect(contentType).toBe(XLSX_MEDIA_TYPE);
    expect(await screen.findByText('[5..8[')).toBeInTheDocument();
  });

  it('recalcule la comparaison après un import', async () => {
    let current = draft(DEFINITION);
    let increased = 0;
    const report = (): RegressionReport => ({
      version: '1.0',
      against: '0.9',
      date: '2026-12-19',
      summary: { cases: 2, unchanged: 2 - increased, increased, decreased: 0, changed: 0, notComparable: 0 },
      cases: [],
      findings: [],
    });
    server.use(
      http.get(`${API}${VERSION_PATH}`, () => HttpResponse.json(current, { headers: { ETag: '"3"' } })),
      http.get(`${API}${VERSION_PATH}/checks`, () => HttpResponse.json({ passed: true, checks: [] })),
      http.get(`${API}/api/v1/product-studio/versions`, () =>
        HttpResponse.json({
          items: [{ ...summary('AUTO-TEST-GN', 'Auto Test Guinée', 'PUBLISHED'), number: '0.9' }],
          nextCursor: null,
          _links: { self: { href: '/' } },
          _templates: {},
        }),
      ),
      http.get(`${API}${VERSION_PATH}/regression`, () => HttpResponse.json(report())),
      http.put(TABLE_PATH, () => {
        current = imported();
        increased = 1;
        return HttpResponse.json(current, { headers: { ETag: '"4"' } });
      }),
    );

    renderStudio('fr', PAGE);
    await userEvent.click(await screen.findByRole('tab', { name: 'Comparaison' }));
    expect(await screen.findByText(/2 inchangés, 0 en hausse/)).toBeInTheDocument();
    await userEvent.click(screen.getByRole('tab', { name: 'Tarification' }));
    const group = await screen.findByRole('group', { name: 'Excel — table RC_BASE' });
    await userEvent.upload(within(group).getByLabelText('Classeur Excel de la table RC_BASE'), workbook());
    await within(group).findByRole('status');
    await userEvent.click(screen.getByRole('tab', { name: 'Comparaison' }));

    expect(await screen.findByText(/1 inchangés, 1 en hausse/)).toBeInTheDocument();
  });

  it('montre les cellules en cause quand le classeur est refusé', async () => {
    serve(draft(DEFINITION));
    const refused: Problem = {
      type: 'https://api.skyrocket.example/problems/validation-failed',
      title: 'Requête invalide',
      status: 400,
      code: 'VALIDATION_FAILED',
      retryable: false,
      errors: [
        {
          pointer: '/workbook/0/B3',
          code: 'REQUIRED',
          message: 'Feuille « RC_BASE », cellule B3 : cellule vide : écrivez « - » pour accepter toute valeur.',
        },
      ],
    };
    server.use(
      http.put(TABLE_PATH, () =>
        HttpResponse.json(refused, { status: 400, headers: { 'Content-Type': 'application/problem+json' } }),
      ),
    );

    const group = await openPricing();
    await userEvent.upload(within(group).getByLabelText('Classeur Excel de la table RC_BASE'), workbook());

    const alert = await within(group).findByRole('alert');
    expect(alert).toHaveTextContent('Le classeur n’a pas été importé.');
    expect(alert).toHaveTextContent('Feuille « RC_BASE », cellule B3 : cellule vide');
  });

  it('signale une version modifiée entre-temps (412)', async () => {
    serve(draft(DEFINITION));
    const stale: Problem = {
      type: 'https://api.skyrocket.example/problems/precondition-failed',
      title: 'Ressource modifiée entre-temps',
      status: 412,
      code: 'PRECONDITION_FAILED',
      retryable: false,
    };
    server.use(
      http.put(TABLE_PATH, () =>
        HttpResponse.json(stale, { status: 412, headers: { 'Content-Type': 'application/problem+json' } }),
      ),
    );

    const group = await openPricing();
    await userEvent.upload(within(group).getByLabelText('Classeur Excel de la table RC_BASE'), workbook());

    expect(await screen.findByText('La version a changé, rechargez-la.')).toBeInTheDocument();
  });
});
