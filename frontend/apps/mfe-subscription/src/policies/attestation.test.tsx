import { cleanup, screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';
import { setupServer } from 'msw/node';
import { afterAll, afterEach, beforeAll, describe, expect, it } from 'vitest';
import { API, renderSubscription } from '../clients/test-support';
import { OFFER, text } from '../quotes/fixtures';
import {
  attestation,
  ATTESTATION_ID,
  POLICY_ID,
  policy,
  policyCommissions,
  revokedAttestation,
  VERIFICATION_URL,
} from './policy-fixtures';

const server = setupServer();
beforeAll(() => server.listen({ onUnhandledFrame: 'error' }));
afterEach(() => {
  cleanup();
  server.resetHandlers();
});
afterAll(() => server.close());

const POLICY = `${API}/api/v1/policies/${POLICY_ID}`;

/** Contrat, offre et attestation servis ; renvoie la fonction qui remplace l'attestation servie. */
function serve(initial: ReturnType<typeof attestation> | null, etag = '"0"') {
  let current = initial;
  let currentEtag = etag;
  server.use(
    http.get(`${API}/api/v1/catalog/products/AUTO-PART-GN/versions/0.1/offer`, () => HttpResponse.json(OFFER)),
    http.get(POLICY, () => HttpResponse.json(policy(), { headers: { ETag: '"0"' } })),
    http.get(`${POLICY}/commissions`, () => HttpResponse.json(policyCommissions())),
    http.get(`${POLICY}/attestation`, () =>
      current === null
        ? HttpResponse.json(
            { type: 'about:blank', title: 'Ressource introuvable', status: 404, code: 'RESOURCE_NOT_FOUND', retryable: false },
            { status: 404, headers: { 'Content-Type': 'application/problem+json' } },
          )
        : HttpResponse.json(current, { headers: { ETag: currentEtag } }),
    ),
  );
  return (next: ReturnType<typeof attestation>, nextEtag: string) => {
    current = next;
    currentEtag = nextEtag;
  };
}

async function section() {
  return screen.findByRole('region', { name: 'Attestation d’assurance' });
}

describe('attestation de la page Contrat', () => {
  it('la_page_contrat_montre_l_attestation_valide_et_son_lien_de_verification', async () => {
    serve(attestation());
    renderSubscription(`/souscription/contrats/${POLICY_ID}`);

    const panel = await section();
    expect(await within(panel).findByText('ATT-2027-000001')).toBeTruthy();
    expect(text(panel)).toContain('Valide');
    expect(text(panel)).toContain('RC-4521-AB');
    expect(text(panel)).toContain('SkyRocket Guinée');
    const link = within(panel).getByRole('link', { name: /Vérifier en ligne/ });
    expect(link.getAttribute('href')).toBe(VERIFICATION_URL);
    expect(link.getAttribute('target')).toBe('_blank');
    expect(link.getAttribute('rel')).toContain('noopener');
    const documents = screen.getByRole('region', { name: 'Documents' });
    expect(within(documents).getByRole('button', { name: 'Télécharger Attestation d’assurance' })).toBeTruthy();
  });

  it('l_administrateur_revoque_l_attestation_avec_un_motif', async () => {
    const calls: { ifMatch: string | null; key: string | null; body: unknown }[] = [];
    const replace = serve(attestation({}, true));
    server.use(
      http.post(`${API}/api/v1/attestations/${ATTESTATION_ID}/revocation`, async ({ request }) => {
        calls.push({
          ifMatch: request.headers.get('If-Match'),
          key: request.headers.get('Idempotency-Key'),
          body: await request.json(),
        });
        replace(revokedAttestation(), '"1"');
        return HttpResponse.json(revokedAttestation(), { headers: { ETag: '"1"' } });
      }),
    );
    renderSubscription(`/souscription/contrats/${POLICY_ID}`, ['TENANT_ADMIN']);

    const panel = await section();
    await userEvent.click(await within(panel).findByRole('button', { name: 'Annuler l’attestation' }));
    expect(text(panel)).toContain('aussitôt');
    await userEvent.click(within(panel).getByRole('button', { name: 'Confirmer l’annulation' }));
    expect(within(panel).getByText('Indiquez le motif de l’annulation.')).toBeTruthy();
    expect(calls).toHaveLength(0);

    await userEvent.type(within(panel).getByLabelText('Motif de l’annulation'), 'Émise sur le mauvais véhicule');
    await userEvent.click(within(panel).getByRole('button', { name: 'Confirmer l’annulation' }));

    expect(await within(panel).findByText('Annulée')).toBeTruthy();
    expect(calls).toHaveLength(1);
    expect(calls[0]?.ifMatch).toBe('"0"');
    expect(calls[0]?.key).toBeTruthy();
    expect(calls[0]?.body).toEqual({ reason: 'Émise sur le mauvais véhicule' });
    expect(text(panel)).toContain('Émise sur le mauvais véhicule');
    expect(within(panel).queryByRole('button', { name: 'Annuler l’attestation' })).toBeNull();
  });

  it('l_agent_ne_voit_pas_la_revocation', async () => {
    serve(attestation());
    renderSubscription(`/souscription/contrats/${POLICY_ID}`, ['UNDERWRITER']);

    const panel = await section();
    expect(await within(panel).findByText('ATT-2027-000001')).toBeTruthy();
    expect(within(panel).queryByRole('button', { name: 'Annuler l’attestation' })).toBeNull();
    expect(within(panel).queryByLabelText('Motif de l’annulation')).toBeNull();
  });

  it('une_attestation_annulee_affiche_le_motif', async () => {
    serve(revokedAttestation(), '"1"');
    renderSubscription(`/souscription/contrats/${POLICY_ID}`, ['BROKER']);

    const panel = await section();
    expect(await within(panel).findByText('Annulée')).toBeTruthy();
    expect(text(panel)).toContain('adm');
    expect(text(panel)).toContain('Émise sur le mauvais véhicule');
    expect(within(panel).getByRole('link', { name: /Vérifier en ligne/ })).toBeTruthy();
  });

  it('un_contrat_sans_attestation_le_dit_sans_erreur', async () => {
    serve(null);
    renderSubscription(`/souscription/contrats/${POLICY_ID}`);

    const panel = await section();
    expect(await within(panel).findByText('Aucune attestation n’a été délivrée pour ce contrat.')).toBeTruthy();
    expect(within(panel).queryByRole('alert')).toBeNull();
  });
});
