import { loadRemote } from '@module-federation/runtime';
import type { RemoteModule, Remotes } from './remotes';

type LoadRemote = (id: string) => Promise<RemoteModule | null | undefined>;

/**
 * Distants déclarés dans rsbuild.config.ts, chargés par le runtime Module Federation.
 *
 * Pas d'`import('mfe_product_studio/App')` : après un échec, le chargeur du bundler garde en cache un
 * module vide et « Réessayer » ne remonterait jamais le distant ; `loadRemote` refait la requête.
 */
export function remotesFrom(load: LoadRemote): Remotes {
  const module = (id: string) => async () => {
    const loaded = await load(id);
    if (!loaded) {
      throw new Error(`Module fédéré « ${id} » introuvable.`);
    }
    return loaded;
  };
  return {
    productStudio: module('mfe_product_studio/App'),
    admin: module('mfe_admin/App'),
    tasks: module('mfe_tasks/App'),
    subscription: module('mfe_subscription/App'),
    docaiReview: module('mfe_docai_review/App'),
  };
}

export const federatedRemotes: Remotes = remotesFrom((id) => loadRemote<RemoteModule>(id));
