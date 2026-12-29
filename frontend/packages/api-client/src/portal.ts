import type { Locale } from '@skyrocket/i18n';
import { ApiProblemError, problemOf } from './problem';
import type {
  PortalBrand,
  PortalMe,
  PortalPolicyDetail,
  PortalPolicyPage,
  PortalSession,
  PortalSignInChallenge,
} from './types';

export interface PortalClientOptions {
  /** Racine de l'API, par exemple http://localhost:8080. */
  baseUrl: string;
  /** Code public du locataire porté par l'adresse de l'espace client (SKYROCKET…). */
  tenant: string;
  /** Jeton d'accès du portail courant, ou undefined hors session. */
  getAccessToken: () => Promise<string | undefined>;
  /** Langue des libellés demandés (en-tête Accept-Language) ; français par défaut. */
  locale?: Locale;
  /** Implémentation de fetch (tests) ; celle du navigateur par défaut. */
  fetch?: typeof fetch;
}

export interface PortalClient {
  /** Marque publique du locataire (nom, couleur), sans jeton. */
  getBrand(): Promise<PortalBrand>;
  /** Envoie un code de connexion au téléphone ; même réponse que le numéro soit connu ou non (429 si trop tôt). */
  startSignIn(phone: string): Promise<PortalSignInChallenge>;
  /** Vérifie le code reçu ; avec trustDevice, la session porte une seule fois le jeton de l'appareil. */
  verifySignIn(challengeId: string, code: string, trustDevice: boolean): Promise<PortalSession>;
  /** Rouvre une session sans code depuis un appareil de confiance (401 DEVICE_NOT_TRUSTED s'il ne l'est plus). */
  openDeviceSession(deviceToken: string): Promise<PortalSession>;
  /** Ferme la session ; avec le jeton de l'appareil, celui-ci n'est plus reconnu. */
  signOut(deviceToken?: string): Promise<void>;
  getMe(): Promise<PortalMe>;
  listPolicies(page?: { cursor?: string; limit?: number }): Promise<PortalPolicyPage>;
  getPolicy(id: string): Promise<PortalPolicyDetail>;
  /** Octets d'un document par son lien href (relatif à la racine de l'API). */
  downloadDocument(href: string): Promise<Blob>;
}

const TENANT_CODE = /^[A-Z0-9][A-Z0-9-]{1,31}$/;

interface SendOptions {
  method?: 'GET' | 'POST';
  body?: unknown;
  query?: Record<string, string | number | undefined>;
  accept?: string;
  authenticated: boolean;
}

/**
 * Client de l'espace client : appels de connexion publics sous le code du locataire, lectures du client avec le jeton
 * du portail ; erreurs converties en {@link ApiProblemError} (délai d'attente d'un 429 dans retryAfterSeconds). Aucune
 * clé d'idempotence : les étapes de connexion en sont exemptées par le contrat (x-authentication-step).
 */
export function createPortalClient(options: PortalClientOptions): PortalClient {
  if (!TENANT_CODE.test(options.tenant)) {
    throw new Error(`Code de locataire invalide : « ${options.tenant} ».`);
  }
  const doFetch = options.fetch ?? globalThis.fetch.bind(globalThis);
  const root = options.baseUrl.replace(/\/+$/, '');
  const tenantPath = `/api/v1/portal/${options.tenant}`;

  async function send(path: string, { method = 'GET', body, query = {}, accept = 'application/json', authenticated }: SendOptions) {
    const url = new URL(root + path);
    for (const [name, value] of Object.entries(query)) {
      if (value !== undefined) {
        url.searchParams.set(name, String(value));
      }
    }
    const headers = new Headers({ Accept: accept, 'Accept-Language': options.locale ?? 'fr' });
    if (body !== undefined) {
      headers.set('Content-Type', 'application/json');
    }
    if (authenticated) {
      const token = await options.getAccessToken();
      if (token) {
        headers.set('Authorization', `Bearer ${token}`);
      }
    }
    const response = await doFetch(url, { method, headers, body: body === undefined ? null : JSON.stringify(body) });
    if (!response.ok) {
      throw new ApiProblemError(response.status, await problemOf(response));
    }
    return response;
  }

  async function json<T>(path: string, options: SendOptions): Promise<T> {
    return (await (await send(path, options)).json()) as T;
  }

  return {
    getBrand: () => json<PortalBrand>(`${tenantPath}/brand`, { authenticated: false }),
    startSignIn: (phone) =>
      json<PortalSignInChallenge>(`${tenantPath}/sign-in`, { method: 'POST', body: { phone }, authenticated: false }),
    verifySignIn: (challengeId, code, trustDevice) =>
      json<PortalSession>(`${tenantPath}/sign-in/${encodeURIComponent(challengeId)}/verify`, {
        method: 'POST',
        body: { code, trustDevice },
        authenticated: false,
      }),
    openDeviceSession: (deviceToken) =>
      json<PortalSession>(`${tenantPath}/sessions/device`, { method: 'POST', body: { deviceToken }, authenticated: false }),
    signOut: async (deviceToken) => {
      await send('/api/v1/portal/sign-out', {
        method: 'POST',
        body: deviceToken === undefined ? undefined : { deviceToken },
        authenticated: true,
      });
    },
    getMe: () => json<PortalMe>('/api/v1/portal/me', { authenticated: true }),
    listPolicies: (page = {}) =>
      json<PortalPolicyPage>('/api/v1/portal/policies', {
        query: { limit: page.limit, cursor: page.cursor },
        authenticated: true,
      }),
    getPolicy: (id) => json<PortalPolicyDetail>(`/api/v1/portal/policies/${encodeURIComponent(id)}`, { authenticated: true }),
    downloadDocument: async (href) => {
      if (!href.startsWith('/api/v1/portal/policies/')) {
        throw new Error(`Lien de document inattendu : « ${href} ».`);
      }
      return (await send(href, { accept: 'application/pdf', authenticated: true })).blob();
    },
  };
}
