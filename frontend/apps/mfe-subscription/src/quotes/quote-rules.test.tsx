import type { ProductOffer, Quote } from '@skyrocket/api-client';
import { quotePrice } from '@skyrocket/api-client/testing';
import { screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';
import { setupServer } from 'msw/node';
import { afterAll, afterEach, beforeAll, describe, expect, it } from 'vitest';
import { ADMIN_CODE, API, DIALLO, renderSubscription, validateOnBehalf } from '../clients/test-support';
import {
  CATALOG,
  DRAFT,
  noDocuments,
  OFFER,
  problem,
  text,
} from './fixtures';

const server = setupServer();
beforeAll(() => server.listen({ onUnhandledFrame: 'error' }));
afterEach(() => server.resetHandlers());
afterAll(() => server.close());

const SELF = `/api/v1/quotes/${DRAFT.id}`;
const QUOTE = `${API}${SELF}`;
const PAGE = `/souscription/devis/${DRAFT.id}`;

const VALEUR_ELEVEE = {
  code: 'VALEUR_ELEVEE',
  effect: 'REFERRAL' as const,
  message: 'Valeur vénale supérieure à 150 000 000 GNF.',
  level: 2,
};
const SANS_ANTIVOL = { code: 'SANS_ANTIVOL', effect: 'WARNING' as const, message: 'Véhicule de valeur sans antivol.' };
const HORS_CIBLE = { code: 'PUISSANCE_HORS_CIBLE', effect: 'EXCLUSION' as const, message: 'Puissance fiscale hors cible.' };

const BASE_LINKS = {
  self: { href: SELF },
  party: DRAFT._links.party,
  history: { href: `${SELF}/history` },
  revisions: { href: `${SELF}/revisions` },
};

/** Devis renvoyé au niveau 2 ; `arbitrator` ajoute les liens d'arbitrage. */
function referred(arbitrator: boolean): Quote {
  return {
    ...DRAFT,
    status: 'REFERRED',
    inputs: { ...DRAFT.inputs, valeurVenale: 200000000 },
    price: quotePrice(),
    total: { amount: '157000', currency: 'GNF' },
    rules: [VALEUR_ELEVEE, SANS_ANTIVOL],
    referral: { level: 2 },
    _links: {
      ...BASE_LINKS,
      update: { href: SELF },
      compare: { href: `${SELF}/plan-comparisons` },
      cancel: { href: `${SELF}/cancellation` },
      ...(arbitrator
        ? {
            approveReferral: { href: `${SELF}/referral-approval` },
            rejectReferral: { href: `${SELF}/referral-rejection` },
          }
        : {}),
    },
  };
}

/** Devis renvoyé vu d'un administrateur sans délégation : arbitrage au nom de la souscription seulement. */
function referredOnBehalf(): Quote {
  const quote = referred(false);
  return {
    ...quote,
    _links: {
      ...quote._links,
      approveReferralOnBehalf: { href: `${SELF}/referral-approval` },
      rejectReferralOnBehalf: { href: `${SELF}/referral-rejection` },
    },
  };
}

/** Offre, catalogue et client servis ; le devis lu est celui que renvoie `current`. */
function serve(current: () => { quote: Quote; etag: string }, offer: ProductOffer = OFFER) {
  server.use(
    http.get(`${API}/api/v1/catalog/products`, () => HttpResponse.json(CATALOG)),
    http.get(`${API}/api/v1/catalog/products/AUTO-PART-GN/versions/0.1/offer`, () => HttpResponse.json(offer)),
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

describe('règles et renvois du devis', () => {
  it('un_devis_renvoye_affiche_son_niveau_et_ses_regles', async () => {
    serve(() => ({ quote: referred(false), etag: '"1"' }));

    renderSubscription(PAGE);

    expect(await screen.findByText('Renvoyé au niveau 2 : en attente d’arbitrage.')).toBeInTheDocument();
    expect(screen.getByText('Renvoyé')).toBeInTheDocument();
    const rules = await screen.findByRole('table', { name: 'Règles de souscription' });
    expect(within(rules).getAllByRole('row').slice(1).map((row) => text(row))).toEqual([
      'Renvoi niveau 2Valeur vénale supérieure à 150 000 000 GNF.',
      'AvertissementVéhicule de valeur sans antivol.',
    ]);
    expect(screen.queryByRole('button', { name: 'Accorder le renvoi' })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Émettre le devis' })).not.toBeInTheDocument();
  });

  it('l_arbitre_accorde_le_renvoi_avec_un_commentaire', async () => {
    let current = { quote: referred(true), etag: '"1"' };
    const calls: { ifMatch: string | null; body: unknown }[] = [];
    serve(() => current);
    server.use(
      http.post(`${QUOTE}/referral-approval`, async ({ request }) => {
        calls.push({ ifMatch: request.headers.get('If-Match'), body: await request.json() });
        current = {
          quote: {
            ...referred(false),
            status: 'PRICED',
            referral: { level: 2, decidedBy: 'souscripteur', decidedAt: '2027-01-09T11:05:00Z', comment: 'Véhicule expertisé.' },
            _links: { ...BASE_LINKS, update: { href: SELF }, issue: { href: `${SELF}/issue` } },
          },
          etag: '"2"',
        };
        return HttpResponse.json(current.quote, { headers: { ETag: '"2"' } });
      }),
    );

    renderSubscription(PAGE);
    const decision = await screen.findByRole('region', { name: 'Arbitrage du renvoi' });
    await userEvent.type(within(decision).getByLabelText('Commentaire'), 'Véhicule expertisé.');
    await userEvent.click(within(decision).getByRole('button', { name: 'Accorder le renvoi' }));

    expect(await screen.findByText(/Renvoi de niveau 2 accordé par souscripteur le 9 janv. 2027/)).toBeInTheDocument();
    expect(screen.getByText('Commentaire : Véhicule expertisé.')).toBeInTheDocument();
    expect(screen.getByText('Tarifé')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Émettre le devis' })).toBeInTheDocument();
    expect(screen.queryByRole('region', { name: 'Arbitrage du renvoi' })).not.toBeInTheDocument();
    expect(calls).toEqual([{ ifMatch: '"1"', body: { comment: 'Véhicule expertisé.' } }]);
  });

  it('refuser_le_renvoi_exige_un_motif', async () => {
    let current = { quote: referred(true), etag: '"1"' };
    const calls: { ifMatch: string | null; body: unknown }[] = [];
    serve(() => current);
    server.use(
      http.post(`${QUOTE}/referral-rejection`, async ({ request }) => {
        calls.push({ ifMatch: request.headers.get('If-Match'), body: await request.json() });
        current = {
          quote: {
            ...referred(false),
            status: 'DECLINED',
            referral: { level: 2, decidedBy: 'souscripteur', decidedAt: '2027-01-09T11:05:00Z', comment: 'Risque hors appétit.' },
            _links: BASE_LINKS,
          },
          etag: '"2"',
        };
        return HttpResponse.json(current.quote, { headers: { ETag: '"2"' } });
      }),
    );

    renderSubscription(PAGE);
    const decision = await screen.findByRole('region', { name: 'Arbitrage du renvoi' });
    await userEvent.click(within(decision).getByRole('button', { name: 'Refuser le renvoi' }));
    const reason = within(decision).getByLabelText('Motif du refus');
    await userEvent.click(within(decision).getByRole('button', { name: 'Confirmer le refus' }));

    expect(within(decision).getByText('Indiquez le motif du refus.')).toBeInTheDocument();
    expect(reason).toHaveAttribute('aria-invalid', 'true');
    expect(calls).toEqual([]);
    await userEvent.type(reason, 'Risque hors appétit.');
    await userEvent.click(within(decision).getByRole('button', { name: 'Confirmer le refus' }));

    expect(await screen.findByText(/Renvoi refusé par souscripteur le 9 janv. 2027/)).toBeInTheDocument();
    expect(screen.getByText('Motif : Risque hors appétit.')).toBeInTheDocument();
    expect(screen.getByText('Refusé')).toBeInTheDocument();
    expect(calls).toEqual([{ ifMatch: '"1"', body: { comment: 'Risque hors appétit.' } }]);
    expect(screen.queryByRole('button', { name: 'Enregistrer' })).not.toBeInTheDocument();
  });

  it('une_exclusion_affiche_son_message', async () => {
    const declined: Quote = {
      ...DRAFT,
      status: 'DECLINED',
      inputs: { ...DRAFT.inputs, puissanceFiscale: 45 },
      price: quotePrice(),
      total: { amount: '157000', currency: 'GNF' },
      rules: [HORS_CIBLE],
      _links: { ...BASE_LINKS, update: { href: SELF }, compare: { href: `${SELF}/plan-comparisons` } },
    };
    serve(() => ({ quote: declined, etag: '"1"' }));

    renderSubscription(PAGE);

    expect(await screen.findByText('Refusé par les règles du produit : Puissance fiscale hors cible.')).toBeInTheDocument();
    expect(screen.getByText('Refusé')).toBeInTheDocument();
    const rules = screen.getByRole('table', { name: 'Règles de souscription' });
    expect(text(within(rules).getAllByRole('row')[1]!)).toBe('ExclusionPuissance fiscale hors cible.');
    expect(await screen.findByLabelText('Puissance fiscale')).toHaveValue('45');
  });

  it('la_remise_refusee_s_affiche_sous_sa_variable', async () => {
    const offer: ProductOffer = {
      ...OFFER,
      variables: [
        ...OFFER.variables,
        { code: 'remise', label: 'Remise commerciale', type: 'NUMBER', values: [], minimum: '-25', maximum: '0', adjustment: true },
      ],
    };
    const draft: Quote = { ...DRAFT, inputs: { ...DRAFT.inputs, remise: -12 } };
    serve(() => ({ quote: draft, etag: '"0"' }), offer);
    server.use(
      http.post(`${QUOTE}/pricing`, () =>
        problem(400, 'VALIDATION_FAILED', {
          errors: [
            {
              pointer: '/inputs/remise',
              code: 'DISCOUNT_ABOVE_DELEGATION',
              message: 'Remise de 12 % refusée : au-delà du plafond de 10 % de votre délégation (organisation AG-KALOUM).',
            },
          ],
        }),
      ),
    );

    renderSubscription(PAGE);
    expect(await screen.findByText('Remise en pourcentage (valeur négative), dans la limite de votre délégation.')).toBeInTheDocument();
    await userEvent.click(await screen.findByRole('button', { name: 'Tarifer' }));

    const field = await screen.findByLabelText('Remise commerciale');
    expect(field).toHaveAttribute('aria-invalid', 'true');
    expect(document.getElementById(field.getAttribute('aria-describedby') ?? '')?.textContent).toBe(
      'Remise de 12 % refusée : au-delà du plafond de 10 % de votre délégation (organisation AG-KALOUM).',
    );
  });

  it('le_renvoi_s_accorde_au_nom_de_la_souscription', async () => {
    const reason = 'Arbitre absent, client en attente au guichet';
    let current = { quote: referredOnBehalf(), etag: '"1"' };
    const calls: { ifMatch: string | null; body: unknown }[] = [];
    serve(() => current);
    server.use(
      http.post(`${QUOTE}/referral-approval`, async ({ request }) => {
        calls.push({ ifMatch: request.headers.get('If-Match'), body: await request.json() });
        current = {
          quote: {
            ...referred(false),
            status: 'PRICED',
            referral: { level: 2, decidedBy: 'awa', decidedAt: '2027-01-09T11:05:00Z', comment: 'Véhicule expertisé.' },
            _links: { ...BASE_LINKS, update: { href: SELF } },
          },
          etag: '"2"',
        };
        return HttpResponse.json(current.quote, { headers: { ETag: '"2"' } });
      }),
    );

    renderSubscription(PAGE, ['TENANT_ADMIN']);
    const decision = await screen.findByRole('region', { name: 'Arbitrage du renvoi' });
    expect(within(decision).queryByRole('button', { name: 'Accorder le renvoi' })).not.toBeInTheDocument();
    await userEvent.type(within(decision).getByLabelText('Commentaire'), 'Véhicule expertisé.');
    await userEvent.click(within(decision).getByRole('button', { name: 'Accorder au nom de la souscription…' }));
    const dialog = screen.getByRole('dialog', { name: 'Accorder le renvoi au nom de la souscription' });
    expect(text(dialog)).toContain('Vous agissez au nom de : les agents souscripteurs');
    await validateOnBehalf(dialog, reason);

    expect(await screen.findByText(/Renvoi de niveau 2 accordé par awa le 9 janv. 2027/)).toBeInTheDocument();
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    expect(calls).toEqual([
      { ifMatch: '"1"', body: { comment: 'Véhicule expertisé.', onBehalf: { reason, code: ADMIN_CODE } } },
    ]);
  });

  it('le_renvoi_se_refuse_au_nom_de_la_souscription_avec_un_motif', async () => {
    const reason = 'Arbitre absent, client en attente au guichet';
    let current = { quote: referredOnBehalf(), etag: '"1"' };
    const calls: { ifMatch: string | null; body: unknown }[] = [];
    serve(() => current);
    server.use(
      http.post(`${QUOTE}/referral-rejection`, async ({ request }) => {
        calls.push({ ifMatch: request.headers.get('If-Match'), body: await request.json() });
        current = {
          quote: {
            ...referred(false),
            status: 'DECLINED',
            referral: { level: 2, decidedBy: 'awa', decidedAt: '2027-01-09T11:05:00Z', comment: 'Risque hors appétit.' },
            _links: BASE_LINKS,
          },
          etag: '"2"',
        };
        return HttpResponse.json(current.quote, { headers: { ETag: '"2"' } });
      }),
    );

    renderSubscription(PAGE, ['TENANT_ADMIN']);
    const decision = await screen.findByRole('region', { name: 'Arbitrage du renvoi' });
    await userEvent.click(within(decision).getByRole('button', { name: 'Refuser au nom de la souscription…' }));
    await userEvent.click(within(decision).getByRole('button', { name: 'Confirmer le refus au nom de la souscription…' }));
    expect(within(decision).getByText('Indiquez le motif du refus.')).toBeInTheDocument();
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    await userEvent.type(within(decision).getByLabelText('Motif du refus'), 'Risque hors appétit.');
    await userEvent.click(within(decision).getByRole('button', { name: 'Confirmer le refus au nom de la souscription…' }));
    await validateOnBehalf(screen.getByRole('dialog', { name: 'Refuser le renvoi au nom de la souscription' }), reason);

    expect(await screen.findByText(/Renvoi refusé par awa le 9 janv. 2027/)).toBeInTheDocument();
    expect(calls).toEqual([
      { ifMatch: '"1"', body: { comment: 'Risque hors appétit.', onBehalf: { reason, code: ADMIN_CODE } } },
    ]);
  });
});
