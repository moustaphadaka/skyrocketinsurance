import type { Quote } from '@skyrocket/api-client';
import { screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';
import { setupServer } from 'msw/node';
import { afterAll, afterEach, beforeAll, describe, expect, it } from 'vitest';
import { ADMIN_CODE, API, DIALLO, renderSubscription, validateOnBehalf } from '../clients/test-support';
import {
  ACCEPTABLE,
  ACCEPTED,
  awaitingCode,
  CATALOG,
  EVIDENCE,
  ISSUED,
  noDocuments,
  OFFER,
  pendingAcceptance,
  problem,
  text,
} from './fixtures';

const server = setupServer();
beforeAll(() => server.listen({ onUnhandledFrame: 'error' }));
afterEach(() => server.resetHandlers());
afterAll(() => server.close());

const QUOTE = `${API}/api/v1/quotes/${ISSUED.id}`;
const PAGE = `/souscription/devis/${ISSUED.id}`;

/** Heure (« 09:03 ») au fuseau du navigateur, comme l'écran l'affiche. */
function hour(value: string): string {
  return new Intl.DateTimeFormat('fr', { timeStyle: 'short' }).format(new Date(value));
}

/** Offre, catalogue, client, historique et révisions servis ; le devis lu est celui que renvoie `current`. */
function serve(current: () => { quote: Quote; etag: string }) {
  server.use(
    http.get(`${API}/api/v1/catalog/products`, () => HttpResponse.json(CATALOG)),
    http.get(`${API}/api/v1/catalog/products/AUTO-PART-GN/versions/0.1/offer`, () => HttpResponse.json(OFFER)),
    http.get(`${API}/api/v1/parties/${DIALLO.id}`, () => HttpResponse.json(DIALLO, { headers: { ETag: '"0"' } })),
    http.get(`${API}/api/v1/quotes/:id/history`, () => HttpResponse.json({ items: [], _links: { self: { href: '/x' } } })),
    http.get(`${API}/api/v1/quotes/:id/revisions`, () => HttpResponse.json({ items: [], _links: { self: { href: '/x' } } })),
    noDocuments,
    http.get(`${API}/api/v1/quotes`, () => HttpResponse.json({ items: [], nextCursor: null, _links: { self: { href: '/x' } } })),
    http.get(`${QUOTE}/evidence`, () => HttpResponse.json(EVIDENCE)),
    http.get(QUOTE, () => {
      const { quote, etag } = current();
      return HttpResponse.json(quote, { headers: { ETag: etag } });
    }),
  );
}

describe('acceptation du devis par code', () => {
  it('envoie_le_code_par_le_canal_choisi', async () => {
    let current = { quote: ACCEPTABLE, etag: '"3"' };
    const calls: { ifMatch: string | null; key: string | null; body: unknown }[] = [];
    const pending = pendingAcceptance('WHATSAPP');
    serve(() => current);
    server.use(
      http.post(`${QUOTE}/acceptance-request`, async ({ request }) => {
        calls.push({
          ifMatch: request.headers.get('If-Match'),
          key: request.headers.get('Idempotency-Key'),
          body: await request.json(),
        });
        current = { quote: awaitingCode(pending), etag: '"4"' };
        return HttpResponse.json(current.quote, { headers: { ETag: '"4"' } });
      }),
    );

    renderSubscription(PAGE);
    const panel = await screen.findByRole('region', { name: 'Acceptation du client' });
    expect(within(panel).getByRole('radio', { name: 'SMS' })).toBeChecked();
    await userEvent.click(within(panel).getByRole('radio', { name: 'WhatsApp' }));
    await userEvent.click(within(panel).getByRole('button', { name: 'Envoyer le code' }));

    expect(
      await within(panel).findByText(
        `Code envoyé par WhatsApp au +224 621 00 00 12 à ${hour(pending.sentAt)}, valable jusqu’à ${hour(pending.expiresAt)}.`,
      ),
    ).toBeInTheDocument();
    expect(within(panel).getByLabelText('Code reçu par le client')).toBeInTheDocument();
    expect(calls).toEqual([{ ifMatch: '"3"', key: expect.any(String), body: { channel: 'WHATSAPP' } }]);
  });

  it('valide_l_acceptation_avec_le_code', async () => {
    let current = { quote: awaitingCode(), etag: '"4"' };
    const calls: { ifMatch: string | null; body: unknown }[] = [];
    serve(() => current);
    server.use(
      http.post(`${QUOTE}/acceptance`, async ({ request }) => {
        calls.push({ ifMatch: request.headers.get('If-Match'), body: await request.json() });
        current = { quote: ACCEPTED, etag: '"5"' };
        return HttpResponse.json(ACCEPTED, { headers: { ETag: '"5"' } });
      }),
    );

    renderSubscription(PAGE);
    const panel = await screen.findByRole('region', { name: 'Acceptation du client' });
    const field = within(panel).getByLabelText('Code reçu par le client');
    expect(field).toHaveAttribute('inputmode', 'numeric');
    expect(field).toHaveAttribute('autocomplete', 'one-time-code');
    expect(within(panel).getByRole('button', { name: 'Renvoyer un code' })).toBeDisabled();
    await userEvent.type(field, '482915');
    await userEvent.click(within(panel).getByRole('button', { name: 'Valider l’acceptation' }));

    expect(
      await within(panel).findByText(
        /^Accepté le 11 janv\. 2027.* par code envoyé par SMS au \+224 621 00 00 12, saisi par agent\.$/,
      ),
    ).toBeInTheDocument();
    expect(screen.getByText('Accepté')).toBeInTheDocument();
    expect(within(panel).queryByLabelText('Code reçu par le client')).not.toBeInTheDocument();
    expect(await screen.findByRole('region', { name: 'Dossier de preuve' })).toBeInTheDocument();
    expect(calls).toEqual([{ ifMatch: '"4"', body: { code: '482915' } }]);
  });

  it('un_code_faux_s_affiche_sous_le_champ', async () => {
    let current = { quote: awaitingCode(), etag: '"4"' };
    serve(() => current);
    server.use(
      http.post(`${QUOTE}/acceptance`, () => {
        current = { quote: awaitingCode({ ...pendingAcceptance(), attemptsLeft: 4 }), etag: '"4"' };
        return problem(400, 'VALIDATION_FAILED', {
          detail: 'La saisie est invalide.',
          errors: [{ pointer: '/code', code: 'INVALID_CODE', message: 'Code incorrect : encore 4 essais.' }],
        });
      }),
    );

    renderSubscription(PAGE);
    const panel = await screen.findByRole('region', { name: 'Acceptation du client' });
    const field = within(panel).getByLabelText('Code reçu par le client');
    await userEvent.type(field, '111111');
    await userEvent.click(within(panel).getByRole('button', { name: 'Valider l’acceptation' }));

    expect(await within(panel).findByText('Code incorrect : encore 4 essais.')).toBeInTheDocument();
    expect(field).toHaveAttribute('aria-invalid', 'true');
    expect(field).toHaveAccessibleDescription(/Code incorrect : encore 4 essais\./);
    expect(within(panel).queryByRole('alert')).not.toBeInTheDocument();
  });

  it('un_code_saisi_compte_six_chiffres', async () => {
    serve(() => ({ quote: awaitingCode(), etag: '"4"' }));

    renderSubscription(PAGE);
    const panel = await screen.findByRole('region', { name: 'Acceptation du client' });
    const field = within(panel).getByLabelText('Code reçu par le client');
    await userEvent.type(field, '12a4');
    await userEvent.click(within(panel).getByRole('button', { name: 'Valider l’acceptation' }));

    expect(field).toHaveValue('124');
    expect(await within(panel).findByText('Le code compte 6 chiffres.')).toBeInTheDocument();
  });

  it('trop_de_demandes_s_affiche_en_alerte', async () => {
    serve(() => ({ quote: ACCEPTABLE, etag: '"3"' }));
    server.use(
      http.post(`${QUOTE}/acceptance-request`, () =>
        problem(429, 'TOO_MANY_REQUESTS', {
          detail: 'Trois codes sont déjà partis dans l’heure : réessayez dans 12 min.',
          retryAfterSeconds: 720,
        }),
      ),
    );

    renderSubscription(PAGE);
    const panel = await screen.findByRole('region', { name: 'Acceptation du client' });
    await userEvent.click(within(panel).getByRole('button', { name: 'Envoyer le code' }));

    expect(await within(panel).findByRole('alert')).toHaveTextContent(
      'Trois codes sont déjà partis dans l’heure : réessayez dans 12 min.',
    );
  });

  it('sans_telephone_explique_quoi_faire', async () => {
    serve(() => ({ quote: { ...ISSUED, acceptanceChannels: [] }, etag: '"3"' }));

    renderSubscription(PAGE);
    const panel = await screen.findByRole('region', { name: 'Acceptation du client' });

    expect(within(panel).getByText('Ajoutez un téléphone au client pour recueillir son acceptation.')).toBeInTheDocument();
    expect(within(panel).queryByRole('button', { name: 'Envoyer le code' })).not.toBeInTheDocument();
  });

  it('un_devis_accepte_montre_son_dossier_de_preuve', async () => {
    serve(() => ({ quote: ACCEPTED, etag: '"5"' }));

    renderSubscription(PAGE);
    const file = await screen.findByRole('region', { name: 'Dossier de preuve' });

    expect(await within(file).findByText('Intégrité vérifiée')).toBeInTheDocument();
    const steps = within(file).getAllByRole('listitem', { name: /^Étape/ });
    expect(steps.map((step) => within(step).getByRole('heading').textContent)).toEqual([
      'Documents présentés',
      'Code envoyé',
      'Consentement donné',
    ]);
    const first = text(steps[0]!);
    expect(first).toContain(hour('2027-01-11T09:00:00Z'));
    expect(first).toContain('par agent');
    expect(first).toContain('Devis DEV-2027-000001 R1 · 3f9a1c2b7d4e');
    expect(first).toContain('Déclaration du risque · 0a1b2c3d4e5f');
    expect(first).toContain('Adresse IP : 203.0.113.7');
    expect(first).toContain('Appareil : Mozilla/5.0 (X11; Linux x86_64) Firefox/140.0');
    expect(text(file)).toContain('Cachet Ed25519, clé 4f1c2a9b8e7d6c5b');
  });

  it('un_devis_accepte_au_nom_du_client_dit_par_qui_et_pourquoi', async () => {
    const onBehalf: Quote = {
      ...ACCEPTED,
      acceptance: {
        method: 'ADMIN_ON_BEHALF',
        acceptedAt: '2027-01-11T09:03:00Z',
        acceptedBy: 'awa',
        onBehalfReason: 'Client en zone sans réseau, accord donné au guichet',
      },
    };
    serve(() => ({ quote: onBehalf, etag: '"5"' }));

    renderSubscription(PAGE);
    const panel = await screen.findByRole('region', { name: 'Acceptation du client' });

    expect(
      await within(panel).findByText(
        /^Accepté le 11 janv\. 2027.* par awa au nom du client — motif : Client en zone sans réseau, accord donné au guichet\.$/,
      ),
    ).toBeInTheDocument();
    expect(text(panel)).not.toContain('par code envoyé');
  });

  it('un_dossier_altere_signale_l_etape_rompue', async () => {
    serve(() => ({ quote: ACCEPTED, etag: '"5"' }));
    server.use(
      http.get(`${QUOTE}/evidence`, () =>
        HttpResponse.json({ ...EVIDENCE, integrity: { verified: false, brokenAt: 2, reason: 'HASH_MISMATCH' } }),
      ),
    );

    renderSubscription(PAGE);
    const file = await screen.findByRole('region', { name: 'Dossier de preuve' });

    expect(await within(file).findByText('Intégrité rompue à l’étape 2')).toBeInTheDocument();
  });

  it('l_administrateur_accepte_au_nom_du_client', async () => {
    const reason = 'Client en zone sans réseau, accord donné au guichet';
    let current: { quote: Quote; etag: string } = {
      quote: { ...ISSUED, _links: { ...ISSUED._links, acceptOnBehalf: { href: `/api/v1/quotes/${ISSUED.id}/acceptance` } } },
      etag: '"3"',
    };
    const calls: { ifMatch: string | null; body: unknown }[] = [];
    serve(() => current);
    server.use(
      http.post(`${QUOTE}/acceptance`, async ({ request }) => {
        calls.push({ ifMatch: request.headers.get('If-Match'), body: await request.json() });
        current = {
          quote: {
            ...ACCEPTED,
            acceptance: { method: 'ADMIN_ON_BEHALF', acceptedAt: '2027-01-11T09:03:00Z', acceptedBy: 'awa', onBehalfReason: reason },
          },
          etag: '"4"',
        };
        return HttpResponse.json(current.quote, { headers: { ETag: '"4"' } });
      }),
    );

    renderSubscription(PAGE, ['TENANT_ADMIN']);
    const panel = await screen.findByRole('region', { name: 'Acceptation du client' });
    await userEvent.click(within(panel).getByRole('button', { name: 'Valider au nom du client…' }));
    const dialog = screen.getByRole('dialog', { name: 'Accepter le devis au nom du client' });
    expect(text(dialog)).toContain('Vous agissez au nom de : Mamadou DIALLO');
    await validateOnBehalf(dialog, reason);

    expect(
      await within(panel).findByText(/par awa au nom du client — motif : Client en zone sans réseau, accord donné au guichet\.$/),
    ).toBeInTheDocument();
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    expect(calls).toEqual([{ ifMatch: '"3"', body: { onBehalf: { reason, code: ADMIN_CODE } } }]);
  });
});
