import { screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http } from 'msw';
import { setupServer } from 'msw/node';
import { afterAll, afterEach, beforeAll, describe, expect, it } from 'vitest';
import { BRAND, brandHandler, PORTAL, problem, renderAt, TENANT } from './testing';

const server = setupServer();
beforeAll(() => server.listen({ onUnhandledFrame: 'error' }));
afterEach(() => server.resetHandlers());
afterAll(() => server.close());

describe('marque et langue', () => {
  it('la_page_prend_le_nom_et_la_couleur_du_locataire', async () => {
    server.use(brandHandler);

    renderAt(`/${TENANT}/connexion`);

    expect(await screen.findByRole('banner')).toHaveTextContent(BRAND.name);
    await waitFor(() => expect(document.title).toBe('Assurances du Fleuve — Espace client'));
    const theme = document.querySelector<HTMLElement>('.sr-theme');
    expect(theme?.style.getPropertyValue('--sr-color-primary')).toBe('#AA3300');
  });

  it('un_locataire_inconnu_le_dit', async () => {
    server.use(http.get(`${PORTAL}/INCONNU/brand`, () => problem(404, 'RESOURCE_NOT_FOUND')));

    renderAt('/INCONNU/connexion');

    expect(await screen.findByText('Cet espace client n’existe pas. Vérifiez l’adresse reçue de votre assureur.')).toBeVisible();
    expect(screen.queryByLabelText('Numéro de téléphone')).not.toBeInTheDocument();
  });

  it('un_code_de_locataire_mal_forme_ne_quitte_pas_le_navigateur', async () => {
    renderAt('/SKY_ROCKET/connexion');

    expect(await screen.findByText('Cet espace client n’existe pas. Vérifiez l’adresse reçue de votre assureur.')).toBeVisible();
  });

  it('le_code_du_locataire_se_lit_sans_tenir_compte_de_la_casse', async () => {
    server.use(brandHandler);

    renderAt('/skyrocket/connexion');

    expect(await screen.findByRole('banner')).toHaveTextContent(BRAND.name);
  });

  it('la_langue_se_change', async () => {
    server.use(brandHandler);
    renderAt(`/${TENANT}/connexion`);
    await screen.findByLabelText('Numéro de téléphone');

    await userEvent.selectOptions(screen.getByLabelText('Langue'), 'en');

    expect(await screen.findByLabelText('Phone number')).toBeVisible();
    await waitFor(() => expect(document.title).toBe('Assurances du Fleuve — Customer area'));
    expect(document.documentElement.lang).toBe('en');
    expect(localStorage.getItem('skyrocket.portal.locale')).toBe('en');
  });
});
