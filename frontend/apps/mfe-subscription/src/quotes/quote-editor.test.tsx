import type { Quote } from '@skyrocket/api-client';
import { quote, quotePrice } from '@skyrocket/api-client/testing';
import { screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';
import { setupServer } from 'msw/node';
import { afterAll, afterEach, beforeAll, describe, expect, it } from 'vitest';
import { API, DIALLO, renderSubscription } from '../clients/test-support';
import {
  CATALOG,
  DRAFT,
  ISSUED,
  noDocuments,
  OFFER,
  PRICED,
  problem,
  text,
} from './fixtures';

const server = setupServer();
beforeAll(() => server.listen({ onUnhandledFrame: 'error' }));
afterEach(() => server.resetHandlers());
afterAll(() => server.close());

const QUOTE = `${API}/api/v1/quotes/${DRAFT.id}`;
const PAGE = `/souscription/devis/${DRAFT.id}`;

/** Offre, catalogue et client servis ; le devis lu est celui que renvoie `current`. */
function serve(current: () => { quote: Quote; etag: string }) {
  server.use(
    http.get(`${API}/api/v1/catalog/products`, () => HttpResponse.json(CATALOG)),
    http.get(`${API}/api/v1/catalog/products/AUTO-PART-GN/versions/0.1/offer`, () => HttpResponse.json(OFFER)),
    http.get(`${API}/api/v1/parties/${DIALLO.id}`, () => HttpResponse.json(DIALLO, { headers: { ETag: '"0"' } })),
    http.get(`${API}/api/v1/quotes/:id/history`, () => HttpResponse.json({ items: [], _links: { self: { href: '/x' } } })),
    http.get(`${API}/api/v1/quotes/:id/revisions`, () => HttpResponse.json({ items: [], _links: { self: { href: '/x' } } })),
    noDocuments,
    http.get(`${API}/api/v1/quotes`, () => HttpResponse.json({ items: [], nextCursor: null, _links: { self: { href: '/x' } } })),
    http.get(QUOTE, () => {
      const { quote: body, etag } = current();
      return HttpResponse.json(body, { headers: { ETag: etag } });
    }),
  );
}

describe('éditeur de devis', () => {
  it('creer_un_devis_depuis_la_fiche_client_puis_le_tarifer', async () => {
    let current = { quote: DRAFT, etag: '"0"' };
    const created: unknown[] = [];
    const priced: (string | null)[] = [];
    serve(() => current);
    server.use(
      http.post(`${API}/api/v1/quotes`, async ({ request }) => {
        created.push(await request.json());
        return HttpResponse.json(DRAFT, { status: 201, headers: { ETag: '"0"', Location: `/api/v1/quotes/${DRAFT.id}` } });
      }),
      http.post(`${QUOTE}/pricing`, ({ request }) => {
        priced.push(request.headers.get('If-Match'));
        current = { quote: PRICED, etag: '"1"' };
        return HttpResponse.json(PRICED, { headers: { ETag: '"1"' } });
      }),
    );

    renderSubscription(`/souscription/clients/${DIALLO.id}`);
    await userEvent.click(await screen.findByRole('link', { name: 'Nouveau devis' }));
    expect(await screen.findByRole('heading', { level: 1, name: 'Nouveau devis' })).toBeInTheDocument();
    expect(screen.getByText(/Mamadou DIALLO/)).toBeInTheDocument();
    expect(await screen.findByLabelText('Produit')).toHaveValue('AUTO-PART-GN 0.1');
    await userEvent.type(await screen.findByLabelText('Puissance fiscale'), '7');
    await userEvent.selectOptions(screen.getByLabelText('Énergie'), 'ESSENCE');
    await userEvent.selectOptions(screen.getByLabelText('Zone de circulation'), 'CONAKRY');
    await userEvent.type(screen.getByLabelText('Valeur vénale'), '5 000 000');
    await userEvent.clear(screen.getByLabelText('Date d’effet'));
    await userEvent.type(screen.getByLabelText('Date d’effet'), '2027-01-15');
    await userEvent.click(screen.getByRole('button', { name: 'Enregistrer' }));

    expect(await screen.findByRole('heading', { level: 1, name: 'Devis DEV-2027-000001 R1' })).toBeInTheDocument();
    expect(created).toEqual([
      {
        partyId: DIALLO.id,
        productCode: 'AUTO-PART-GN',
        versionNumber: '0.1',
        plan: 'TIERS',
        options: [],
        inputs: { puissanceFiscale: 7, energie: 'ESSENCE', zone: 'CONAKRY', valeurVenale: 5000000, antivol: false },
        effectiveDate: '2027-01-15',
      },
    ]);
    expect(screen.getByText('Brouillon')).toBeInTheDocument();
    await userEvent.click(screen.getByRole('button', { name: 'Tarifer' }));

    const price = await screen.findByRole('region', { name: 'Prix du devis' });
    expect(priced).toEqual(['"0"']);
    expect(text(price)).toContain('Responsabilité civile');
    expect(text(price)).toContain('120 000 FG');
    expect(text(price)).toContain('135 000 FG');
    expect(text(price)).toContain('Coût de police');
    expect(text(price)).toContain('Taxe sur les contrats d’assurance');
    expect(text(within(price).getByRole('row', { name: /Prime TTC/ }))).toContain('157 000 FG');
    expect(text(price)).toContain('15 janvier 2027');
    expect(screen.getByText('Tarifé')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Émettre le devis' })).toBeInTheDocument();
  });

  it('les_variables_de_l_offre_generent_le_formulaire', async () => {
    serve(() => ({ quote: DRAFT, etag: '"0"' }));

    renderSubscription(`/souscription/devis/nouveau?client=${DIALLO.id}`);

    const power = await screen.findByLabelText('Puissance fiscale');
    expect(power).toHaveAttribute('inputmode', 'decimal');
    expect(screen.getByText('Entre 1 et 50.')).toBeInTheDocument();
    const energy = screen.getByLabelText('Énergie');
    expect(within(energy).getAllByRole('option').map((option) => option.getAttribute('value'))).toEqual(['', 'ESSENCE', 'DIESEL']);
    expect(screen.getByLabelText('Antivol homologué')).toHaveAttribute('type', 'checkbox');
    const plan = screen.getByLabelText('Formule');
    expect(within(plan).getAllByRole('option').map((option) => option.textContent)).toEqual(['Tiers', 'Tiers Plus', 'Tous Risques']);
    expect(screen.getByText(/Défense et recours/)).toBeInTheDocument();
    expect(screen.queryByLabelText('Vol')).not.toBeInTheDocument();
    await userEvent.selectOptions(plan, 'TIERS_PLUS');
    expect(screen.getByLabelText('Vol')).not.toBeChecked();
    expect(screen.getByLabelText('Date d’effet')).toHaveValue(new Date().toISOString().slice(0, 10));
  });

  it('comparer_les_formules_affiche_chaque_formule_et_son_prix', async () => {
    serve(() => ({ quote: PRICED, etag: '"1"' }));
    server.use(
      http.post(`${QUOTE}/plan-comparisons`, () =>
        HttpResponse.json({
          items: [
            { plan: 'TIERS', name: 'Tiers', price: quotePrice() },
            {
              plan: 'TIERS_PLUS',
              name: 'Tiers Plus',
              price: quotePrice({ plan: 'TIERS_PLUS', invoice: { ...quotePrice().invoice, total: { amount: '190000', currency: 'GNF' } } }),
            },
            { plan: 'TOUS_RISQUES', name: 'Tous Risques', error: 'Valeur vénale : au moins 1 000 000.' },
          ],
          _links: { self: { href: `/api/v1/quotes/${DRAFT.id}/plan-comparisons` } },
        }),
      ),
    );

    renderSubscription(PAGE);
    await userEvent.click(await screen.findByRole('button', { name: 'Comparer les formules' }));

    const table = await screen.findByRole('table', { name: 'Comparaison des formules' });
    const rows = within(table).getAllByRole('row').slice(1);
    expect(rows.map((row) => text(row))).toEqual([
      expect.stringContaining('157 000 FG'),
      expect.stringContaining('190 000 FG'),
      expect.stringContaining('Valeur vénale : au moins 1 000 000.'),
    ]);
    expect(text(rows[0]!)).toContain('Formule du devis');
    await userEvent.click(within(rows[1]!).getByRole('button', { name: 'Retenir Tiers Plus' }));
    expect(screen.getByLabelText('Formule')).toHaveValue('TIERS_PLUS');
  });

  it('emettre_affiche_la_reference_et_la_validite_et_fige_la_saisie', async () => {
    let current = { quote: PRICED, etag: '"1"' };
    const issued: (string | null)[] = [];
    serve(() => current);
    server.use(
      http.post(`${QUOTE}/issue`, ({ request }) => {
        issued.push(request.headers.get('If-Match'));
        current = { quote: ISSUED, etag: '"2"' };
        return HttpResponse.json(ISSUED, { headers: { ETag: '"2"' } });
      }),
    );

    renderSubscription(PAGE);
    await userEvent.click(await screen.findByRole('button', { name: 'Émettre le devis' }));

    expect(await screen.findByText('Émis')).toBeInTheDocument();
    expect(issued).toEqual(['"1"']);
    expect(screen.getByRole('heading', { level: 1, name: 'Devis DEV-2027-000001 R1' })).toBeInTheDocument();
    expect(screen.getByText(/Valable jusqu’au 8 février 2027/)).toBeInTheDocument();
    expect(screen.queryByLabelText('Puissance fiscale')).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Enregistrer' })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Tarifer' })).not.toBeInTheDocument();
    const facts = screen.getByRole('region', { name: 'Saisie' });
    expect(text(facts)).toContain('Puissance fiscale');
    expect(text(facts)).toContain('Tiers');
    expect(screen.getByRole('button', { name: 'Réviser' })).toBeInTheDocument();
  });

  it('un_devis_saisi_hors_ligne_garde_la_date_de_saisie', async () => {
    serve(() => ({ quote: { ...ISSUED, capturedOfflineAt: '2026-12-28T10:05:00Z' }, etag: '"2"' }));

    renderSubscription(PAGE);

    expect(await screen.findByText(/^Saisi hors ligne le 28 déc\. 2026/)).toBeInTheDocument();
    expect(text(screen.getByRole('region', { name: 'Saisie' }))).not.toContain('hors ligne');
  });

  it('un_brouillon_envoye_depuis_l_appareil_montre_la_date_de_saisie_dans_l_editeur', async () => {
    serve(() => ({ quote: { ...DRAFT, capturedOfflineAt: '2026-12-28T10:05:00Z' }, etag: '"1"' }));

    renderSubscription(PAGE);

    expect(await screen.findByLabelText('Puissance fiscale')).toBeInTheDocument();
    expect(screen.getByText(/^Saisi hors ligne le 28 déc\. 2026/)).toBeInTheDocument();
  });

  it('un_devis_saisi_en_ligne_ne_parle_pas_de_saisie_hors_ligne', async () => {
    serve(() => ({ quote: ISSUED, etag: '"2"' }));

    renderSubscription(PAGE);

    // L'offre lue, la saisie est complète.
    expect(await screen.findByText('Puissance fiscale')).toBeInTheDocument();
    expect(document.body.textContent).not.toContain('hors ligne');
  });

  it('reviser_ouvre_la_revision_suivante', async () => {
    const revision = quote({ id: '0194b2c3-0000-7000-8000-0000000000d2', revision: 2, reference: 'DEV-2027-000001 R2' });
    const revised: (string | null)[] = [];
    serve(() => ({ quote: ISSUED, etag: '"2"' }));
    server.use(
      http.post(`${QUOTE}/revisions`, ({ request }) => {
        revised.push(request.headers.get('If-Match'));
        return HttpResponse.json(revision, { status: 201, headers: { ETag: '"0"' } });
      }),
      http.get(`${API}/api/v1/quotes/${revision.id}`, () => HttpResponse.json(revision, { headers: { ETag: '"0"' } })),
    );

    renderSubscription(PAGE);
    await userEvent.click(await screen.findByRole('button', { name: 'Réviser' }));

    expect(await screen.findByRole('heading', { level: 1, name: 'Devis DEV-2027-000001 R2' })).toBeInTheDocument();
    expect(revised).toEqual(['"2"']);
    expect(window.location.pathname).toBe(`/souscription/devis/${revision.id}`);
    expect(await screen.findByLabelText('Puissance fiscale')).toHaveValue('7');
  });

  it('un_prix_change_a_l_emission_affiche_le_nouveau_prix', async () => {
    const repriced = quote({
      ...PRICED,
      price: quotePrice({ invoice: { ...quotePrice().invoice, total: { amount: '171000', currency: 'GNF' } } }),
      total: { amount: '171000', currency: 'GNF' },
    });
    let current = { quote: PRICED, etag: '"1"' };
    serve(() => current);
    server.use(
      http.post(`${QUOTE}/issue`, () => {
        current = { quote: repriced, etag: '"2"' };
        return problem(409, 'QUOTE_PRICE_CHANGED', { detail: 'Le prix a changé (157000 → 171000 GNF).' });
      }),
    );

    renderSubscription(PAGE);
    await userEvent.click(await screen.findByRole('button', { name: 'Émettre le devis' }));

    expect(await screen.findByText('Le prix a changé depuis la tarification : vérifiez-le puis émettez à nouveau.')).toBeInTheDocument();
    const price = screen.getByRole('region', { name: 'Prix du devis' });
    expect(text(await within(price).findByRole('row', { name: /Prime TTC/ }))).toContain('171 000 FG');
    expect(screen.getByText('Tarifé')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Émettre le devis' })).toBeInTheDocument();
  });

  it('un_devis_modifie_ailleurs_propose_de_le_recharger', async () => {
    serve(() => ({ quote: PRICED, etag: '"1"' }));
    server.use(http.post(`${QUOTE}/issue`, () => problem(412, 'PRECONDITION_FAILED')));

    renderSubscription(PAGE);
    await userEvent.click(await screen.findByRole('button', { name: 'Émettre le devis' }));

    expect(await screen.findByText(/Le devis a changé entre-temps/)).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Recharger le devis' })).toBeInTheDocument();
  });
});
