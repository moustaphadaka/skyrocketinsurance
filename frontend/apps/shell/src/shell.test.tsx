import { createAuth } from '@skyrocket/auth';
import type { MicrofrontendProps } from '@skyrocket/mfe-runtime';
import { notifyTasksChanged } from '@skyrocket/mfe-runtime';
import { render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';
import { setupServer } from 'msw/node';
import { User } from 'oidc-client-ts';
import { useEffect, useState } from 'react';
import { afterAll, afterEach, beforeAll, describe, expect, it, vi } from 'vitest';
import type { ShellConfig } from './config';
import type { Remotes } from './remotes';
import { ShellApp } from './ShellApp';

const config: ShellConfig = {
  apiBaseUrl: 'http://api.test',
  oidcAuthority: 'http://localhost:8180/realms/skyrocket',
  oidcClientId: 'skyrocket-backoffice',
  appUrl: 'http://localhost:3000',
};

function accessToken(roles: string[]): string {
  const encode = (value: object) => btoa(JSON.stringify(value)).replace(/=+$/, '').replace(/\+/g, '-').replace(/\//g, '_');
  return `${encode({ alg: 'none' })}.${encode({ realm_access: { roles } })}.signature`;
}

/** Microfrontend factice : affiche les propriétés reçues du shell. */
function FakeStudio(props: MicrofrontendProps) {
  const [token, setToken] = useState<string>();
  useEffect(() => {
    void props.getAccessToken().then(setToken);
  }, [props]);
  return (
    <p>
      studio locale={props.locale} base={props.basePath} api={props.apiBaseUrl} jeton={token ? 'oui' : 'non'}
    </p>
  );
}

/** Administration factice : affiche son chemin de montage et les rôles reçus du shell. */
function FakeAdmin(props: MicrofrontendProps) {
  return (
    <p>
      admin base={props.basePath} roles={(props.roles ?? []).join(',')}
    </p>
  );
}

/** Corbeille factice. */
function FakeTasks(props: MicrofrontendProps) {
  return <p>tâches base={props.basePath}</p>;
}

/** Souscription factice. */
function FakeSubscription(props: MicrofrontendProps) {
  return <p>souscription base={props.basePath}</p>;
}

const workingRemotes: Remotes = {
  productStudio: async () => ({ default: FakeStudio }),
  admin: async () => ({ default: FakeAdmin }),
  tasks: async () => ({ default: FakeTasks }),
  subscription: async () => ({ default: FakeSubscription }),
  docaiReview: async () => ({ default: FakeSubscription }),
};

const SUMMARY = `${config.apiBaseUrl}/api/v1/tasks/summary`;

function summary(open: number) {
  return { open, overdue: 0, assignedToMe: 0, _links: { self: { href: '/api/v1/tasks/summary' }, inbox: { href: '/api/v1/tasks' } } };
}

// Le cadre relit le compteur de la corbeille pour tout utilisateur connecté : réponse par défaut.
const server = setupServer(http.get(SUMMARY, () => HttpResponse.json(summary(0))));
beforeAll(() => server.listen({ onUnhandledFrame: 'error' }));
afterEach(() => server.resetHandlers());
afterAll(() => server.close());

async function renderShell(options: { roles?: string[]; path?: string; remotes?: Remotes } = {}) {
  const auth = createAuth({
    authority: config.oidcAuthority,
    clientId: config.oidcClientId,
    redirectUri: `${config.appUrl}/auth/callback`,
    postLogoutRedirectUri: `${config.appUrl}/`,
  });
  if (options.roles) {
    await auth.userManager.storeUser(
      new User({
        access_token: accessToken(options.roles),
        token_type: 'Bearer',
        profile: { sub: 'u', iss: config.oidcAuthority, aud: config.oidcClientId, exp: 0, iat: 0, preferred_username: 'dt' },
        expires_at: Math.floor(Date.now() / 1000) + 300,
      }),
    );
  }
  window.history.replaceState(null, '', options.path ?? '/');
  render(<ShellApp auth={auth} config={config} remotes={options.remotes ?? workingRemotes} />);
  // Le shell est prêt quand la session a été relue.
  await screen.findByRole('button', { name: options.roles ? 'Se déconnecter' : 'Se connecter' });
}

describe('navigation selon le rôle', () => {
  it('la Direction Technique voit l’usine à produits', async () => {
    await renderShell({ roles: ['PRODUCT_DESIGNER'] });
    const nav = screen.getByRole('navigation', { name: 'Modules' });
    expect(within(nav).getByRole('link', { name: 'Usine à produits' })).toHaveAttribute('href', '/produits/catalogue');
  });

  it('un gestionnaire sinistres ne la voit pas et n’y accède pas', async () => {
    await renderShell({ roles: ['CLAIMS_HANDLER'], path: '/produits/catalogue' });
    expect(screen.queryByRole('link', { name: 'Usine à produits' })).not.toBeInTheDocument();
    expect(screen.getByText('Vous n’avez pas accès à ce module.')).toBeInTheDocument();
    expect(screen.queryByText(/^studio/)).not.toBeInTheDocument();
  });

  it('sans session, le shell invite à se connecter', async () => {
    await renderShell({ path: '/produits/catalogue' });
    expect(screen.queryByRole('link', { name: 'Usine à produits' })).not.toBeInTheDocument();
    expect(screen.getByText('Connectez-vous pour accéder à ce module.')).toBeInTheDocument();
  });
});

describe('microfrontends', () => {
  it('ouvre le module choisi dans la navigation', async () => {
    await renderShell({ roles: ['PRODUCT_DESIGNER'] });
    await userEvent.click(screen.getByRole('link', { name: 'Usine à produits' }));
    expect(await screen.findByText(/^studio locale=fr base=\/produits/)).toBeInTheDocument();
    expect(window.location.pathname).toBe('/produits/catalogue');
    expect(screen.getByRole('link', { name: 'Usine à produits' })).toHaveAttribute('aria-current', 'page');
  });

  it('monte le microfrontend avec la langue, la base, l’API et le jeton du shell', async () => {
    await renderShell({ roles: ['PRODUCT_DESIGNER'], path: '/produits/catalogue' });
    expect(
      await screen.findByText('studio locale=fr base=/produits api=http://api.test jeton=oui'),
    ).toBeInTheDocument();
  });

  it('un distant en échec laisse le shell utilisable, et se recharge à la demande', async () => {
    vi.spyOn(console, 'error').mockImplementation(() => {});
    let available = false;
    const remotes: Remotes = {
      productStudio: async () => {
        if (!available) {
          throw new Error('mf-manifest.json injoignable');
        }
        return { default: FakeStudio };
      },
      admin: async () => ({ default: FakeAdmin }),
      tasks: async () => ({ default: FakeTasks }),
      subscription: async () => ({ default: FakeSubscription }),
      docaiReview: async () => ({ default: FakeSubscription }),
    };
    await renderShell({ roles: ['PRODUCT_DESIGNER'], path: '/produits/catalogue', remotes });

    expect(await screen.findByRole('alert')).toHaveTextContent('Module indisponible');
    expect(screen.getByRole('link', { name: 'Usine à produits' })).toBeInTheDocument();

    available = true;
    await userEvent.click(screen.getByRole('button', { name: 'Réessayer' }));
    expect(await screen.findByText(/^studio/)).toBeInTheDocument();
  });
});

describe('souscription', () => {
  it('un courtier l’ouvre depuis le menu, à la recherche des clients', async () => {
    await renderShell({ roles: ['BROKER'] });
    const nav = screen.getByRole('navigation', { name: 'Modules' });
    await userEvent.click(within(nav).getByRole('link', { name: 'Souscription' }));

    expect(await screen.findByText('souscription base=/souscription')).toBeInTheDocument();
    expect(window.location.pathname).toBe('/souscription/clients');
  });

  it('un concepteur de produits ne la voit pas', async () => {
    await renderShell({ roles: ['PRODUCT_DESIGNER'], path: '/souscription/clients' });
    expect(screen.queryByRole('link', { name: 'Souscription' })).not.toBeInTheDocument();
    expect(screen.getByText('Vous n’avez pas accès à ce module.')).toBeInTheDocument();
  });
});

describe('administration', () => {
  it('l’administrateur de la plateforme l’ouvre et y reçoit ses rôles', async () => {
    await renderShell({ roles: ['PLATFORM_ADMIN'] });
    const nav = screen.getByRole('navigation', { name: 'Modules' });
    await userEvent.click(within(nav).getByRole('link', { name: 'Administration' }));

    expect(await screen.findByText('admin base=/administration roles=PLATFORM_ADMIN')).toBeInTheDocument();
    expect(window.location.pathname).toBe('/administration/referentiels');
  });

  it('un concepteur de produits n’y accède pas', async () => {
    await renderShell({ roles: ['PRODUCT_DESIGNER'], path: '/administration/referentiels' });
    expect(screen.queryByRole('link', { name: 'Administration' })).not.toBeInTheDocument();
    expect(screen.getByText('Vous n’avez pas accès à ce module.')).toBeInTheDocument();
  });
});

describe('tâches', () => {
  it('l_entree_taches_affiche_le_nombre_de_taches_ouvertes', async () => {
    let authorization: string | null = null;
    server.use(
      http.get(SUMMARY, ({ request }) => {
        authorization = request.headers.get('Authorization');
        return HttpResponse.json(summary(3));
      }),
    );

    await renderShell({ roles: ['LEGAL_REVIEWER'] });

    const nav = screen.getByRole('navigation', { name: 'Modules' });
    expect(await within(nav).findByRole('link', { name: 'Tâches (3)' })).toHaveAttribute('href', '/taches');
    expect(authorization).toMatch(/^Bearer /);
    await userEvent.click(within(nav).getByRole('link', { name: 'Tâches (3)' }));
    expect(await screen.findByText('tâches base=/taches')).toBeInTheDocument();
  });

  it('le_compteur_en_echec_laisse_l_entree_sans_nombre', async () => {
    let requested = false;
    server.use(
      http.get(SUMMARY, () => {
        requested = true;
        return HttpResponse.json({ status: 503 }, { status: 503 });
      }),
    );

    await renderShell({ roles: ['UNDERWRITER'] });

    await waitFor(() => expect(requested).toBe(true));
    const nav = screen.getByRole('navigation', { name: 'Modules' });
    expect(within(nav).getByRole('link', { name: 'Tâches' })).toHaveAttribute('href', '/taches');
  });

  it('le_compteur_est_relu_quand_la_corbeille_change', async () => {
    let open = 2;
    server.use(http.get(SUMMARY, () => HttpResponse.json(summary(open))));

    await renderShell({ roles: ['LEGAL_REVIEWER'] });
    const nav = screen.getByRole('navigation', { name: 'Modules' });
    await within(nav).findByRole('link', { name: 'Tâches (2)' });

    open = 1;
    notifyTasksChanged();

    expect(await within(nav).findByRole('link', { name: 'Tâches (1)' })).toBeInTheDocument();
  });

  it('le_compteur_est_relu_a_chaque_navigation', async () => {
    let calls = 0;
    server.use(
      http.get(SUMMARY, () => {
        calls += 1;
        return HttpResponse.json(summary(calls));
      }),
    );

    await renderShell({ roles: ['PRODUCT_DESIGNER'] });
    const nav = screen.getByRole('navigation', { name: 'Modules' });
    await within(nav).findByRole('link', { name: 'Tâches (1)' });

    await userEvent.click(within(nav).getByRole('link', { name: 'Usine à produits' }));

    expect(await within(nav).findByRole('link', { name: 'Tâches (2)' })).toBeInTheDocument();
  });

  it('sans session, aucun compteur n’est demandé', async () => {
    await renderShell();
    expect(screen.queryByRole('link', { name: /^Tâches/ })).not.toBeInTheDocument();
  });
});

describe('langue', () => {
  it('passe l’interface et les microfrontends en anglais, et retient le choix', async () => {
    await renderShell({ roles: ['PRODUCT_DESIGNER'], path: '/produits/catalogue' });
    await screen.findByText(/^studio locale=fr/);

    await userEvent.click(screen.getByRole('button', { name: 'English' }));

    expect(screen.getByRole('link', { name: 'Product studio' })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Sign out' })).toBeInTheDocument();
    expect(await screen.findByText(/^studio locale=en/)).toBeInTheDocument();
    expect(document.documentElement.lang).toBe('en');
    expect(localStorage.getItem('skyrocket.locale')).toBe('en');
  });
});

/** Souscription factice : affiche l'identité et le mode transmis par le shell. */
function FakeOfflineSubscription(props: MicrofrontendProps) {
  return (
    <p>
      souscription utilisateur={props.userId ?? '-'} horsLigne={props.offline ? 'oui' : 'non'}
    </p>
  );
}

describe('hors ligne', () => {
  afterEach(() => {
    localStorage.clear();
    sessionStorage.clear();
  });

  it('le_shell_hors_ligne_monte_la_souscription_avec_l_identite', async () => {
    vi.spyOn(navigator, 'onLine', 'get').mockReturnValue(false);
    localStorage.setItem(
      'skyrocket.offline.profile',
      JSON.stringify({ sub: 'agent-1', username: 'agent', roles: ['UNDERWRITER'], savedAt: new Date().toISOString() }),
    );
    const auth = createAuth({
      authority: config.oidcAuthority,
      clientId: config.oidcClientId,
      redirectUri: `${config.appUrl}/auth/callback`,
      postLogoutRedirectUri: `${config.appUrl}/`,
    });
    window.history.replaceState(null, '', '/souscription/brouillons');
    render(<ShellApp auth={auth} config={config} remotes={{ ...workingRemotes, subscription: async () => ({ default: FakeOfflineSubscription }) }} />);

    expect(await screen.findByText('souscription utilisateur=agent-1 horsLigne=oui')).toBeInTheDocument();
    expect(screen.getByRole('status')).toHaveTextContent(
      'Hors ligne : vos brouillons restent sur cet appareil et partiront au retour du réseau.',
    );
    expect(screen.getByText('agent')).toBeInTheDocument();
    const nav = screen.getByRole('navigation', { name: 'Modules' });
    expect(within(nav).getByRole('link', { name: 'Souscription' })).toBeInTheDocument();
    // Ni connexion ni déconnexion sans réseau ; aucun appel à l'API (msw refuse toute requête non prévue).
    expect(screen.queryByRole('button', { name: 'Se connecter' })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Se déconnecter' })).not.toBeInTheDocument();
  });

  it('en_ligne_la_souscription_recoit_l_identite_de_la_session', async () => {
    await renderShell({
      roles: ['UNDERWRITER'],
      path: '/souscription/clients',
      remotes: { ...workingRemotes, subscription: async () => ({ default: FakeOfflineSubscription }) },
    });
    expect(await screen.findByText('souscription utilisateur=u horsLigne=non')).toBeInTheDocument();
    expect(screen.queryByText(/^Hors ligne/)).not.toBeInTheDocument();
  });
});
