/** Adresses du shell, lues des variables PUBLIC_* au build (Rsbuild) ; valeurs du poste local par défaut. */
export interface ShellConfig {
  apiBaseUrl: string;
  oidcAuthority: string;
  oidcClientId: string;
  /** Adresse publique du shell : base des redirections OIDC. */
  appUrl: string;
}

export function readShellConfig(): ShellConfig {
  const env = import.meta.env;
  return {
    apiBaseUrl: env.PUBLIC_API_BASE_URL ?? 'http://localhost:8080',
    oidcAuthority: env.PUBLIC_OIDC_AUTHORITY ?? 'http://localhost:8180/realms/skyrocket',
    oidcClientId: env.PUBLIC_OIDC_CLIENT_ID ?? 'skyrocket-backoffice',
    appUrl: env.PUBLIC_APP_URL ?? window.location.origin,
  };
}
