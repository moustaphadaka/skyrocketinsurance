import vm from 'node:vm';
import { describe, expect, it, vi } from 'vitest';
import SCRIPT from '../dev/retire-service-worker.js?raw';
import defineShellConfig from '../rsbuild.config';

interface Browser {
  controlled: boolean;
  registrations: number;
  cacheNames?: string[];
  unregister?: () => Promise<boolean>;
  serviceWorkerApi?: boolean;
}

/**
 * Lance le script en ligne de la page de développement avec un navigateur simulé. La valeur du script (sa dernière
 * expression) est la promesse du retrait : le test l'attend avant de regarder ce qui a été fait.
 */
async function run(browser: Browser) {
  const registrations = Array.from({ length: browser.registrations }, () => ({
    unregister: vi.fn(browser.unregister ?? (async () => true)),
  }));
  const names = [...(browser.cacheNames ?? [])];
  const caches = {
    keys: vi.fn(async () => [...names]),
    delete: vi.fn(async (name: string) => names.splice(names.indexOf(name), 1).length > 0),
  };
  const reload = vi.fn();
  const navigator =
    browser.serviceWorkerApi === false
      ? {}
      : { serviceWorker: { controller: browser.controlled ? {} : null, getRegistrations: vi.fn(async () => registrations) } };
  const done: unknown = vm.runInContext(SCRIPT, vm.createContext({ navigator, caches, location: { reload }, Promise }));
  await done;
  return { registrations, caches, names, reload };
}

describe('retrait du service worker en développement', () => {
  it('la_page_servie_par_un_ancien_service_worker_le_retire_et_se_recharge_une_fois', async () => {
    const browser = await run({ controlled: true, registrations: 1, cacheNames: ['skyrocket-shell-v1', 'autre-application'] });

    expect(browser.registrations[0]?.unregister).toHaveBeenCalledOnce();
    expect(browser.names).toEqual(['autre-application']);
    expect(browser.reload).toHaveBeenCalledOnce();
  });

  it('une_page_sans_service_worker_ne_se_recharge_pas', async () => {
    const browser = await run({ controlled: false, registrations: 0, cacheNames: ['skyrocket-shell-v1'] });

    expect(browser.names).toEqual([]);
    expect(browser.reload).not.toHaveBeenCalled();
  });

  it('un_service_worker_inscrit_qui_ne_sert_pas_la_page_est_retire_sans_rechargement', async () => {
    const browser = await run({ controlled: false, registrations: 1 });

    expect(browser.registrations[0]?.unregister).toHaveBeenCalledOnce();
    expect(browser.reload).not.toHaveBeenCalled();
  });

  it('un_retrait_refuse_ne_recharge_pas_la_page', async () => {
    const refused = await run({ controlled: true, registrations: 1, unregister: async () => false });
    const failed = await run({ controlled: true, registrations: 1, unregister: () => Promise.reject(new Error('refus')) });

    expect(refused.reload).not.toHaveBeenCalled();
    expect(failed.reload).not.toHaveBeenCalled();
  });

  it('sans_api_service_worker_le_script_ne_fait_rien', async () => {
    const browser = await run({ controlled: false, registrations: 0, serviceWorkerApi: false, cacheNames: ['skyrocket-shell-v1'] });

    expect(browser.caches.keys).not.toHaveBeenCalled();
    expect(browser.reload).not.toHaveBeenCalled();
  });

  it('le_script_est_place_en_tete_de_la_page_de_developpement_seulement', () => {
    const tags = (command: string) => {
      const config = typeof defineShellConfig === 'function' ? defineShellConfig({ command, env: 'development' }) : defineShellConfig;
      return (config as { html?: { tags?: unknown } }).html?.tags;
    };

    expect(tags('dev')).toEqual([{ tag: 'script', head: true, append: false, children: SCRIPT }]);
    expect(tags('build')).toBeUndefined();
  });
});
