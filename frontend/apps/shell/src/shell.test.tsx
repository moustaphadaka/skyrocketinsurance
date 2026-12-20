import { createAuth } from '@skyrocket/auth';
import type { MicrofrontendProps } from '@skyrocket/mfe-runtime';
import { render, screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { User } from 'oidc-client-ts';
import { useEffect, useState } from 'react';
import { describe, expect, it, vi } from 'vitest';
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

const workingRemotes: Remotes = {
  productStudio: async () => ({ default: FakeStudio }),
  admin: async () => ({ default: FakeAdmin }),
};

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
    };
    await renderShell({ roles: ['PRODUCT_DESIGNER'], path: '/produits/catalogue', remotes });

    expect(await screen.findByRole('alert')).toHaveTextContent('Module indisponible');
    expect(screen.getByRole('link', { name: 'Usine à produits' })).toBeInTheDocument();

    available = true;
    await userEvent.click(screen.getByRole('button', { name: 'Réessayer' }));
    expect(await screen.findByText(/^studio/)).toBeInTheDocument();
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
