import { render, screen } from '@testing-library/react';
import { User } from 'oidc-client-ts';
import { describe, expect, it, vi } from 'vitest';
import { AuthProvider, createAuth, rolesFromAccessToken, useAuth } from './index';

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
