import { screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';
import { setupServer } from 'msw/node';
import { afterAll, afterEach, beforeAll, describe, expect, it } from 'vitest';
import { brandHandler, PORTAL, problem, renderAt, session, storedDevice, storedSession, TENANT, trustedDevice } from './testing';

const server = setupServer();
beforeAll(() => server.listen({ onUnhandledFrame: 'error' }));
afterEach(() => server.resetHandlers());
afterAll(() => server.close());

const CHALLENGE = '0194f0a1-0000-7000-8000-0000000000d1';

function challenge() {
  return HttpResponse.json(
    {
      challengeId: CHALLENGE,
      expiresAt: new Date(Date.now() + 600_000).toISOString(),
      resendAt: new Date(Date.now() + 60_000).toISOString(),
    },
    { status: 202 },
  );
}

async function requestCode(phone = '621 00 00 00') {
  await userEvent.type(await screen.findByLabelText('Numéro de téléphone'), phone);
  await userEvent.click(screen.getByRole('button', { name: 'Recevoir un code' }));
}

describe('connexion par code', () => {
  it('le_telephone_puis_le_code_ouvrent_les_contrats', async () => {
    const bodies: unknown[] = [];
    server.use(
      brandHandler,
      http.post(`${PORTAL}/${TENANT}/sign-in`, async ({ request }) => {
        bodies.push(await request.json());
        return challenge();
      }),
      http.post(`${PORTAL}/${TENANT}/sign-in/${CHALLENGE}/verify`, async ({ request }) => {
        bodies.push(await request.json());
        return HttpResponse.json(session());
      }),
    );
    renderAt(`/${TENANT}/connexion`);

    await requestCode();
    expect(await screen.findByText('Si ce numéro est celui d’un client, un code vient d’y être envoyé.')).toBeVisible();
    expect(screen.getByRole('button', { name: /Renvoyer le code/ })).toBeDisabled();
    await userEvent.type(screen.getByLabelText('Code reçu'), '123456');
    await userEvent.click(screen.getByRole('button', { name: 'Se connecter' }));

    expect(await screen.findByRole('heading', { name: 'Mes contrats', level: 1 })).toBeVisible();
    expect(window.location.pathname).toBe(`/${TENANT}/contrats`);
    expect(bodies).toEqual([{ phone: '621 00 00 00' }, { code: '123456', trustDevice: false }]);
    expect(storedSession()).toContain('jeton-portail');
    expect(storedDevice()).toBeNull();
  });

  it('faire_confiance_a_l_appareil_le_garde', async () => {
    server.use(
      brandHandler,
      http.post(`${PORTAL}/${TENANT}/sign-in`, challenge),
      http.post(`${PORTAL}/${TENANT}/sign-in/${CHALLENGE}/verify`, () => HttpResponse.json(session({ deviceToken: 'appareil-123' }))),
    );
    renderAt(`/${TENANT}/connexion`);

    await requestCode();
    await userEvent.type(await screen.findByLabelText('Code reçu'), '123456');
    await userEvent.click(screen.getByLabelText('Faire confiance à cet appareil'));
    await userEvent.click(screen.getByRole('button', { name: 'Se connecter' }));

    await screen.findByRole('heading', { name: 'Mes contrats', level: 1 });
    expect(storedDevice()).toBe('appareil-123');
  });

  it('un_code_faux_s_affiche_sous_le_champ', async () => {
    server.use(
      brandHandler,
      http.post(`${PORTAL}/${TENANT}/sign-in`, challenge),
      http.post(`${PORTAL}/${TENANT}/sign-in/${CHALLENGE}/verify`, () => problem(400, 'INVALID_SIGN_IN_CODE')),
    );
    renderAt(`/${TENANT}/connexion`);

    await requestCode();
    const code = await screen.findByLabelText('Code reçu');
    await userEvent.type(code, '000000');
    await userEvent.click(screen.getByRole('button', { name: 'Se connecter' }));

    await waitFor(() => expect(code).toHaveAccessibleDescription('Code incorrect ou expiré. Vérifiez le dernier code reçu.'));
    expect(code).toHaveAttribute('aria-invalid', 'true');
    expect(storedSession()).toBeNull();
  });

  it('un_code_expire_le_dit', async () => {
    server.use(
      brandHandler,
      http.post(`${PORTAL}/${TENANT}/sign-in`, challenge),
      http.post(`${PORTAL}/${TENANT}/sign-in/${CHALLENGE}/verify`, () => problem(409, 'SIGN_IN_CODE_EXPIRED')),
    );
    renderAt(`/${TENANT}/connexion`);

    await requestCode();
    const code = await screen.findByLabelText('Code reçu');
    await userEvent.type(code, '123456');
    await userEvent.click(screen.getByRole('button', { name: 'Se connecter' }));

    await waitFor(() => expect(code).toHaveAccessibleDescription('Ce code a expiré : demandez-en un nouveau.'));
  });

  it('trop_de_demandes_indique_le_delai', async () => {
    server.use(
      brandHandler,
      http.post(`${PORTAL}/${TENANT}/sign-in`, () => problem(429, 'TOO_MANY_REQUESTS', { retryAfterSeconds: 120 })),
    );
    renderAt(`/${TENANT}/connexion`);

    await requestCode();

    const phone = screen.getByLabelText('Numéro de téléphone');
    await waitFor(() => expect(phone).toHaveAccessibleDescription('Trop de demandes : réessayez dans 2 min.'));
  });

  it('un_numero_illisible_s_affiche_sous_le_champ', async () => {
    server.use(brandHandler, http.post(`${PORTAL}/${TENANT}/sign-in`, () => problem(400, 'VALIDATION_FAILED')));
    renderAt(`/${TENANT}/connexion`);

    await requestCode('12');

    const phone = screen.getByLabelText('Numéro de téléphone');
    await waitFor(() =>
      expect(phone).toHaveAccessibleDescription('Numéro illisible : saisissez par exemple 621 00 00 00 ou +224 621 00 00 00.'),
    );
  });

  it('l_appareil_de_confiance_rouvre_la_session_sans_code', async () => {
    trustedDevice('appareil-123');
    const bodies: unknown[] = [];
    server.use(
      brandHandler,
      http.post(`${PORTAL}/${TENANT}/sessions/device`, async ({ request }) => {
        bodies.push(await request.json());
        return HttpResponse.json(session());
      }),
    );

    renderAt(`/${TENANT}/connexion`);

    expect(await screen.findByRole('heading', { name: 'Mes contrats', level: 1 })).toBeVisible();
    expect(bodies).toEqual([{ deviceToken: 'appareil-123' }]);
    expect(storedDevice()).toBe('appareil-123');
  });

  it('un_appareil_refuse_revient_a_la_connexion_par_code', async () => {
    trustedDevice('appareil-revoque');
    server.use(brandHandler, http.post(`${PORTAL}/${TENANT}/sessions/device`, () => problem(401, 'DEVICE_NOT_TRUSTED')));

    renderAt(`/${TENANT}/contrats`);

    expect(await screen.findByText('Cet appareil n’est plus reconnu : connectez-vous avec un code.')).toBeVisible();
    expect(screen.getByLabelText('Numéro de téléphone')).toBeVisible();
    expect(window.location.pathname).toBe(`/${TENANT}/connexion`);
    expect(storedDevice()).toBeNull();
  });

  it('sans_session_les_contrats_renvoient_a_la_connexion', async () => {
    server.use(brandHandler);

    renderAt(`/${TENANT}/contrats`);

    expect(await screen.findByLabelText('Numéro de téléphone')).toBeVisible();
    expect(window.location.pathname).toBe(`/${TENANT}/connexion`);
  });

  it('la_deconnexion_oublie_la_session_et_l_appareil', async () => {
    trustedDevice('appareil-123');
    const signOuts: { authorization: string | null; body: unknown }[] = [];
    server.use(
      brandHandler,
      http.post(`${PORTAL}/${TENANT}/sessions/device`, () => HttpResponse.json(session())),
      http.post(`${PORTAL}/sign-out`, async ({ request }) => {
        signOuts.push({ authorization: request.headers.get('Authorization'), body: await request.json() });
        return new HttpResponse(null, { status: 204 });
      }),
    );
    renderAt(`/${TENANT}/contrats`);
    await screen.findByRole('heading', { name: 'Mes contrats', level: 1 });

    await userEvent.click(screen.getByRole('button', { name: 'Se déconnecter' }));

    expect(await screen.findByLabelText('Numéro de téléphone')).toBeVisible();
    expect(signOuts).toEqual([{ authorization: 'Bearer jeton-portail', body: { deviceToken: 'appareil-123' } }]);
    expect(storedDevice()).toBeNull();
    expect(storedSession()).toBeNull();
  });
});
