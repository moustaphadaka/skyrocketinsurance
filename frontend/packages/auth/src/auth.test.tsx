import { act, render, screen } from '@testing-library/react';
import { User } from 'oidc-client-ts';
import { useEffect, useState } from 'react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { AuthProvider, createAuth, OFFLINE_PROFILE_KEY, rolesFromAccessToken, useAuth } from './index';

const config = {
  authority: 'http://localhost:8180/realms/skyrocket',
  clientId: 'skyrocket-backoffice',
  redirectUri: 'http://localhost:3000/auth/callback',
  postLogoutRedirectUri: 'http://localhost:3000/',
};

/** Jeton d'accès factice (non signé) : seule la charge utile est lue côté navigateur. */
function accessToken(payload: object): string {
  const encode = (value: object) => btoa(JSON.stringify(value)).replace(/=+$/, '').replace(/\+/g, '-').replace(/\//g, '_');
  return `${encode({ alg: 'none' })}.${encode(payload)}.signature`;
}

function storedUser(expiresInSeconds: number, roles: string[] = ['UNDERWRITER']): User {
  return new User({
    access_token: accessToken({ realm_access: { roles: [...roles, 'offline_access'] }, tenant_id: 'x' }),
    token_type: 'Bearer',
    profile: { sub: 'agent', iss: config.authority, aud: config.clientId, exp: 0, iat: 0, preferred_username: 'agent' },
    expires_at: Math.floor(Date.now() / 1000) + expiresInSeconds,
  });
}

describe('rolesFromAccessToken', () => {
  it('lit les rôles métier du realm', () => {
    expect(rolesFromAccessToken(accessToken({ realm_access: { roles: ['UNDERWRITER', 'BROKER'] } }))).toEqual([
      'UNDERWRITER',
      'BROKER',
    ]);
  });

  it('renvoie une liste vide pour un jeton illisible ou sans rôles', () => {
    expect(rolesFromAccessToken('pas-un-jwt')).toEqual([]);
    expect(rolesFromAccessToken(accessToken({ sub: 'x' }))).toEqual([]);
  });
});

describe('createAuth', () => {
  it('configure le code d’autorisation avec PKCE auprès de Keycloak', () => {
    const auth = createAuth(config);
    expect(auth.userManager.settings.authority).toBe(config.authority);
    expect(auth.userManager.settings.client_id).toBe('skyrocket-backoffice');
    expect(auth.userManager.settings.response_type).toBe('code');
    expect(auth.userManager.settings.scope).toBe('openid profile');
    expect(auth.userManager.settings.disablePKCE).toBe(false);
  });

  it('ne fournit un jeton que pour une session valide', async () => {
    const auth = createAuth(config);
    expect(await auth.getAccessToken()).toBeUndefined();

    await auth.userManager.storeUser(storedUser(-60));
    expect(await auth.getAccessToken()).toBeUndefined();

    const user = storedUser(300);
    await auth.userManager.storeUser(user);
    expect(await auth.getAccessToken()).toBe(user.access_token);
  });
});

describe('completeLogin', () => {
  it.each([
    ['/produits/catalogue', '/produits/catalogue'],
    ['//evil.example/piege', '/'],
    ['https://evil.example', '/'],
    [undefined, '/'],
  ])('rouvre « %s » → %s', async (returnTo, expected) => {
    const auth = createAuth(config);
    const user = storedUser(300);
    Object.assign(user, { state: returnTo === undefined ? undefined : { returnTo } });
    vi.spyOn(auth.userManager, 'signinRedirectCallback').mockResolvedValue(user);
    expect(await auth.completeLogin()).toBe(expected);
  });
});

function WhoAmI() {
  const { user, roles } = useAuth();
  return <p>{user ? `${user.profile.preferred_username} : ${roles.join(', ')}` : 'anonyme'}</p>;
}

describe('AuthProvider', () => {
  it('expose l’utilisateur connecté et ses rôles', async () => {
    const auth = createAuth(config);
    await auth.userManager.storeUser(storedUser(300, ['PRODUCT_DESIGNER']));
    render(
      <AuthProvider auth={auth}>
        <WhoAmI />
      </AuthProvider>,
    );
    expect(await screen.findByText('agent : PRODUCT_DESIGNER')).toBeInTheDocument();
  });

  it('reste anonyme sans session', async () => {
    render(
      <AuthProvider auth={createAuth(config)}>
        <WhoAmI />
      </AuthProvider>,
    );
    expect(await screen.findByText('anonyme')).toBeInTheDocument();
  });
});

function Session() {
  const { status, userId, roles, getAccessToken } = useAuth();
  const [token, setToken] = useState<string>();
  useEffect(() => {
    void getAccessToken().then(setToken);
  }, [getAccessToken, status]);
  return (
    <p>
      {status} {userId ?? '-'} {roles.join(',') || '-'} jeton={token ? 'oui' : 'non'}
    </p>
  );
}

function profile(daysAgo: number) {
  return JSON.stringify({
    sub: 'agent',
    username: 'agent',
    roles: ['UNDERWRITER'],
    tenantId: 'x',
    savedAt: new Date(Date.now() - daysAgo * 86_400_000).toISOString(),
  });
}

describe('session hors ligne', () => {
  let online = true;
  beforeEach(() => {
    online = true;
    vi.spyOn(navigator, 'onLine', 'get').mockImplementation(() => online);
  });
  afterEach(() => {
    localStorage.clear();
    sessionStorage.clear();
  });

  it('hors_ligne_avec_un_profil_recent_la_session_est_hors_ligne', async () => {
    localStorage.setItem(OFFLINE_PROFILE_KEY, profile(1));
    online = false;
    render(
      <AuthProvider auth={createAuth(config)}>
        <Session />
      </AuthProvider>,
    );
    expect(await screen.findByText('offline agent UNDERWRITER jeton=non')).toBeInTheDocument();
  });

  it('hors_ligne_sans_profil_la_connexion_est_demandee', async () => {
    online = false;
    render(
      <AuthProvider auth={createAuth(config)}>
        <Session />
      </AuthProvider>,
    );
    expect(await screen.findByText('anonymous - - jeton=non')).toBeInTheDocument();
  });

  it('un_profil_de_plus_de_7_jours_ne_vaut_plus', async () => {
    localStorage.setItem(OFFLINE_PROFILE_KEY, profile(8));
    online = false;
    render(
      <AuthProvider auth={createAuth(config)}>
        <Session />
      </AuthProvider>,
    );
    expect(await screen.findByText('anonymous - - jeton=non')).toBeInTheDocument();
    expect(localStorage.getItem(OFFLINE_PROFILE_KEY)).toBeNull();
  });

  it('en_ligne_sans_session_le_profil_ne_suffit_pas', async () => {
    localStorage.setItem(OFFLINE_PROFILE_KEY, profile(1));
    render(
      <AuthProvider auth={createAuth(config)}>
        <Session />
      </AuthProvider>,
    );
    expect(await screen.findByText('anonymous - - jeton=non')).toBeInTheDocument();
  });

  it('une_session_en_ligne_garde_le_profil_hors_ligne', async () => {
    const auth = createAuth(config);
    await auth.userManager.storeUser(storedUser(300, ['UNDERWRITER']));
    render(
      <AuthProvider auth={auth}>
        <Session />
      </AuthProvider>,
    );
    expect(await screen.findByText('authenticated agent UNDERWRITER jeton=oui')).toBeInTheDocument();
    const saved = JSON.parse(localStorage.getItem(OFFLINE_PROFILE_KEY) ?? '{}') as Record<string, unknown>;
    expect(saved).toMatchObject({ sub: 'agent', username: 'agent', roles: ['UNDERWRITER'], tenantId: 'x' });
    expect(Date.now() - Date.parse(String(saved.savedAt))).toBeLessThan(60_000);
  });

  it('le_retour_du_reseau_relit_la_session', async () => {
    localStorage.setItem(OFFLINE_PROFILE_KEY, profile(1));
    online = false;
    const auth = createAuth(config);
    render(
      <AuthProvider auth={auth}>
        <Session />
      </AuthProvider>,
    );
    expect(await screen.findByText('offline agent UNDERWRITER jeton=non')).toBeInTheDocument();

    // Le réseau revient sans session valide : la connexion est demandée.
    online = true;
    act(() => {
      window.dispatchEvent(new Event('online'));
    });
    expect(await screen.findByText('anonymous - - jeton=non')).toBeInTheDocument();

    // Le réseau retombe : la session hors ligne revient ; puis il revient avec une session valide.
    online = false;
    act(() => {
      window.dispatchEvent(new Event('offline'));
    });
    expect(await screen.findByText('offline agent UNDERWRITER jeton=non')).toBeInTheDocument();
    await auth.userManager.storeUser(storedUser(300, ['UNDERWRITER']));
    online = true;
    act(() => {
      window.dispatchEvent(new Event('online'));
    });
    expect(await screen.findByText('authenticated agent UNDERWRITER jeton=oui')).toBeInTheDocument();
  });

  it('la_deconnexion_efface_le_profil', async () => {
    const auth = createAuth(config);
    const signout = vi.spyOn(auth.userManager, 'signoutRedirect').mockResolvedValue();
    await auth.userManager.storeUser(storedUser(300));
    function SignOut() {
      const { status, logout } = useAuth();
      return status === 'authenticated' ? <button onClick={() => void logout()}>sortir</button> : null;
    }
    render(
      <AuthProvider auth={auth}>
        <SignOut />
      </AuthProvider>,
    );
    const button = await screen.findByRole('button', { name: 'sortir' });
    expect(localStorage.getItem(OFFLINE_PROFILE_KEY)).not.toBeNull();
    button.click();
    await vi.waitFor(() => expect(signout).toHaveBeenCalled());
    expect(localStorage.getItem(OFFLINE_PROFILE_KEY)).toBeNull();
  });
});
