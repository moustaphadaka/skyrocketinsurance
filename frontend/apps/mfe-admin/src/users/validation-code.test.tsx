import type { AdminCodeStatus, DirectoryUser, Me, Organization } from '@skyrocket/api-client';
import { screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';
import { setupServer } from 'msw/node';
import { afterAll, afterEach, beforeAll, describe, expect, it } from 'vitest';
import { API, page, problem, renderAdmin } from '../test-support';

const server = setupServer();
beforeAll(() => server.listen({ onUnhandledFrame: 'error' }));
afterEach(() => server.resetHandlers());
afterAll(() => server.close());

const CODE_PAGE = '/administration/code-de-validation';
const CODE_API = `${API}/api/v1/me/validation-code`;

/** Date et heure telles que la page les écrit, dans le fuseau du navigateur. */
function when(value: string): string {
  return new Intl.DateTimeFormat('fr', { dateStyle: 'medium', timeStyle: 'short' }).format(new Date(value));
}

function codeApi(status: AdminCodeStatus, onPut: (body: unknown) => Response | Promise<Response>) {
  return [
    http.get(CODE_API, () => HttpResponse.json(status)),
    http.put(CODE_API, async ({ request }) => onPut(await request.json())),
  ];
}

describe('mon code de validation', () => {
  it('definir_son_code_demande_deux_saisies_identiques', async () => {
    const sent: unknown[] = [];
    server.use(
      ...codeApi({ defined: false }, (body) => {
        sent.push(body);
        return HttpResponse.json({ defined: true, updatedAt: '2026-12-31T09:15:00Z' });
      }),
    );
    renderAdmin(CODE_PAGE);

    expect(await screen.findByRole('heading', { level: 1, name: 'Mon code de validation' })).toBeInTheDocument();
    expect(await screen.findByText('Vous n’avez pas encore de code de validation.')).toBeInTheDocument();
    const form = screen.getByRole('form', { name: 'Définir mon code' });
    expect(within(form).queryByLabelText(/Code actuel/)).not.toBeInTheDocument();
    await userEvent.type(within(form).getByLabelText(/^Nouveau code/), '48213907');
    await userEvent.type(within(form).getByLabelText(/^Confirmez le nouveau code/), '48213900');
    await userEvent.click(within(form).getByRole('button', { name: 'Définir mon code' }));

    expect(within(form).getByLabelText(/^Confirmez le nouveau code/)).toHaveAccessibleDescription(
      'Les deux saisies diffèrent.',
    );
    expect(sent).toEqual([]);

    const confirm = within(form).getByLabelText(/^Confirmez le nouveau code/);
    await userEvent.clear(confirm);
    await userEvent.type(confirm, '48213907');
    await userEvent.click(within(form).getByRole('button', { name: 'Définir mon code' }));

    expect(await screen.findByRole('status')).toHaveTextContent('Votre code de validation est enregistré.');
    expect(sent).toEqual([{ code: '48213907' }]);
    expect(screen.getByText(`Code défini ou changé le ${when('2026-12-31T09:15:00Z')}.`)).toBeInTheDocument();
    expect(within(screen.getByRole('form', { name: 'Changer mon code' })).getByLabelText(/^Nouveau code/)).toHaveValue('');
  });

  it('changer_son_code_demande_le_code_actuel', async () => {
    const sent: unknown[] = [];
    server.use(
      ...codeApi({ defined: true, updatedAt: '2026-12-30T10:00:00Z' }, (body) => {
        sent.push(body);
        if (sent.length === 1) {
          return problem(400, 'INVALID_CODE', [
            { pointer: '/currentCode', code: 'INVALID_CODE', message: 'Code incorrect : 4 essais restants.' },
          ]);
        }
        return HttpResponse.json({ defined: true, updatedAt: '2026-12-31T09:20:00Z' });
      }),
    );
    renderAdmin(CODE_PAGE);

    const form = await screen.findByRole('form', { name: 'Changer mon code' });
    expect(screen.getByText(`Code défini ou changé le ${when('2026-12-30T10:00:00Z')}.`)).toBeInTheDocument();
    const current = within(form).getByLabelText(/^Code actuel/);
    await userEvent.type(current, '11111111');
    await userEvent.type(within(form).getByLabelText(/^Nouveau code/), '59371046');
    await userEvent.type(within(form).getByLabelText(/^Confirmez le nouveau code/), '59371046');
    await userEvent.click(within(form).getByRole('button', { name: 'Changer mon code' }));

    expect(await within(form).findByText('Code incorrect : 4 essais restants.')).toBeInTheDocument();
    expect(current).toHaveValue('');

    await userEvent.type(current, '48213907');
    await userEvent.click(within(form).getByRole('button', { name: 'Changer mon code' }));

    expect(await screen.findByRole('status')).toHaveTextContent('Votre code de validation est enregistré.');
    expect(sent).toEqual([
      { code: '59371046', currentCode: '11111111' },
      { code: '59371046', currentCode: '48213907' },
    ]);
  });

  it('le_code_bloque_affiche_l_heure_de_fin', async () => {
    server.use(
      ...codeApi(
        { defined: true, updatedAt: '2026-12-30T10:00:00Z', lockedUntil: '2026-12-31T10:15:00Z' },
        () => HttpResponse.json({ defined: true }),
      ),
    );
    renderAdmin(CODE_PAGE);

    expect(
      await screen.findByText(
        `Votre code est bloqué après cinq essais faux, jusqu’au ${when('2026-12-31T10:15:00Z')}.`,
      ),
    ).toBeInTheDocument();
    const form = screen.getByRole('form', { name: 'Changer mon code' });
    expect(within(form).getByRole('button', { name: 'Changer mon code' })).toBeDisabled();
  });
});

const ORGANIZATIONS: Organization[] = [
  { code: 'SIEGE', name: 'Siège', kind: 'HEAD_OFFICE', legalEntity: 'SKYROCKET-GN', status: 'ACTIVE', depth: 0, version: 1, _links: { self: { href: '/' } } },
];

const USERS: DirectoryUser[] = [
  { username: 'adm', firstName: 'Aminata', lastName: 'Administration', enabled: true, roles: ['TENANT_ADMIN'], organization: 'SIEGE' },
  { username: 'adm2', firstName: 'Alseny', lastName: 'Administration', enabled: true, roles: ['TENANT_ADMIN'], organization: 'SIEGE' },
  { username: 'agent', firstName: 'Alpha', lastName: 'Agent', enabled: true, roles: ['UNDERWRITER'], organization: 'SIEGE' },
];

const ME: Me = { username: 'adm', roles: ['TENANT_ADMIN'] };

describe('remise à zéro du code', () => {
  it('remettre_a_zero_le_code_d_un_autre_administrateur', async () => {
    const reset: string[] = [];
    server.use(
      http.get(`${API}/api/v1/users`, () => HttpResponse.json(page(USERS))),
      http.get(`${API}/api/v1/organizations`, () => HttpResponse.json(page(ORGANIZATIONS))),
      http.get(`${API}/api/v1/me`, () => HttpResponse.json(ME)),
      http.delete(`${API}/api/v1/users/:username/validation-code`, ({ params }) => {
        reset.push(String(params.username));
        return new HttpResponse(null, { status: 204 });
      }),
    );
    renderAdmin('/administration/utilisateurs');

    await userEvent.click(await screen.findByRole('button', { name: 'Modifier l’accès de adm' }));
    const own = screen.getByRole('form', { name: 'Accès de adm' });
    expect(within(own).queryByRole('button', { name: /Remettre à zéro le code/ })).not.toBeInTheDocument();

    await userEvent.click(screen.getByRole('button', { name: 'Modifier l’accès de agent' }));
    const agent = screen.getByRole('form', { name: 'Accès de agent' });
    expect(within(agent).queryByRole('button', { name: /Remettre à zéro le code/ })).not.toBeInTheDocument();

    await userEvent.click(screen.getByRole('button', { name: 'Modifier l’accès de adm2' }));
    const other = screen.getByRole('form', { name: 'Accès de adm2' });
    await userEvent.click(within(other).getByRole('button', { name: 'Remettre à zéro le code' }));
    await userEvent.click(within(other).getByRole('button', { name: 'Confirmer la remise à zéro du code de adm2' }));

    expect(await within(other).findByRole('status')).toHaveTextContent(
      'Le code de adm2 est remis à zéro : il devra en définir un nouveau avant d’agir au nom d’un autre.',
    );
    expect(reset).toEqual(['adm2']);
  });
});
