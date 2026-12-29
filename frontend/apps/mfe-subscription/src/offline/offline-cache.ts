import { ApiProblemError } from '@skyrocket/api-client';
import type { Vault } from '@skyrocket/offline';

const CACHE = 'cache';

/** Sans réseau, la donnée n'a jamais été lue en ligne sur cet appareil. */
export class NotKeptOfflineError extends Error {
  constructor(readonly key: string) {
    super(`Pas gardé sur l'appareil : ${key}.`);
    this.name = 'NotKeptOfflineError';
  }
}

/** La requête n'a pas atteint le serveur (réseau coupé, serveur injoignable) : rien n'a été refusé. */
export function isNetworkFailure(error: unknown): boolean {
  return error instanceof TypeError && !(error instanceof ApiProblemError);
}

/**
 * Lecture servie par l'API et gardée au coffre ; sans réseau, ou quand la requête n'aboutit pas, la dernière
 * version gardée. Un refus du serveur (4xx, 5xx) n'est jamais masqué par le coffre.
 */
export async function keptRead<T>(
  vault: Vault | undefined,
  key: string,
  offline: boolean,
  fetcher: () => Promise<T>,
): Promise<T> {
  const fromVault = async () => {
    const kept = vault ? await vault.get<T>(CACHE, key).catch(() => undefined) : undefined;
    if (kept === undefined) {
      throw new NotKeptOfflineError(key);
    }
    return kept;
  };
  if (offline) {
    return fromVault();
  }
  try {
    const value = await fetcher();
    if (vault) {
      await vault.put(CACHE, key, value).catch(() => undefined);
    }
    return value;
  } catch (error) {
    // Sans coffre (pas d'utilisateur connu), l'erreur du réseau reste celle qu'affiche l'écran.
    if (vault && isNetworkFailure(error)) {
      return fromVault();
    }
    throw error;
  }
}
