import type { DocumentPiece, DocumentReview } from '@skyrocket/api-client';
import { fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { delay, http, HttpResponse } from 'msw';
import { setupServer } from 'msw/node';
import { afterAll, afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';
import App from './App';

const API = 'http://api.test';
const server = setupServer();
beforeAll(() => server.listen({ onUnhandledFrame: 'error' }));
afterEach(() => server.resetHandlers());
afterAll(() => server.close());
beforeEach(() => {
  URL.createObjectURL = vi.fn(() => 'blob:piece');
  URL.revokeObjectURL = vi.fn();
});

const QUOTE = '0194e1c2-0000-7000-8000-0000000000a1';
const PIECE = '0194e9d1-0000-7000-8000-0000000000b1';
const SELF = `/api/v1/quotes/${QUOTE}/documents/${PIECE}`;
const MISREAD = 'VF1RFBOOX56789012';
const VIN = 'VF1RFB00X56789012';

function piece(extra: Partial<DocumentPiece> = {}): DocumentPiece {
  return {
    id: PIECE,
    type: 'VEHICLE_REGISTRATION',
    label: 'Carte grise',
    status: 'TO_REVIEW',
    fileName: 'carte-grise.jpg',
    mediaType: 'image/jpeg',
    size: 120_000,
    uploadedAt: '2026-12-26T09:00:00Z',
    uploadedBy: 'agent',
    decidedAt: '2026-12-26T09:00:05Z',
    decidedBy: 'docai',
    instruction: 'Le VIN lu ne correspond pas au devis : un agent vérifiera la carte grise.',
    checks: [
      { code: 'SHARPNESS', outcome: 'PASSED' },
      { code: 'VIN', outcome: 'FAILED', message: 'Le VIN lu ne correspond pas au devis.' },
    ],
    fields: [
      { name: 'plate', value: 'RC-4521-AB', confidence: 0.97, box: { x: 380, y: 150, width: 300, height: 30 } },
      { name: 'vin', value: MISREAD, confidence: 0.62, box: { x: 380, y: 176, width: 300, height: 30 } },
      { name: 'fiscalPower', value: '7', confidence: 0.95 },
    ],
    version: 1,
    _links: { self: { href: SELF }, decide: { href: `${SELF}/decision` } },
    ...extra,
  };
}

function serve(current: DocumentPiece = piece()) {
  server.use(
    http.get(`${API}${SELF}`, () => HttpResponse.json(current, { headers: { ETag: `"${current.version}"` } })),
    http.get(`${API}${SELF}/image`, () => new HttpResponse(new Uint8Array([0xff, 0xd8, 0xff]), { headers: { 'Content-Type': 'image/jpeg' } })),
  );
}

function renderReview() {
  window.history.replaceState(null, '', `/revue-pieces/devis/${QUOTE}/pieces/${PIECE}`);
  render(<App apiBaseUrl={API} locale="fr" getAccessToken={async () => 'jeton'} basePath="/revue-pieces" roles={['UNDERWRITER']} />);
}

/** Image chargée à sa taille réelle : le calque des zones prend ses dimensions. */
async function loadedImage() {
  const image = await screen.findByRole('img', { name: 'Carte grise' });
  Object.defineProperty(image, 'naturalWidth', { value: 2500, configurable: true });
  Object.defineProperty(image, 'naturalHeight', { value: 1580, configurable: true });
  fireEvent.load(image);
  return image;
}

describe('page de revue', () => {
  it('l_image_et_les_zones_s_affichent', async () => {
    serve();

    renderReview();

    const image = await loadedImage();
    expect(image).toHaveAttribute('src', 'blob:piece');
    const overlay = document.querySelector('svg.review-zones');
    expect(overlay).toHaveAttribute('viewBox', '0 0 2500 1580');
    const zones = overlay!.querySelectorAll('rect');
    expect(zones).toHaveLength(2);
    expect(zones[1]).toHaveAttribute('x', '380');
    expect(zones[1]).toHaveAttribute('y', '176');
    expect(screen.getByRole('heading', { name: 'Carte grise', level: 1 })).toBeInTheDocument();
    expect(screen.getByText('Le VIN lu ne correspond pas au devis.')).toBeInTheDocument();
    expect(screen.getByLabelText('VIN')).toHaveValue(MISREAD);
    expect(screen.getByText('Confiance 62 %')).toBeInTheDocument();
  });

  it('survoler_un_champ_surligne_sa_zone', async () => {
    serve();
    renderReview();
    await loadedImage();

    const zone = () => document.querySelector('svg.review-zones rect[data-field="vin"]');
    expect(zone()).toHaveAttribute('data-active', 'false');
    await userEvent.hover(screen.getByLabelText('VIN'));
    expect(zone()).toHaveAttribute('data-active', 'true');
    await userEvent.unhover(screen.getByLabelText('VIN'));
    expect(zone()).toHaveAttribute('data-active', 'false');
    await userEvent.click(screen.getByLabelText('Immatriculation'));
    expect(document.querySelector('svg.review-zones rect[data-field="plate"]')).toHaveAttribute('data-active', 'true');
  });

  it('corriger_et_verifier_montre_les_controles_rejoues', async () => {
    const bodies: unknown[] = [];
    serve();
    server.use(
      http.post(`${API}${SELF}/checks`, async ({ request }) => {
        bodies.push(await request.json());
        return HttpResponse.json({ status: 'VALIDATED', checks: [{ code: 'SHARPNESS', outcome: 'PASSED' }, { code: 'VIN', outcome: 'PASSED' }] });
      }),
    );
    renderReview();

    const vin = await screen.findByLabelText('VIN');
    await userEvent.clear(vin);
    await userEvent.type(vin, VIN);
    await userEvent.click(screen.getByRole('button', { name: 'Vérifier les corrections' }));

    const preview = await screen.findByRole('region', { name: 'Contrôles rejoués' });
    expect(preview).toHaveTextContent('Avec ces corrections, la pièce serait : Validée');
    expect(within(preview).getByText('VIN')).toBeInTheDocument();
    expect(bodies).toEqual([{ corrections: { vin: VIN } }]);
  });

  it('la_decision_envoie_les_corrections_et_le_motif', async () => {
    const seen: { ifMatch: string | null; body: unknown }[] = [];
    serve();
    server.use(
      http.post(`${API}${SELF}/decision`, async ({ request }) => {
        seen.push({ ifMatch: request.headers.get('If-Match'), body: await request.json() });
        const decided = piece({ status: 'VALIDATED', version: 2, _links: { self: { href: SELF } } });
        serve(decided);
        return HttpResponse.json(decided, { headers: { ETag: '"2"' } });
      }),
    );
    renderReview();

    const vin = await screen.findByLabelText('VIN');
    await userEvent.clear(vin);
    await userEvent.type(vin, VIN);
    await userEvent.click(screen.getByRole('radio', { name: 'Valider la pièce' }));
    await userEvent.type(screen.getByLabelText('Motif de la décision'), 'VIN relu sur la photo');
    await userEvent.click(screen.getByRole('button', { name: 'Enregistrer la décision' }));

    expect(await screen.findByText('Décision enregistrée.')).toBeInTheDocument();
    expect(seen).toEqual([
      { ifMatch: '"1"', body: { decision: 'VALIDATED', reason: 'VIN relu sur la photo', corrections: { vin: VIN } } },
    ]);
    await waitFor(() => expect(screen.queryByRole('button', { name: 'Enregistrer la décision' })).not.toBeInTheDocument());
  });

  it('le_motif_est_obligatoire', async () => {
    let calls = 0;
    serve();
    server.use(
      http.post(`${API}${SELF}/decision`, () => {
        calls++;
        return HttpResponse.json(piece());
      }),
    );
    renderReview();

    await userEvent.click(await screen.findByRole('radio', { name: 'Refuser la pièce' }));
    await userEvent.click(screen.getByRole('button', { name: 'Enregistrer la décision' }));

    expect(await screen.findByText('Le motif est obligatoire.')).toBeInTheDocument();
    expect(screen.getByLabelText('Motif de la décision')).toHaveAttribute('aria-invalid', 'true');
    expect(calls).toBe(0);
  });

  it('une_decision_concurrente_est_signalee', async () => {
    serve();
    server.use(
      http.post(`${API}${SELF}/decision`, () =>
        HttpResponse.json(
          { type: 'about:blank', title: 'Précondition échouée', status: 412, code: 'PRECONDITION_FAILED', detail: 'La pièce a changé.', retryable: false },
          { status: 412, headers: { 'Content-Type': 'application/problem+json' } },
        ),
      ),
    );
    renderReview();

    await userEvent.click(await screen.findByRole('radio', { name: 'Valider la pièce' }));
    await userEvent.type(screen.getByLabelText('Motif de la décision'), 'Vérifiée');
    await userEvent.click(screen.getByRole('button', { name: 'Enregistrer la décision' }));

    expect(await screen.findByRole('alert')).toHaveTextContent('Un autre agent a décidé de cette pièce entre-temps');
    expect(screen.getByRole('button', { name: 'Recharger la pièce' })).toBeInTheDocument();
  });

  it('l_audit_se_confirme_avec_un_motif', async () => {
    const seen: { ifMatch: string | null; body: unknown }[] = [];
    const sampled = piece({
      status: 'VALIDATED',
      checks: [{ code: 'VIN', outcome: 'PASSED' }],
      audit: { status: 'SAMPLED', afterIssue: false },
      _links: { self: { href: SELF }, audit: { href: `${SELF}/audit` } },
    });
    delete sampled.instruction;
    serve(sampled);
    server.use(
      http.post(`${API}${SELF}/audit`, async ({ request }) => {
        seen.push({ ifMatch: request.headers.get('If-Match'), body: await request.json() });
        const audited = {
          ...sampled,
          version: 2,
          audit: { status: 'CONFIRMED' as const, reason: 'Conforme', auditedBy: 'agent', auditedAt: '2026-12-26T10:00:00Z', afterIssue: false },
          _links: { self: { href: SELF } },
        };
        serve(audited);
        return HttpResponse.json(audited, { headers: { ETag: '"2"' } });
      }),
    );
    renderReview();

    expect(await screen.findByRole('heading', { name: 'Audit de la validation' })).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Enregistrer la décision' })).not.toBeInTheDocument();
    await userEvent.click(screen.getByRole('radio', { name: 'Confirmer la validation' }));
    await userEvent.type(screen.getByLabelText('Motif de l’audit'), 'Conforme');
    await userEvent.click(screen.getByRole('button', { name: 'Enregistrer l’audit' }));

    expect(await screen.findByText('Audit enregistré.')).toBeInTheDocument();
    expect(seen).toEqual([{ ifMatch: '"1"', body: { outcome: 'CONFIRMED', reason: 'Conforme' } }]);
    expect(await screen.findByText(/Validation confirmée par agent/)).toBeInTheDocument();
  });

  it('le_retour_a_la_file_ne_montre_plus_la_piece_auditee', async () => {
    const LICENCE = '0194e9d1-0000-7000-8000-0000000000b2';
    const queued = (pieceId: string, label: string): DocumentReview => ({
      pieceId,
      quoteId: QUOTE,
      quoteReference: 'DEV-2026-000001-1',
      partyName: 'DIALLO Mamadou',
      type: 'IDENTITY',
      label,
      status: 'VALIDATED',
      uploadedAt: '2026-12-26T09:00:00Z',
      queuedAt: '2026-12-26T09:00:05Z',
      dueAt: '2026-12-29T09:00:05Z',
      overdue: false,
      _links: {
        self: { href: `/api/v1/quotes/${QUOTE}/documents/${pieceId}` },
        image: { href: `/api/v1/quotes/${QUOTE}/documents/${pieceId}/image` },
        review: { href: `/revue-pieces/devis/${QUOTE}/pieces/${pieceId}` },
      },
    });
    const sampled = piece({
      type: 'IDENTITY',
      label: 'Pièce d’identité',
      status: 'VALIDATED',
      checks: [],
      audit: { status: 'SAMPLED', afterIssue: false },
      _links: { self: { href: SELF }, audit: { href: `${SELF}/audit` } },
    });
    delete sampled.instruction;
    serve(sampled);
    let lists = 0;
    server.use(
      // La file rechargée après l'audit arrive tard : l'écran ne doit pas montrer entre-temps la pièce auditée.
      http.get(`${API}/api/v1/document-reviews`, async () => {
        lists += 1;
        if (lists > 1) {
          await delay(2_000);
          return HttpResponse.json({ items: [queued(LICENCE, 'Permis de conduire')], nextCursor: null });
        }
        return HttpResponse.json({ items: [queued(PIECE, 'Pièce d’identité'), queued(LICENCE, 'Permis de conduire')], nextCursor: null });
      }),
      http.post(`${API}${SELF}/audit`, () => {
        const audited = {
          ...sampled,
          version: 2,
          audit: { status: 'CONFIRMED' as const, reason: 'Conforme', auditedBy: 'agent', auditedAt: '2026-12-26T10:00:00Z', afterIssue: false },
          _links: { self: { href: SELF } },
        };
        serve(audited);
        return HttpResponse.json(audited, { headers: { ETag: '"2"' } });
      }),
    );
    window.history.replaceState(null, '', '/revue-pieces?file=audit');
    render(<App apiBaseUrl={API} locale="fr" getAccessToken={async () => 'jeton'} basePath="/revue-pieces" roles={['UNDERWRITER']} />);

    const queue = await screen.findByRole('table', { name: 'Validations à auditer' });
    await userEvent.click(within(queue).getByRole('link', { name: 'Pièce d’identité' }));
    await userEvent.click(await screen.findByRole('radio', { name: 'Confirmer la validation' }));
    await userEvent.type(screen.getByLabelText('Motif de l’audit'), 'Conforme');
    await userEvent.click(screen.getByRole('button', { name: 'Enregistrer l’audit' }));
    expect(await screen.findByText('Audit enregistré.')).toBeInTheDocument();
    await userEvent.click(screen.getByRole('link', { name: /Retour à la file/ }));

    const back = await screen.findByRole('table', { name: 'Validations à auditer' });
    expect(within(back).getByRole('link', { name: 'Permis de conduire' })).toBeInTheDocument();
    expect(within(back).queryByRole('link', { name: 'Pièce d’identité' })).not.toBeInTheDocument();
  });
});
