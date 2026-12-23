import type { DirectoryUser, Me, Organization } from '@skyrocket/api-client';
import { screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';
import { setupServer } from 'msw/node';
import { afterAll, afterEach, beforeAll, describe, expect, it } from 'vitest';
import { API, page, renderAdmin } from '../test-support';

const server = setupServer();
beforeAll(() => server.listen({ onUnhandledFrame: 'error' }));
afterEach(() => server.resetHandlers());
afterAll(() => server.close());

const ORGANIZATIONS: Organization[] = [
  { code: 'SIEGE', name: 'Siège', kind: 'HEAD_OFFICE', legalEntity: 'SKYROCKET-GN', status: 'ACTIVE', depth: 0, version: 1, _links: { self: { href: '/' } } },
  { code: 'AG-KALOUM', name: 'Agence générale de Kaloum', kind: 'GENERAL_AGENT', legalEntity: 'SKYROCKET-GN', parent: 'SIEGE', status: 'ACTIVE', depth: 1, version: 1, _links: { self: { href: '/' } } },
];

const USERS: DirectoryUser[] = [
  { username: 'adm', firstName: 'Aminata', lastName: 'Administration', email: 'adm@skyrocket.example', enabled: true, roles: ['TENANT_ADMIN'], organization: 'SIEGE' },
  { username: 'agent', firstName: 'Alpha', lastName: 'Agent', email: 'agent@skyrocket.example', enabled: true, roles: ['UNDERWRITER'], organization: 'AG-KALOUM' },
  { username: 'ancien', firstName: 'Ancien', lastName: 'Agent', email: 'ancien@skyrocket.example', enabled: false, roles: [] },
];

const ME: Me = { username: 'adm', roles: ['TENANT_ADMIN'] };

function usersApi(users: DirectoryUser[] = USERS) {
  return [
    http.get(`${API}/api/v1/users`, () => HttpResponse.json(page(users))),
    http.get(`${API}/api/v1/organizations`, () => HttpResponse.json(page(ORGANIZATIONS))),
    http.get(`${API}/api/v1/me`, () => HttpResponse.json(ME)),
  ];
}

function rowOf(username: string): HTMLElement {
  return screen.getByRole('row', { name: new RegExp(`^${username} `) });
}

describe('utilisateurs', () => {
  it('la_liste_des_utilisateurs_montre_organisation_et_roles', async () => {
    server.use(...usersApi());
    renderAdmin('/administration/utilisateurs');

    expect(await screen.findByRole('heading', { level: 1, name: 'Utilisateurs' })).toBeInTheDocument();
    await screen.findByText('agent@skyrocket.example');
    expect(rowOf('agent')).toHaveTextContent('Alpha Agent');
    expect(rowOf('agent')).toHaveTextContent('Agence générale de Kaloum');
    expect(rowOf('agent')).toHaveTextContent('Souscripteur');
    expect(rowOf('agent')).toHaveTextContent('Actif');
    expect(rowOf('ancien')).toHaveTextContent('Désactivé');
    expect(rowOf('ancien')).toHaveTextContent('Non rattaché');
  });

  it('creer_un_utilisateur_montre_le_mot_de_passe_temporaire_une_seule_fois', async () => {
    let sent: unknown;
    server.use(
      ...usersApi(),
      http.post(`${API}/api/v1/users`, async ({ request }) => {
        sent = await request.json();
        return HttpResponse.json(
          {
            user: { username: 'agent.matoto', firstName: 'Mariama', lastName: 'Camara', email: 'mariama@skyrocket.example', enabled: true, roles: ['UNDERWRITER'], organization: 'AG-KALOUM' },
            temporaryPassword: 'Xk7pQ2mNa9vRt4Lc',
          },
          { status: 201 },
        );
      }),
    );
    renderAdmin('/administration/utilisateurs');
    await screen.findByText('agent@skyrocket.example');

    await userEvent.click(screen.getByRole('button', { name: 'Nouvel utilisateur' }));
    const form = screen.getByRole('form', { name: 'Nouvel utilisateur' });
    await userEvent.type(within(form).getByRole('textbox', { name: 'Identifiant' }), 'agent.matoto');
    await userEvent.type(within(form).getByRole('textbox', { name: 'Prénom' }), 'Mariama');
    await userEvent.type(within(form).getByRole('textbox', { name: 'Nom' }), 'Camara');
    await userEvent.type(within(form).getByRole('textbox', { name: 'Courriel' }), 'mariama@skyrocket.example');
    await userEvent.selectOptions(within(form).getByRole('combobox', { name: 'Organisation' }), 'AG-KALOUM');
    await userEvent.click(within(form).getByRole('checkbox', { name: 'Souscripteur' }));
    await userEvent.click(within(form).getByRole('button', { name: 'Créer' }));

    const panel = await screen.findByRole('region', { name: 'Mot de passe temporaire de agent.matoto' });
    expect(panel).toHaveTextContent('Xk7pQ2mNa9vRt4Lc');
    expect(within(panel).getByRole('button', { name: 'Copier' })).toBeInTheDocument();
    expect(sent).toEqual({
      username: 'agent.matoto',
      firstName: 'Mariama',
      lastName: 'Camara',
      email: 'mariama@skyrocket.example',
      organization: 'AG-KALOUM',
      roles: ['UNDERWRITER'],
    });

    await userEvent.click(within(panel).getByRole('button', { name: 'J’ai transmis le mot de passe' }));

    expect(screen.queryByText('Xk7pQ2mNa9vRt4Lc')).not.toBeInTheDocument();
  });

  it('modifier_l_acces_envoie_organisation_roles_et_etat', async () => {
    let sent: unknown;
    server.use(
      ...usersApi(),
      http.put(`${API}/api/v1/users/agent/access`, async ({ request }) => {
        sent = await request.json();
        return HttpResponse.json({ ...USERS[1], ...(sent as object) });
      }),
    );
    renderAdmin('/administration/utilisateurs');
    await screen.findByText('agent@skyrocket.example');

    await userEvent.click(screen.getByRole('button', { name: 'Modifier l’accès de agent' }));
    const form = screen.getByRole('form', { name: 'Accès de agent' });
    await userEvent.selectOptions(within(form).getByRole('combobox', { name: 'Organisation' }), 'SIEGE');
    await userEvent.click(within(form).getByRole('checkbox', { name: 'Courtier' }));
    await userEvent.click(within(form).getByRole('checkbox', { name: 'Actif' }));
    await userEvent.click(within(form).getByRole('button', { name: 'Enregistrer' }));

    await expect.poll(() => sent).toEqual({ organization: 'SIEGE', roles: ['UNDERWRITER', 'BROKER'], enabled: false });
  });

  it('on_ne_peut_pas_se_retirer_l_administration', async () => {
    server.use(...usersApi());
    renderAdmin('/administration/utilisateurs');
    await screen.findByText('agent@skyrocket.example');

    await userEvent.click(screen.getByRole('button', { name: 'Modifier l’accès de adm' }));
    const form = screen.getByRole('form', { name: 'Accès de adm' });

    const admin = within(form).getByRole('checkbox', { name: 'Administrateur' });
    expect(admin).toBeChecked();
    expect(admin).toBeDisabled();
    expect(within(form).getByRole('checkbox', { name: 'Actif' })).toBeDisabled();
    expect(admin).toHaveAccessibleDescription(
      'Vous ne pouvez ni vous retirer l’administration ni vous désactiver : demandez-le à un autre administrateur.',
    );
  });
});
