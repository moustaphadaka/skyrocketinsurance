import type { QuoteDocuments } from '@skyrocket/api-client';
import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';
import { setupServer } from 'msw/node';
import { afterAll, afterEach, beforeAll, describe, expect, it } from 'vitest';
import { API, DIALLO, renderSubscription } from '../clients/test-support';
import { BINDABLE, BOUND, CONFIRMED_CASH } from '../policies/policy-fixtures';
import {
  CATALOG,
  EVIDENCE,
  NO_DOCUMENTS,
  OFFER,
  payments,
  piece,
  pieceToReview,
  PRICED,
  problem,
  quoteDocuments,
  text,
} from './fixtures';

const server = setupServer();
beforeAll(() => server.listen({ onUnhandledFrame: 'error' }));
afterEach(() => server.resetHandlers());
afterAll(() => server.close());

const QUOTE = `${API}/api/v1/quotes/${PRICED.id}`;
const DOCUMENTS = `${QUOTE}/documents`;
const PAGE = `/souscription/devis/${PRICED.id}`;
const empty = { items: [], _links: { self: { href: '/x' } } };

/** Devis `quote` et ses lectures servis ; les pièces du dossier sont celles que renvoie `documents`. */
function serve(documents: () => QuoteDocuments, quote = PRICED) {
  server.use(
    http.get(`${API}/api/v1/catalog/products`, () => HttpResponse.json(CATALOG)),
    http.get(`${API}/api/v1/catalog/products/AUTO-PART-GN/versions/0.1/offer`, () => HttpResponse.json(OFFER)),
    http.get(`${API}/api/v1/parties/${DIALLO.id}`, () => HttpResponse.json(DIALLO, { headers: { ETag: '"0"' } })),
    http.get(`${API}/api/v1/quotes/:id/history`, () => HttpResponse.json(empty)),
    http.get(`${API}/api/v1/quotes/:id/revisions`, () => HttpResponse.json(empty)),
    http.get(`${QUOTE}/evidence`, () => HttpResponse.json(EVIDENCE)),
    http.get(`${API}/api/v1/payment-requests`, () => HttpResponse.json(payments([CONFIRMED_CASH]))),
    http.get(QUOTE, () => HttpResponse.json(quote, { headers: { ETag: '"9"' } })),
    http.get(DOCUMENTS, () => HttpResponse.json(documents())),
  );
}

async function panel() {
  return screen.findByRole('region', { name: 'Pièces du dossier' });
}

/** Ligne de la pièce `label` dans la section. */
async function row(label: string) {
  const section = await panel();
  const item = within(section)
    .getAllByRole('listitem')
    .find((element) => within(element).queryByText(label, { selector: 'strong' }));
  if (!item) {
    throw new Error(`Pièce absente : ${label}`);
  }
  return item;
}

