import type { QuoteSummary } from '@skyrocket/api-client';
import { screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';
import { setupServer } from 'msw/node';
import { afterAll, afterEach, beforeAll, describe, expect, it } from 'vitest';
import { API, DIALLO, renderSubscription } from '../clients/test-support';
import {
  DRAFT,
  ISSUED,
  noDocuments,
  OFFER,
  PRICED,
  text,
} from './fixtures';

const server = setupServer();
beforeAll(() => server.listen({ onUnhandledFrame: 'error' }));
afterEach(() => server.resetHandlers());
afterAll(() => server.close());

const R1 = `/api/v1/quotes/${DRAFT.id}`;
const R2_ID = '0194b2c3-0000-7000-8000-0000000000d2';

function summary(extra: Partial<QuoteSummary> = {}): QuoteSummary {
  return {
    id: DRAFT.id,
    number: 'DEV-2027-000001',
    revision: 1,
    reference: 'DEV-2027-000001 R1',
    status: 'PRICED',
    party: DRAFT.party,
    product: DRAFT.product,
    plan: 'TIERS',
    total: { amount: '157000', currency: 'GNF' },
    createdAt: '2027-01-09T09:40:00Z',
    createdBy: 'agent',
    _links: { self: { href: R1 } },
    ...extra,
  };
}

const ISSUED_SUMMARY = summary({
  id: '0194b2c3-0000-7000-8000-0000000000d3',
  number: 'DEV-2027-000002',
  reference: 'DEV-2027-000002 R1',
  status: 'ISSUED',
  validUntil: '2027-02-08',
  _links: { self: { href: '/api/v1/quotes/0194b2c3-0000-7000-8000-0000000000d3' } },
});

/** Page, historique et révisions d'un devis, servis vides sauf mention contraire. */
function serveQuote() {
  server.use(
    http.get(`${API}${R1}`, () => HttpResponse.json(PRICED, { headers: { ETag: '"1"' } })),
    http.get(`${API}/api/v1/catalog/products/AUTO-PART-GN/versions/0.1/offer`, () => HttpResponse.json(OFFER)),
    http.get(`${API}${R1}/history`, () => HttpResponse.json({ items: [], _links: { self: { href: `${R1}/history` } } })),
    http.get(`${API}${R1}/revisions`, () => HttpResponse.json({ items: [], _links: { self: { href: `${R1}/revisions` } } })),
    noDocuments,
  );
}

describe('liste et historique des devis', () => {
  it('le_filtre_propose_l_etat_accepte', async () => {
    const queries: string[] = [];
    server.use(
      http.get(`${API}/api/v1/quotes`, ({ request }) => {
        queries.push(new URL(request.url).searchParams.toString());
        return HttpResponse.json({
          items: [{ ...ISSUED_SUMMARY, status: 'ACCEPTED' }],
          nextCursor: null,
          _links: { self: { href: '/api/v1/quotes' } },
        });
      }),
    );

    renderSubscription('/souscription/devis');
    const table = await screen.findByRole('table', { name: 'Devis' });
    expect(text(within(table).getAllByRole('row')[1]!)).toContain('Accepté');
    const filter = screen.getByLabelText('État');
    expect(within(filter).getByRole('option', { name: 'Accepté' })).toHaveValue('ACCEPTED');
    await userEvent.selectOptions(filter, 'ACCEPTED');

    expect(await screen.findByRole('table', { name: 'Devis' })).toBeInTheDocument();
    await screen.findByDisplayValue('Accepté');
    expect(queries.at(-1)).toBe('status=ACCEPTED&limit=50');
  });

  it('la_liste_signale_le_complement_demande', async () => {
    server.use(
      http.get(`${API}/api/v1/quotes`, () =>
        HttpResponse.json({
          items: [
            { ...ISSUED_SUMMARY, status: 'TRANSFERRED', complementRequested: true },
            { ...summary(), status: 'READY_TO_BIND' },
          ],
          nextCursor: null,
          _links: { self: { href: '/api/v1/quotes' } },
        }),
      ),
    );

    renderSubscription('/souscription/devis');
    const table = await screen.findByRole('table', { name: 'Devis' });
    const rows = within(table).getAllByRole('row');
    expect(text(rows[1]!)).toContain('Transmis');
    expect(text(rows[1]!)).toContain('Complément demandé');
    expect(text(rows[2]!)).toContain('Prêt à émettre');
    expect(text(rows[2]!)).not.toContain('Complément demandé');
    const filter = screen.getByLabelText('État');
    expect(within(filter).getByRole('option', { name: 'Transmis' })).toHaveValue('TRANSFERRED');
    expect(within(filter).getByRole('option', { name: 'Prêt à émettre' })).toHaveValue('READY_TO_BIND');
  });

  it('la_liste_filtre_par_statut_et_ouvre_le_devis', async () => {
    const queries: string[] = [];
    serveQuote();
    server.use(
      http.get(`${API}/api/v1/quotes`, ({ request }) => {
        const params = new URL(request.url).searchParams;
        queries.push(params.toString());
        const items = params.getAll('status').includes('PRICED') ? [summary()] : [summary(), ISSUED_SUMMARY];
        return HttpResponse.json({ items, nextCursor: null, _links: { self: { href: '/api/v1/quotes' } } });
      }),
    );

    renderSubscription('/souscription/devis');

    expect(await screen.findByRole('heading', { level: 1, name: 'Devis' })).toBeInTheDocument();
    const table = await screen.findByRole('table', { name: 'Devis' });
    const rows = within(table).getAllByRole('row').slice(1);
    expect(rows).toHaveLength(2);
    expect(text(rows[0]!)).toContain('Mamadou DIALLO');
    expect(text(rows[0]!)).toContain('Auto Particulier Guinée');
    expect(text(rows[0]!)).toContain('Tarifé');
    expect(text(rows[0]!)).toContain('157 000 FG');
    expect(text(rows[1]!)).toContain('8 février 2027');
    expect(screen.getByRole('navigation', { name: 'Souscription' })).toBeInTheDocument();

    await userEvent.selectOptions(screen.getByLabelText('État'), 'PRICED');
    await userEvent.click(screen.getByLabelText('Mes devis'));
    expect(await within(await screen.findByRole('table', { name: 'Devis' })).findAllByRole('row')).toHaveLength(2);
    expect(queries[0]).toBe('limit=50');
    expect(queries.at(-1)).toBe('mine=true&status=PRICED&limit=50');

    await userEvent.click(screen.getByRole('link', { name: 'DEV-2027-000001 R1' }));
    expect(await screen.findByRole('heading', { level: 1, name: 'Devis DEV-2027-000001 R1' })).toBeInTheDocument();
  });

  it('la_fiche_client_liste_ses_devis', async () => {
    const parties: (string | null)[] = [];
    server.use(
      http.get(`${API}/api/v1/parties/${DIALLO.id}`, () => HttpResponse.json(DIALLO, { headers: { ETag: '"0"' } })),
      http.get(`${API}/api/v1/quotes`, ({ request }) => {
        parties.push(new URL(request.url).searchParams.get('party'));
        return HttpResponse.json({ items: [summary(), ISSUED_SUMMARY], nextCursor: null, _links: { self: { href: '/api/v1/quotes' } } });
      }),
    );

    renderSubscription(`/souscription/clients/${DIALLO.id}`);

    const section = await screen.findByRole('region', { name: 'Devis' });
    expect(await within(section).findByRole('link', { name: 'DEV-2027-000001 R1' })).toHaveAttribute(
      'href',
      `/souscription/devis/${DRAFT.id}`,
    );
    expect(text(section)).toContain('Tarifé');
    expect(text(section)).toContain('Émis');
    expect(parties).toEqual([DIALLO.id]);
  });

  it('l_historique_du_devis_liste_chaque_etape', async () => {
    const r2 = { ...ISSUED, id: R2_ID, revision: 2, reference: 'DEV-2027-000001 R2' };
    const base = `/api/v1/quotes/${R2_ID}`;
    server.use(
      http.get(`${API}${base}`, () => HttpResponse.json(r2, { headers: { ETag: '"2"' } })),
      http.get(`${API}/api/v1/catalog/products/AUTO-PART-GN/versions/0.1/offer`, () => HttpResponse.json(OFFER)),
      http.get(`${API}${base}/history`, () =>
        HttpResponse.json({
          items: [
            { sequence: 11, occurredAt: '2027-01-10T08:00:00Z', action: 'QUOTE_CREATED', actorName: 'courtier', details: {} },
            { sequence: 12, occurredAt: '2027-01-10T08:05:00Z', action: 'QUOTE_PRICED', actorName: 'courtier', details: { total: '157000' } },
            { sequence: 13, occurredAt: '2027-01-10T08:10:00Z', action: 'QUOTE_ISSUED', actorName: 'agent', details: {} },
          ],
          _links: { self: { href: `${base}/history` } },
        }),
      ),
      http.get(`${API}${base}/revisions`, () =>
        HttpResponse.json({
          items: [
            summary({ id: R2_ID, revision: 2, reference: 'DEV-2027-000001 R2', status: 'ISSUED', _links: { self: { href: base } } }),
            summary({ status: 'SUPERSEDED' }),
          ],
          _links: { self: { href: `${base}/revisions` } },
        }),
      ),
    );

    renderSubscription(`/souscription/devis/${R2_ID}`);

    const history = await screen.findByRole('region', { name: 'Historique' });
    const steps = (await within(history).findAllByRole('row')).slice(1).map((row) => text(row));
    expect(steps).toEqual([
      expect.stringMatching(/Création.*courtier/),
      expect.stringMatching(/Tarification.*courtier/),
      expect.stringMatching(/Émission.*agent/),
    ]);
    const revisions = screen.getByRole('region', { name: 'Révisions' });
    expect(await within(revisions).findByRole('link', { name: 'DEV-2027-000001 R1' })).toHaveAttribute(
      'href',
      `/souscription/devis/${DRAFT.id}`,
    );
    expect(text(revisions)).toContain('Remplacé');
    expect(text(revisions)).toContain('Révision affichée');
  });

  it('l_historique_affiche_qui_a_agi_au_nom_de_qui_et_pourquoi', async () => {
    const base = `/api/v1/quotes/${R2_ID}`;
    const r2 = { ...ISSUED, id: R2_ID, revision: 2, reference: 'DEV-2027-000001 R2' };
    server.use(
      http.get(`${API}${base}`, () => HttpResponse.json(r2, { headers: { ETag: '"2"' } })),
      http.get(`${API}/api/v1/catalog/products/AUTO-PART-GN/versions/0.1/offer`, () => HttpResponse.json(OFFER)),
      http.get(`${API}${base}/history`, () =>
        HttpResponse.json({
          items: [
            { sequence: 13, occurredAt: '2027-01-10T08:10:00Z', action: 'QUOTE_ISSUED', actorName: 'agent', details: {} },
            {
              sequence: 14,
              occurredAt: '2027-01-10T09:00:00Z',
              action: 'QUOTE_ACCEPTED',
              actorName: 'awa',
              details: { onBehalf: true, onBehalfOf: 'CLIENT', onBehalfReason: 'Client sans réseau', fourEyesLifted: false },
            },
            {
              sequence: 15,
              occurredAt: '2027-01-10T10:00:00Z',
              action: 'QUOTE_TRANSFER_CLAIMED',
              actorName: 'awa',
              details: { onBehalf: true, onBehalfOf: 'UNDERWRITER', onBehalfReason: 'Agents en formation', fourEyesLifted: true },
            },
          ],
          _links: { self: { href: `${base}/history` } },
        }),
      ),
      http.get(`${API}${base}/revisions`, () => HttpResponse.json({ items: [], _links: { self: { href: `${base}/revisions` } } })),
      noDocuments,
    );

    renderSubscription(`/souscription/devis/${R2_ID}`);

    const history = await screen.findByRole('region', { name: 'Historique' });
    const steps = (await within(history).findAllByRole('row')).slice(1).map((row) => text(row));
    expect(steps[0]).toMatch(/Émissionagent$/);
    expect(steps[1]).toMatch(/Acceptation du clientawa au nom du client — motif : Client sans réseau$/);
    expect(steps[2]).toMatch(
      /Prise en chargeawa au nom de la souscription — motif : Agents en formation \(contrôle à quatre yeux levé\)$/,
    );
  });
});
