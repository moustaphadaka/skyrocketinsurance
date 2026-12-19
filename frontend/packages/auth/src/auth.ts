import { UserManager, type User } from 'oidc-client-ts';

export interface AuthConfig {
  /** Émetteur OIDC, par exemple http://localhost:8180/realms/skyrocket. */
  authority: string;
  clientId: string;
  /** Adresse de retour après connexion (route de rappel du shell). */
  redirectUri: string;
  postLogoutRedirectUri: string;
  scope?: string;
}

export interface Auth {
  readonly userManager: UserManager;
  /** Jeton d'accès de la session, s'il est encore valide. */
  getAccessToken(): Promise<string | undefined>;
  /** Redirige vers Keycloak ; returnTo est la page à rouvrir après connexion. */
  login(returnTo?: string): Promise<void>;
  logout(): Promise<void>;
  /** Termine la connexion sur la route de rappel ; renvoie la page à rouvrir. */
  completeLogin(): Promise<string>;
}

/**
 * Authentification du back-office : code d'autorisation avec PKCE (S256) auprès de Keycloak, session
 * conservée dans le sessionStorage de l'onglet, renouvellement silencieux du jeton.
 */
export function createAuth(config: AuthConfig): Auth {
  const userManager = new UserManager({
    authority: config.authority,
    client_id: config.clientId,
    redirect_uri: config.redirectUri,
    post_logout_redirect_uri: config.postLogoutRedirectUri,
    response_type: 'code',
    scope: config.scope ?? 'openid profile',
    disablePKCE: false,
    automaticSilentRenew: true,
  });

  return {
    userManager,
    async getAccessToken() {
      const user = await userManager.getUser();
      return user && !user.expired ? user.access_token : undefined;
    },
    login: (returnTo = '/') => userManager.signinRedirect({ state: { returnTo } }),
    logout: () => userManager.signoutRedirect(),
    async completeLogin() {
      const user: User = await userManager.signinRedirectCallback();
      const state = user.state as { returnTo?: unknown } | undefined;
      // Seul un chemin interne est accepté, pour ne jamais rediriger hors de l'application.
      return typeof state?.returnTo === 'string' && state.returnTo.startsWith('/') && !state.returnTo.startsWith('//')
        ? state.returnTo
        : '/';
    },
  };
}
