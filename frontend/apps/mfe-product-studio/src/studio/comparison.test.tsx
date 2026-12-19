import type { RegressionReport, StudioVersionSummary } from '@skyrocket/api-client';
import { studioVersion } from '@skyrocket/api-client/testing';
import { screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';
import { setupServer } from 'msw/node';
import { afterAll, afterEach, beforeAll, describe, expect, it } from 'vitest';
import { API, packHandler, renderStudio, summary, VERSION_PATH } from './test-utils';

const server = setupServer(
  packHandler(),
  http.get(`${API}${VERSION_PATH}`, () => HttpResponse.json(studioVersion(), { headers: { ETag: '"3"' } })),
);
beforeAll(() => server.listen({ onUnhandledFrame: 'error' }));
afterEach(() => server.resetHandlers());
afterAll(() => server.close());

const PAGE = '/produits/atelier/AUTO-TEST-GN/1.0';

/** Espaces insécables des nombres formatés remplacés par des espaces simples. */
function text(element: Element): string {
  return (element.textContent ?? '').replace(/[\u00a0\u202f]/g, ' ');
}

function version(number: string, status: StudioVersionSummary['status']): StudioVersionSummary {
  return {
    ...summary('AUTO-TEST-GN', 'Auto Test Guinée', status),
    number,
    _links: { self: { href: `/api/v1/product-studio/products/AUTO-TEST-GN/versions/${number}` } },
  };
}

const REGRESSION: RegressionReport = {
  version: '1.0',
  against: '0.9',
  date: '2026-12-19',
  pack: { jurisdiction: 'GN', version: '2026.1', effectiveFrom: '2026-01-01' },
  summary: { cases: 3, unchanged: 1, increased: 1, decreased: 0, changed: 0, notComparable: 1, largestIncrease: '0.0889' },
  cases: [
    {
      code: 'TIERS_7CV',
      label: 'Tiers 7 CV',
      source: 'BOTH',
      status: 'UNCHANGED',
      version: { coverages: { RC: '115800' }, total: '115800' },
      against: { coverages: { RC: '115800' }, total: '115800' },
      gap: { total: '0', rate: '0.0000' },
      findings: [],
    },
    {
      code: 'TIERS_10CV',
      label: 'Tiers 10 CV',
      source: 'BOTH',
      status: 'INCREASED',
      version: { coverages: { RC: '163335' }, total: '163335', invoiceTotal: '189800' },
      against: { coverages: { RC: '150000' }, total: '150000', invoiceTotal: '174300' },
      gap: { total: '13335', rate: '0.0889', invoiceTotal: '15500' },
      findings: [],
    },
    {
      code: 'TOUS_RISQUES',
      source: 'AGAINST',
      status: 'NOT_COMPARABLE',
      against: { coverages: { RC: '180000' }, total: '180000' },
      findings: [{ pointer: '/pricing/tests/2', message: 'Version 1.0 : formule TOUS_RISQUES inconnue.' }],
    },
  ],
  findings: [],
};

/** Versions du produit et comparaison ; les numéros de référence demandés sont relevés dans `against`. */
function serve(versions: StudioVersionSummary[], against: string[] = []) {
  server.use(
    http.get(`${API}/api/v1/product-studio/versions`, ({ request }) => {
      expect(new URL(request.url).searchParams.get('product')).toBe('AUTO-TEST-GN');
      return HttpResponse.json({ items: versions, nextCursor: null, _links: { self: { href: '/' } }, _templates: {} });
    }),
    http.get(`${API}${VERSION_PATH}/regression`, ({ request }) => {
      const reference = new URL(request.url).searchParams.get('against') ?? '';
      against.push(reference);
      return HttpResponse.json({ ...REGRESSION, against: reference });
    }),
  );
}

async function openComparison() {
  renderStudio('fr', PAGE);
  await userEvent.click(await screen.findByRole('tab', { name: 'Comparaison' }));
}

describe('atelier : comparaison de versions (non-régression)', () => {
  it('compare par défaut avec la version publiée, et jamais avec elle-même', async () => {
    const against: string[] = [];
    serve([version('1.0', 'DRAFT'), version('0.9', 'PUBLISHED'), version('0.8', 'RETIRED')], against);

    await openComparison();

    const select = await screen.findByLabelText('Version de référence');
    expect(select).toHaveValue('0.9');
    expect(within(select).getAllByRole('option').map((option) => option.textContent)).toEqual([
      '0.9 — Publiée',
      '0.8 — Retirée',
    ]);
    expect(await screen.findByText(/1 inchangés, 1 en hausse, 0 en baisse, 0 modifiés, 1 non comparables/)).toBeInTheDocument();
    expect(against).toEqual(['0.9']);
  });

  it('montre l’écart de chaque cas, en montant et en pourcentage', async () => {
    serve([version('1.0', 'DRAFT'), version('0.9', 'PUBLISHED')]);

    await openComparison();

    const table = await screen.findByRole('table', { name: 'Écarts par cas' });
    const row = within(table).getByRole('row', { name: /TIERS_10CV/ });
    expect(text(row)).toContain('En hausse');
    expect(text(row)).toContain('150 000 FG');
    expect(text(row)).toContain('163 335 FG');
    expect(text(row)).toContain('+13 335 FG');
    expect(text(row)).toContain('+8,89 %');
    expect(text(row)).toContain('174 300 FG');
    expect(text(row)).toContain('189 800 FG');
    expect(text(screen.getByText(/Plus forte hausse/))).toContain('+8,89 %');
    expect(text(within(table).getByRole('row', { name: /TIERS_7CV/ }))).toContain('Inchangé');
  });

  it('donne le motif d’un cas non comparable', async () => {
    serve([version('1.0', 'DRAFT'), version('0.9', 'PUBLISHED')]);

    await openComparison();

    const table = await screen.findByRole('table', { name: 'Écarts par cas' });
    expect(text(within(table).getByRole('row', { name: /TOUS_RISQUES/ }))).toContain('Non comparable');
    expect(within(table).getByText('Version 1.0 : formule TOUS_RISQUES inconnue.')).toBeInTheDocument();
  });

  it('relance la comparaison quand on choisit une autre version de référence', async () => {
    const against: string[] = [];
    serve([version('1.0', 'DRAFT'), version('0.9', 'PUBLISHED'), version('0.8', 'RETIRED')], against);

    await openComparison();
    await screen.findByText(/1 inchangés/);
    await userEvent.selectOptions(screen.getByLabelText('Version de référence'), '0.8');

    await screen.findByText(/version 0\.8/);
    expect(against).toEqual(['0.9', '0.8']);
  });

  it('dit qu’il n’y a rien à comparer sans autre version', async () => {
    serve([version('1.0', 'DRAFT')]);

    await openComparison();

    expect(await screen.findByText('Aucune autre version de ce produit à comparer.')).toBeInTheDocument();
    expect(screen.queryByLabelText('Version de référence')).not.toBeInTheDocument();
  });
});
