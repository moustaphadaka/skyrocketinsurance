import type { ProductOffer, Quote } from '@skyrocket/api-client';
import { screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';
import { setupServer } from 'msw/node';
import { afterAll, afterEach, beforeAll, describe, expect, it } from 'vitest';
import { API, DIALLO, renderSubscription } from '../clients/test-support';
import {
  ANSWERED,
  CATALOG,
  DECLARED,
  DRAFT,
  noDocuments,
  problem,
  QUESTIONNAIRE_OFFER,
  text,
} from './fixtures';

const server = setupServer();
beforeAll(() => server.listen({ onUnhandledFrame: 'error' }));
afterEach(() => server.resetHandlers());
afterAll(() => server.close());

const QUOTE = `${API}/api/v1/quotes/${DRAFT.id}`;
const PAGE = `/souscription/devis/${DRAFT.id}`;

function serve(current: () => { quote: Quote; etag: string }, offer: ProductOffer = QUESTIONNAIRE_OFFER) {
  server.use(
    http.get(`${API}/api/v1/catalog/products`, () => HttpResponse.json(CATALOG)),
    http.get(`${API}/api/v1/catalog/products/AUTO-PART-GN/versions/0.1/offer`, () => HttpResponse.json(offer)),
    http.get(`${API}/api/v1/parties/${DIALLO.id}`, () => HttpResponse.json(DIALLO, { headers: { ETag: '"0"' } })),
    http.get(`${API}/api/v1/quotes/:id/history`, () => HttpResponse.json({ items: [], _links: { self: { href: '/x' } } })),
    http.get(`${API}/api/v1/quotes/:id/revisions`, () => HttpResponse.json({ items: [], _links: { self: { href: '/x' } } })),
    noDocuments,
    http.get(QUOTE, () => {
      const { quote: body, etag } = current();
      return HttpResponse.json(body, { headers: { ETag: etag } });
    }),
  );
}

describe('devis déclaré par le questionnaire', () => {
  it('le_devis_se_saisit_par_le_questionnaire_de_l_offre', async () => {
    const created: unknown[] = [];
    serve(() => ({ quote: ANSWERED, etag: '"0"' }));
    server.use(
      http.post(`${API}/api/v1/quotes`, async ({ request }) => {
        created.push(await request.json());
        return HttpResponse.json(ANSWERED, { status: 201, headers: { ETag: '"0"', Location: `/api/v1/quotes/${DRAFT.id}` } });
      }),
    );

    renderSubscription(`/souscription/devis/nouveau?client=${DIALLO.id}`);

    expect(await screen.findByRole('group', { name: 'Votre besoin' })).toBeInTheDocument();
    expect(screen.queryByRole('group', { name: 'Variables tarifaires' })).not.toBeInTheDocument();
    await userEvent.selectOptions(screen.getByLabelText('Usage du véhicule'), 'Privé');
    await userEvent.type(screen.getByLabelText('Puissance fiscale (CV)'), '7');
    await userEvent.selectOptions(screen.getByLabelText('Énergie'), 'Essence');
    await userEvent.type(screen.getByLabelText('Valeur vénale (GNF)'), '5 000 000');
    await userEvent.click(within(screen.getByRole('group', { name: 'Antivol agréé' })).getByRole('radio', { name: 'Non' }));
    await userEvent.selectOptions(screen.getByLabelText('Zone de circulation'), 'Conakry');
    await userEvent.click(within(screen.getByRole('group', { name: 'Transport rémunéré de personnes' }))
      .getByRole('radio', { name: 'Non' }));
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
        answers: {
          usage: 'PRIVE', puissanceFiscale: 7, energie: 'ESSENCE', valeurVenale: 5000000, antivol: false,
          zone: 'CONAKRY', transportRemunere: false,
        },
        effectiveDate: '2027-01-15',
      },
    ]);
  });

  it('la_question_conditionnelle_suit_la_reponse', async () => {
    serve(() => ({ quote: ANSWERED, etag: '"0"' }));

    renderSubscription(PAGE);

    const antivol = await screen.findByRole('group', { name: 'Antivol agréé' });
    expect(within(antivol).getByRole('radio', { name: 'Non' })).toBeChecked();
    expect(screen.getByLabelText('Puissance fiscale (CV)')).toHaveValue('7');
    expect(screen.queryByLabelText("Marque de l'antivol")).not.toBeInTheDocument();
    await userEvent.click(within(antivol).getByRole('radio', { name: 'Oui' }));
    expect(screen.getByLabelText("Marque de l'antivol")).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Enregistrer' })).toBeEnabled();
  });

  it('l_erreur_du_serveur_s_affiche_sous_sa_question', async () => {
    serve(() => ({ quote: { ...ANSWERED, answers: { puissanceFiscale: 7 } }, etag: '"0"' }));
    server.use(
      http.post(`${QUOTE}/pricing`, () =>
        problem(400, 'VALIDATION_FAILED', {
          detail: 'La demande est invalide (2 erreur(s)) : voir errors.',
          errors: [
            { pointer: '/answers/usage', code: 'REQUIRED', message: 'Champ obligatoire.' },
            { pointer: '/answers/zone', code: 'REQUIRED', message: 'Champ obligatoire.' },
          ],
        }),
      ),
    );

    renderSubscription(PAGE);
    await userEvent.click(await screen.findByRole('button', { name: 'Tarifer' }));

    expect(await screen.findByLabelText('Usage du véhicule')).toHaveAccessibleDescription('Champ obligatoire.');
    expect(screen.getByLabelText('Zone de circulation')).toHaveAccessibleDescription(/Champ obligatoire\./);
    expect(screen.getByLabelText('Usage du véhicule')).toHaveAttribute('aria-invalid', 'true');
  });

  it('le_devis_emis_montre_la_declaration_archivee', async () => {
    serve(() => ({ quote: DECLARED, etag: '"3"' }));

    renderSubscription(PAGE);

    const declaration = await screen.findByRole('region', { name: 'Déclaration' });
    expect(text(declaration)).toContain('Déclarée le 9 janvier 2027');
    const need = within(declaration).getByRole('group', { name: 'Analyse du besoin' });
    const risk = within(declaration).getByRole('group', { name: 'Déclaration du risque' });
    const sale = within(declaration).getByRole('group', { name: 'Conditions de vente' });
    expect(text(need)).toContain('Usage du véhicule');
    expect(text(need)).toContain('Privé');
    expect(text(need)).not.toContain('Portée contractuelle');
    expect(text(risk)).toContain('Puissance fiscale (CV)');
    expect(text(risk)).toContain('5 000 000');
    expect(text(risk)).toContain('Oui');
    expect(text(risk)).toContain('Kryptos K2');
    expect(text(risk)).toContain('Conakry');
    expect(text(risk)).toContain('Portée contractuelle');
    expect(text(sale)).toContain('-5');
    expect(screen.queryByRole('group', { name: 'Votre besoin' })).not.toBeInTheDocument();
  });
});
