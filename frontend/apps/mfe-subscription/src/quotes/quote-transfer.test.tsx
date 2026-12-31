import type { Quote } from '@skyrocket/api-client';
import { cleanup, screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';
import { setupServer } from 'msw/node';
import { afterAll, afterEach, beforeAll, describe, expect, it } from 'vitest';
import { ADMIN_CODE, API, DIALLO, renderSubscription, validateOnBehalf } from '../clients/test-support';
import { dateTime } from '../format';
import {
  ACCEPTED,
  CATALOG,
  COMPLEMENT_REQUEST,
  complementAsked,
  EVIDENCE,
  ISSUED,
  noDocuments,
  OFFER,
  READY_TO_BIND,
  text,
  TRANSFER_REJECTED,
  TRANSFERABLE,
  TRANSFERRED,
} from './fixtures';

const server = setupServer();
beforeAll(() => server.listen({ onUnhandledFrame: 'error' }));
afterEach(() => server.resetHandlers());
afterAll(() => server.close());

const QUOTE = `${API}/api/v1/quotes/${ISSUED.id}`;
const PAGE = `/souscription/devis/${ISSUED.id}`;

interface Call {
  path: string;
  ifMatch: string | null;
  key: string | null;
  body: string;
}

/** Offre, catalogue, client, historique, révisions et dossier servis ; le devis lu est celui que renvoie `current`. */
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

/** Action POST `action` du devis : note l'appel et répond `next()` avec l'ETag `etag`. */
function action(name: string, calls: Call[], next: () => { quote: Quote; etag: string }) {
  return http.post(`${QUOTE}/${name}`, async ({ request }) => {
    calls.push({
      path: name,
      ifMatch: request.headers.get('If-Match'),
      key: request.headers.get('Idempotency-Key'),
      body: await request.text(),
    });
    const { quote, etag } = next();
    return HttpResponse.json(quote, { headers: { ETag: etag } });
  });
}

async function panel() {
  return screen.findByRole('region', { name: 'Transmission' });
}

/** Devis transmis vu d'un administrateur qui n'est pas agent souscripteur : décider au nom de la souscription. */
function transferredOnBehalf(): Quote {
  const { claimTransfer: _claim, requestComplement: _request, rejectTransfer: _reject, ...links } = TRANSFERRED._links;
  return {
    ...TRANSFERRED,
    _links: {
      ...links,
      claimTransferOnBehalf: { href: `/api/v1/quotes/${ISSUED.id}/transfer-claim` },
      rejectTransferOnBehalf: { href: `/api/v1/quotes/${ISSUED.id}/transfer-rejection` },
    },
  };
}

describe('transmission du courtier vers l’agent', () => {
  it('le_courtier_transmet_le_devis_accepte', async () => {
    let current = { quote: TRANSFERABLE, etag: '"5"' };
    const calls: Call[] = [];
    serve(() => current);
    server.use(
      action('transfer', calls, () => {
        current = { quote: { ...TRANSFERRED, _links: ACCEPTED._links }, etag: '"6"' };
        return current;
      }),
    );

    renderSubscription(PAGE);
    const section = await panel();
    await userEvent.type(within(section).getByLabelText('Message pour l’agent'), 'Client pressé.');
    await userEvent.click(within(section).getByRole('button', { name: 'Transmettre à un agent' }));

    expect(
      await within(section).findByText(`Transmis le ${dateTime('2027-01-11T09:05:00Z', 'fr')} par courtier.`),
    ).toBeInTheDocument();
    expect(within(section).getByText('Message du courtier : Client pressé.')).toBeInTheDocument();
    expect(within(section).queryByRole('button', { name: 'Transmettre à un agent' })).not.toBeInTheDocument();
    expect(screen.getAllByText('Transmis').length).toBeGreaterThan(0);
    expect(calls).toEqual([
      { path: 'transfer', ifMatch: '"5"', key: expect.any(String), body: '{"comment":"Client pressé."}' },
    ]);
  });

  it('l_agent_prend_en_charge_le_dossier', async () => {
    let current = { quote: TRANSFERRED, etag: '"6"' };
    const calls: Call[] = [];
    serve(() => current);
    server.use(
      action('transfer-claim', calls, () => {
        current = { quote: READY_TO_BIND, etag: '"7"' };
        return current;
      }),
    );

    renderSubscription(PAGE);
    const section = await panel();
    await userEvent.click(within(section).getByRole('button', { name: 'Prendre en charge' }));

    expect(
      await within(section).findByText(
        `Pris en charge le ${dateTime('2027-01-11T12:00:00Z', 'fr')} par agent : le devis est prêt à émettre.`,
      ),
    ).toBeInTheDocument();
    expect(within(section).queryByRole('button', { name: 'Prendre en charge' })).not.toBeInTheDocument();
    expect(screen.getAllByText('Prêt à émettre').length).toBeGreaterThan(0);
    expect(calls).toEqual([{ path: 'transfer-claim', ifMatch: '"6"', key: expect.any(String), body: '' }]);
  });

  it('l_agent_fait_le_controle_final', async () => {
    const checkable: Quote = {
      ...ACCEPTED,
      _links: { ...ACCEPTED._links, finalCheck: { href: `${ACCEPTED._links.self.href}/final-check` } },
    };
    let current = { quote: checkable, etag: '"5"' };
    const calls: Call[] = [];
    serve(() => current);
    server.use(
      action('final-check', calls, () => {
        current = { quote: { ...ACCEPTED, status: 'READY_TO_BIND' }, etag: '"6"' };
        return current;
      }),
    );

    renderSubscription(PAGE);
    await userEvent.click(await screen.findByRole('button', { name: 'Contrôle final' }));

    expect((await screen.findAllByText('Prêt à émettre')).length).toBeGreaterThan(0);
    expect(screen.queryByRole('button', { name: 'Contrôle final' })).not.toBeInTheDocument();
    expect(calls).toEqual([{ path: 'final-check', ifMatch: '"5"', key: expect.any(String), body: '' }]);
  });

  it('l_agent_demande_un_complement_et_le_courtier_le_fournit', async () => {
    let current = { quote: TRANSFERRED, etag: '"6"' };
    const calls: Call[] = [];
    serve(() => current);
    server.use(
      action('complement-request', calls, () => {
        current = { quote: complementAsked(false), etag: '"7"' };
        return current;
      }),
      action('complement', calls, () => {
        current = {
          quote: {
            ...TRANSFERRED,
            transfer: {
              ...TRANSFERRED.transfer!,
              exchanges: [
                COMPLEMENT_REQUEST,
                { kind: 'RESPONSE', at: '2027-01-11T11:00:00Z', by: 'courtier', message: 'Envoyée par courriel.' },
              ],
            },
            _links: complementAsked(false)._links,
          },
          etag: '"8"',
        };
        return current;
      }),
    );

    renderSubscription(PAGE);
    let section = await panel();
    await userEvent.click(within(section).getByRole('button', { name: 'Demander un complément' }));
    await userEvent.click(within(section).getByRole('button', { name: 'Envoyer la demande' }));
    expect(within(section).getByText('Indiquez le complément attendu.')).toBeInTheDocument();
    expect(within(section).getByLabelText('Complément attendu')).toHaveAttribute('aria-invalid', 'true');
    expect(calls).toEqual([]);
    await userEvent.type(within(section).getByLabelText('Complément attendu'), 'Photo de la carte grise ?');
    await userEvent.click(within(section).getByRole('button', { name: 'Envoyer la demande' }));

    const asked = `Complément demandé par agent le ${dateTime(COMPLEMENT_REQUEST.at, 'fr')} : Photo de la carte grise ?`;
    expect(await within(section).findByText(asked)).toBeInTheDocument();
    expect(
      within(section).getByText('En attente du complément du courtier : le dossier se prend en charge après sa réponse.'),
    ).toBeInTheDocument();
    expect(within(section).queryByRole('button', { name: 'Prendre en charge' })).not.toBeInTheDocument();
    expect(within(section).getByRole('button', { name: 'Refuser le dossier' })).toBeInTheDocument();

    cleanup();
    current = { quote: complementAsked(true), etag: '"7"' };
    renderSubscription(PAGE);
    section = await panel();
    expect(within(section).getByText(asked)).toBeInTheDocument();
    await userEvent.type(within(section).getByLabelText('Complément'), 'Envoyée par courriel.');
    await userEvent.click(within(section).getByRole('button', { name: 'Envoyer le complément' }));

    expect(
      await within(section).findByText(
        `Complément fourni par courtier le ${dateTime('2027-01-11T11:00:00Z', 'fr')} : Envoyée par courriel.`,
      ),
    ).toBeInTheDocument();
    expect(within(section).queryByRole('button', { name: 'Envoyer le complément' })).not.toBeInTheDocument();
    expect(calls).toEqual([
      { path: 'complement-request', ifMatch: '"6"', key: expect.any(String), body: '{"message":"Photo de la carte grise ?"}' },
      { path: 'complement', ifMatch: '"7"', key: expect.any(String), body: '{"message":"Envoyée par courriel."}' },
    ]);
  });

  it('refuser_exige_un_motif', async () => {
    let current = { quote: TRANSFERRED, etag: '"6"' };
    const calls: Call[] = [];
    serve(() => current);
    server.use(
      action('transfer-rejection', calls, () => {
        current = { quote: TRANSFER_REJECTED, etag: '"7"' };
        return current;
      }),
    );

    renderSubscription(PAGE);
    const section = await panel();
    await userEvent.click(within(section).getByRole('button', { name: 'Refuser le dossier' }));
    await userEvent.click(within(section).getByRole('button', { name: 'Confirmer le refus' }));
    expect(within(section).getByText('Indiquez le motif du refus.')).toBeInTheDocument();
    expect(within(section).getByLabelText('Motif du refus')).toHaveAttribute('aria-invalid', 'true');
    expect(calls).toEqual([]);
    await userEvent.type(within(section).getByLabelText('Motif du refus'), 'Hors délégation.');
    await userEvent.click(within(section).getByRole('button', { name: 'Confirmer le refus' }));

    expect(
      await within(section).findByText(`Refusé le ${dateTime('2027-01-11T12:00:00Z', 'fr')} par agent : Hors délégation.`),
    ).toBeInTheDocument();
    expect(calls).toEqual([
      { path: 'transfer-rejection', ifMatch: '"6"', key: expect.any(String), body: '{"reason":"Hors délégation."}' },
    ]);
  });

  it('un_dossier_refuse_montre_le_motif', async () => {
    serve(() => ({ quote: TRANSFER_REJECTED, etag: '"7"' }));

    renderSubscription(PAGE);
    const section = await panel();

    expect(text(section)).toContain(`Refusé le ${dateTime('2027-01-11T12:00:00Z', 'fr')} par agent : Hors délégation.`);
    expect(text(section)).toContain('Message du courtier : Client pressé.');
    expect(within(section).queryAllByRole('button')).toEqual([]);
  });

  it('la_transmission_se_prend_en_charge_au_nom_de_la_souscription', async () => {
    const reason = 'Agents en formation, dossier urgent pour le client';
    let current = { quote: transferredOnBehalf(), etag: '"6"' };
    const calls: Call[] = [];
    serve(() => current);
    server.use(
      action('transfer-claim', calls, () => {
        current = { quote: READY_TO_BIND, etag: '"7"' };
        return current;
      }),
    );

    renderSubscription(PAGE, ['TENANT_ADMIN']);
    const section = await panel();
    expect(within(section).queryByRole('button', { name: 'Prendre en charge' })).not.toBeInTheDocument();
    await userEvent.click(within(section).getByRole('button', { name: 'Prendre en charge au nom de la souscription…' }));
    const dialog = screen.getByRole('dialog', { name: 'Prendre en charge le dossier au nom de la souscription' });
    expect(text(dialog)).toContain('Vous agissez au nom de : les agents souscripteurs');
    await validateOnBehalf(dialog, reason);

    expect(
      await within(section).findByText(
        `Pris en charge le ${dateTime('2027-01-11T12:00:00Z', 'fr')} par agent : le devis est prêt à émettre.`,
      ),
    ).toBeInTheDocument();
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    expect(calls.map((call) => [call.path, call.ifMatch, JSON.parse(call.body)])).toEqual([
      ['transfer-claim', '"6"', { onBehalf: { reason, code: ADMIN_CODE } }],
    ]);
  });

  it('le_dossier_se_refuse_au_nom_de_la_souscription_avec_son_motif', async () => {
    const reason = 'Agents en formation, dossier urgent pour le client';
    let current = { quote: transferredOnBehalf(), etag: '"6"' };
    const calls: Call[] = [];
    serve(() => current);
    server.use(
      action('transfer-rejection', calls, () => {
        current = { quote: TRANSFER_REJECTED, etag: '"7"' };
        return current;
      }),
    );

    renderSubscription(PAGE, ['TENANT_ADMIN']);
    const section = await panel();
    await userEvent.click(within(section).getByRole('button', { name: 'Refuser au nom de la souscription…' }));
    await userEvent.click(within(section).getByRole('button', { name: 'Confirmer le refus au nom de la souscription…' }));
    expect(within(section).getByText('Indiquez le motif du refus.')).toBeInTheDocument();
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    await userEvent.type(within(section).getByLabelText('Motif du refus'), 'Hors délégation.');
    await userEvent.click(within(section).getByRole('button', { name: 'Confirmer le refus au nom de la souscription…' }));
    await validateOnBehalf(screen.getByRole('dialog', { name: 'Refuser le dossier au nom de la souscription' }), reason);

    expect(
      await within(section).findByText(`Refusé le ${dateTime('2027-01-11T12:00:00Z', 'fr')} par agent : Hors délégation.`),
    ).toBeInTheDocument();
    expect(calls.map((call) => [call.path, call.ifMatch, JSON.parse(call.body)])).toEqual([
      ['transfer-rejection', '"6"', { reason: 'Hors délégation.', onBehalf: { reason, code: ADMIN_CODE } }],
    ]);
  });

  it('sans_lien_au_nom_de_aucun_bouton', async () => {
    serve(() => ({ quote: TRANSFERRED, etag: '"6"' }));

    renderSubscription(PAGE);
    const section = await panel();

    expect(within(section).getByRole('button', { name: 'Prendre en charge' })).toBeInTheDocument();
    expect(screen.queryAllByRole('button', { name: /au nom d/ })).toEqual([]);
  });
});
