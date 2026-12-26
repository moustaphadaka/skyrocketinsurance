import type { DocumentReview } from '@skyrocket/api-client';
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

const QUOTE = '0194e1c2-0000-7000-8000-0000000000a1';

function review(pieceId: string, extra: Partial<DocumentReview> = {}): DocumentReview {
  const self = `/api/v1/quotes/${QUOTE}/documents/${pieceId}`;
  return {
    pieceId,
    quoteId: QUOTE,
    quoteReference: 'DEV-2026-000001-1',
    partyName: 'DIALLO Mamadou',
    type: 'VEHICLE_REGISTRATION',
    label: 'Carte grise',
    status: 'TO_REVIEW',
    instruction: 'Le VIN lu ne correspond pas au devis : un agent vérifiera la carte grise.',
    uploadedAt: '2026-12-26T09:00:00Z',
    queuedAt: '2026-12-26T09:00:05Z',
    dueAt: '2026-12-29T09:00:05Z',
    overdue: false,
    _links: {
      self: { href: self },
      image: { href: `${self}/image` },
      review: { href: `/revue-pieces/devis/${QUOTE}/pieces/${pieceId}` },
    },
    ...extra,
  };
}

const LATE = review('0194e9d1-0000-7000-8000-0000000000b1', {
  type: 'IDENTITY',
  label: "Pièce d'identité",
  partyName: 'BAH Aïssatou',
  instruction: 'Le nom lu ne correspond pas au souscripteur.',
  dueAt: '2026-12-24T09:00:05Z',
  overdue: true,
});
const NEXT = review('0194e9d1-0000-7000-8000-0000000000b2');

function renderQueue(path = '/revue-pieces') {
  window.history.replaceState(null, '', path);
  render(<App apiBaseUrl={API} locale="fr" getAccessToken={async () => 'jeton'} basePath="/revue-pieces" roles={['UNDERWRITER']} />);
}

async function rows() {
  const table = await screen.findByRole('table', { name: 'Pièces à vérifier' });
  return within(table).getAllByRole('row').slice(1);
}

describe('file de revue', () => {
  it('la_file_liste_les_pieces_par_echeance', async () => {
    const queries: string[] = [];
    server.use(
      http.get(`${API}/api/v1/document-reviews`, ({ request }) => {
        queries.push(new URL(request.url).search);
        return HttpResponse.json({ items: [LATE, NEXT], nextCursor: null });
      }),
    );

    renderQueue();

    const [first, second] = await rows();
    expect(within(first!).getByRole('link', { name: "Pièce d'identité" })).toHaveAttribute(
      'href',
      `/revue-pieces/devis/${QUOTE}/pieces/${LATE.pieceId}`,
    );
    expect(first).toHaveTextContent('BAH Aïssatou');
    expect(first).toHaveTextContent('DEV-2026-000001-1');
    expect(first).toHaveTextContent('Le nom lu ne correspond pas au souscripteur.');
    expect(second).toHaveTextContent('Carte grise');
    expect(queries).toEqual(['?kind=REVIEW']);
  });

  it('une_piece_en_retard_porte_un_badge', async () => {
    server.use(http.get(`${API}/api/v1/document-reviews`, () => HttpResponse.json({ items: [LATE, NEXT], nextCursor: null })));

    renderQueue();

    const [first, second] = await rows();
    expect(within(first!).getByText('En retard')).toBeInTheDocument();
    expect(within(second!).queryByText('En retard')).not.toBeInTheDocument();
  });

  it('l_onglet_audit_lit_la_file_d_audit', async () => {
    const queries: string[] = [];
    const sampled = review('0194e9d1-0000-7000-8000-0000000000b3', { status: 'VALIDATED', label: "Pièce d'identité", type: 'IDENTITY' });
    delete sampled.instruction;
    server.use(
      http.get(`${API}/api/v1/document-reviews`, ({ request }) => {
        const search = new URL(request.url).search;
        queries.push(search);
        return HttpResponse.json({ items: search.includes('AUDIT') ? [sampled] : [NEXT], nextCursor: null });
      }),
    );

    renderQueue();
    await rows();
    await userEvent.click(screen.getByRole('tab', { name: 'Audit' }));

    const table = await screen.findByRole('table', { name: 'Validations à auditer' });
    expect(within(table).getAllByRole('row')).toHaveLength(2);
    expect(window.location.search).toBe('?file=audit');
    expect(queries).toEqual(['?kind=REVIEW', '?kind=AUDIT']);
  });

  it('une_file_vide_le_dit', async () => {
    server.use(http.get(`${API}/api/v1/document-reviews`, () => HttpResponse.json({ items: [], nextCursor: null })));

    renderQueue('/revue-pieces?file=audit');

    expect(await screen.findByText('Aucune validation à auditer.')).toBeInTheDocument();
    expect(screen.getByRole('tab', { name: 'Audit' })).toHaveAttribute('aria-selected', 'true');
  });
});
