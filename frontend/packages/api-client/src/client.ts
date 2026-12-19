import type { Locale } from '@skyrocket/i18n';
import { ApiProblemError, problemOf } from './problem';
import type { CatalogProductPage, CatalogProductVersion, GlossaryTermPage, PageRequest } from './types';

export interface ApiClientOptions {
  /** Racine de l'API, par exemple http://localhost:8080. */
  baseUrl: string;
  /** Jeton d'accès courant, ou undefined hors session (appels publics). */
  getAccessToken: () => Promise<string | undefined>;
  /** Langue des libellés demandés (en-tête Accept-Language). */
  locale: Locale;
  /** Implémentation de fetch (tests, instrumentation) ; celle du navigateur par défaut. */
  fetch?: typeof fetch;
}

export interface ApiClient {
  listCatalogProducts(page?: PageRequest): Promise<CatalogProductPage>;
  getCatalogProductVersion(code: string, version: string): Promise<CatalogProductVersion>;
  listGlossaryTerms(page?: PageRequest): Promise<GlossaryTermPage>;
}

/** Client des API SkyRocket : jeton, langue, et erreurs converties en {@link ApiProblemError}. */
export function createApiClient(options: ApiClientOptions): ApiClient {
  const doFetch = options.fetch ?? globalThis.fetch.bind(globalThis);

  async function get<T>(path: string, query: Record<string, string | number | undefined> = {}): Promise<T> {
    // Concaténation et non new URL(path, base) : un chemin absolu effacerait le préfixe de la racine.
    const url = new URL(options.baseUrl.replace(/\/+$/, '') + path);
    for (const [name, value] of Object.entries(query)) {
      if (value !== undefined) {
        url.searchParams.set(name, String(value));
      }
    }
    const headers = new Headers({ Accept: 'application/json', 'Accept-Language': options.locale });
    const token = await options.getAccessToken();
    if (token) {
      headers.set('Authorization', `Bearer ${token}`);
    }
    const response = await doFetch(url, { headers });
    if (!response.ok) {
      throw new ApiProblemError(response.status, await problemOf(response));
    }
    return (await response.json()) as T;
  }

  return {
    listCatalogProducts: (page = {}) =>
      get<CatalogProductPage>('/api/v1/catalog/products', { cursor: page.cursor, limit: page.limit }),
    getCatalogProductVersion: (code, version) =>
      get<CatalogProductVersion>(
        `/api/v1/catalog/products/${encodeURIComponent(code)}/versions/${encodeURIComponent(version)}`,
      ),
    listGlossaryTerms: (page = {}) =>
      get<GlossaryTermPage>('/api/v1/glossary', { cursor: page.cursor, limit: page.limit }),
  };
}