describe('pièces du dossier du devis', () => {
  it('les_pieces_requises_s_affichent_avec_leur_statut', async () => {
    serve(() => quoteDocuments({ IDENTITY: piece('IDENTITY') }));
    renderSubscription(PAGE);

    const identity = await row('Pièce d’identité');
    expect(text(identity)).toContain('Validée');
    expect(text(identity)).toContain('DIALLO');
    expect(text(identity)).toContain('GN1234567');
    const registration = await row('Carte grise');
    expect(text(registration)).toContain('À fournir');
    expect(text(await row('Photo du véhicule'))).toContain('facultative');
    const input = within(registration).getByLabelText('Envoyer la pièce : Carte grise');
    expect(input.getAttribute('accept')).toBe('image/jpeg,image/png,application/pdf');
  });

  it('l_envoi_d_une_piece_l_affiche_en_analyse', async () => {
    let uploaded = false;
    const pending = piece('VEHICLE_REGISTRATION', {
      status: 'PENDING',
      fileName: 'carte-grise.png',
      mediaType: 'image/png',
      fields: [],
      version: 0,
    });
    const calls: { key: string | null; type: string; contentType: string | null; body: string }[] = [];
    serve(() => quoteDocuments(uploaded ? { VEHICLE_REGISTRATION: pending } : {}));
    server.use(
      http.post(DOCUMENTS, async ({ request }) => {
        const contentType = request.headers.get('Content-Type');
        const body = await request.text();
        calls.push({ key: request.headers.get('Idempotency-Key'), type: '', contentType, body });
        uploaded = true;
        return HttpResponse.json(pending, { status: 202, headers: { ETag: '"0"', Location: pending._links.self.href } });
      }),
    );
    renderSubscription(PAGE);

    const registration = await row('Carte grise');
    await userEvent.upload(
      within(registration).getByLabelText('Envoyer la pièce : Carte grise'),
      new File([new Uint8Array([137, 80, 78, 71])], 'carte-grise.png', { type: 'image/png' }),
    );

    await waitFor(async () => expect(text(await row('Carte grise'))).toContain('Analyse en cours'));
    expect(calls).toHaveLength(1);
    expect(calls[0]?.key).toBeTruthy();
    expect(calls[0]?.contentType).toMatch(/^multipart\/form-data; boundary=/);
    expect(calls[0]?.body).toContain('name="type"\r\n\r\nVEHICLE_REGISTRATION');
    expect(calls[0]?.body).toContain('name="file"; filename="carte-grise.png"\r\nContent-Type: image/png');
  });

  it('une_piece_refusee_affiche_sa_consigne', async () => {
    serve(() =>
      quoteDocuments({
        IDENTITY: piece('IDENTITY', {
          status: 'REJECTED',
          instruction: 'Photo floue : reprenez la pièce à plat, sans reflet, les quatre coins visibles.',
          fields: [],
        }),
      }),
    );
    renderSubscription(PAGE);

    const identity = await row('Pièce d’identité');
    expect(text(identity)).toContain('Refusée');
    expect(text(identity)).toContain('Photo floue : reprenez la pièce à plat');
    expect(within(identity).queryByRole('button', { name: 'Valider la pièce' })).toBeNull();
  });

  it('l_agent_valide_une_piece_a_verifier_avec_un_motif', async () => {
    let decided = false;
    const toReview = pieceToReview('IDENTITY');
    const validated = piece('IDENTITY', { decidedBy: 'agent', reason: 'Vérifiée sur l’original', version: 2 });
    const calls: { ifMatch: string | null; key: string | null; body: unknown }[] = [];
    serve(() => quoteDocuments({ IDENTITY: decided ? validated : toReview }));
    server.use(
      http.post(`${DOCUMENTS}/:pieceId/decision`, async ({ request }) => {
        calls.push({
          ifMatch: request.headers.get('If-Match'),
          key: request.headers.get('Idempotency-Key'),
          body: await request.json(),
        });
        decided = true;
        return HttpResponse.json(validated, { headers: { ETag: '"2"' } });
      }),
    );
    renderSubscription(PAGE);

    const identity = await row('Pièce d’identité');
    expect(text(identity)).toContain('À vérifier');
    expect(text(identity)).toContain('Le nom lu ne correspond pas au souscripteur');
    await userEvent.click(within(identity).getByRole('button', { name: 'Valider la pièce' }));
    await userEvent.type(within(identity).getByLabelText('Motif de la décision'), 'Vérifiée sur l’original');
    await userEvent.click(within(identity).getByRole('button', { name: 'Confirmer' }));

    await waitFor(async () => expect(text(await row('Pièce d’identité'))).toContain('Validée'));
    expect(calls).toEqual([{ ifMatch: '"1"', key: expect.any(String), body: { decision: 'VALIDATED', reason: 'Vérifiée sur l’original' } }]);
  });

  it('le_motif_de_decision_est_obligatoire', async () => {
    let posted = 0;
    serve(() => quoteDocuments({ IDENTITY: pieceToReview('IDENTITY') }));
    server.use(
      http.post(`${DOCUMENTS}/:pieceId/decision`, () => {
        posted += 1;
        return problem(400, 'VALIDATION_FAILED');
      }),
    );
    renderSubscription(PAGE);

    const identity = await row('Pièce d’identité');
    await userEvent.click(within(identity).getByRole('button', { name: 'Refuser la pièce' }));
    await userEvent.click(within(identity).getByRole('button', { name: 'Confirmer' }));

    expect(within(identity).getByText('Indiquez le motif de la décision.')).toBeTruthy();
    expect(within(identity).getByLabelText('Motif de la décision')).toHaveAttribute('aria-invalid', 'true');
    expect(posted).toBe(0);
    await userEvent.click(within(identity).getByRole('button', { name: 'Annuler' }));
    expect(within(identity).queryByLabelText('Motif de la décision')).toBeNull();
  });

  it('l_emission_attend_les_pieces', async () => {
    serve(() => quoteDocuments({ IDENTITY: piece('IDENTITY') }), BINDABLE);
    renderSubscription(PAGE);

    const bind = await screen.findByRole('region', { name: 'Émission' });
    await waitFor(() => expect(text(bind)).toContain('Pièces à valider avant l’émission : Carte grise.'));
    expect(within(bind).getByRole('button', { name: 'Émettre le contrat' })).toBeDisabled();
  });

  it('un_produit_sans_politique_n_affiche_pas_la_section', async () => {
    serve(() => NO_DOCUMENTS, BINDABLE);
    renderSubscription(PAGE);

    const bind = await screen.findByRole('region', { name: 'Émission' });
    expect(within(bind).getByRole('button', { name: 'Émettre le contrat' })).toBeEnabled();
    expect(screen.queryByRole('region', { name: 'Pièces du dossier' })).toBeNull();
  });

  it('un_devis_converti_ne_propose_plus_d_envoi', async () => {
    serve(() => quoteDocuments({ IDENTITY: piece('IDENTITY') }), BOUND);
    renderSubscription(PAGE);

    const identity = await row('Pièce d’identité');
    expect(text(identity)).toContain('Validée');
    expect(within(await panel()).queryByLabelText(/Envoyer la pièce/)).toBeNull();
  });
});
