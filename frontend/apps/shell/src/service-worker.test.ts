import vm from 'node:vm';
import { describe, expect, it, vi } from 'vitest';
import SCRIPT from '../public/sw.js?raw';
import { registerServiceWorker } from './service-worker-registration';

const SHELL = 'http://localhost:3000';
const SUBSCRIPTION = 'http://localhost:3004';

type Route = 'network-only' | 'page' | 'cache-first' | 'network-first' | 'bypass';
interface FakeRequest {
  url: string;
  method: string;
  mode: string;
}

const keyOf = (request: string | FakeRequest) => (typeof request === 'string' ? new URL(request, SHELL).href : request.url);

/**
 * Service worker chargé dans un contexte vm : `self`, `caches` et `fetch` simulés. Les réponses gardées sont rangées
 * par adresse, comme le fait Cache Storage.
 */
function loadWorker(network: (url: string) => Response | Promise<Response>) {
  const listeners: Record<string, ((event: unknown) => void)[]> = {};
  const store = new Map<string, Response>();
  const cache = {
    match: async (request: string | FakeRequest) => store.get(keyOf(request))?.clone(),
    put: async (request: string | FakeRequest, response: Response) => {
      store.set(keyOf(request), response.clone());
    },
    keys: async () => [...store.keys()].map((url) => ({ url })),
    delete: async (request: string | FakeRequest) => store.delete(keyOf(request)),
  };
  const fetch = vi.fn(async (request: string | FakeRequest) => network(keyOf(request)));
  const self = {
    location: new URL(`${SHELL}/sw.js?remotes=${encodeURIComponent(SUBSCRIPTION)}`),
    addEventListener: (type: string, listener: (event: unknown) => void) => (listeners[type] ??= []).push(listener),
    skipWaiting: async () => undefined,
    clients: { claim: async () => undefined },
  } as Record<string, unknown>;
  const caches = { open: async () => cache, keys: async () => ['skyrocket-shell-v1', 'skyrocket-old'], delete: vi.fn(async (_name: string) => true) };
  vm.runInContext(SCRIPT, vm.createContext({ self, caches, fetch, Request, Response, URL, Promise, console }));

  const dispatch = async (type: string, fields: object) => {
    const pending: Promise<unknown>[] = [];
    let response: Promise<Response> | undefined;
    for (const listener of listeners[type] ?? []) {
      listener({
        ...fields,
        waitUntil: (promise: Promise<unknown>) => pending.push(promise),
        respondWith: (promise: Promise<Response>) => {
          response = promise;
        },
      });
    }
    await Promise.all(pending);
    return response;
  };
  return {
    store,
    fetch,
    caches,
    route: (request: FakeRequest) => (self.route as (request: FakeRequest, remotes: string[]) => Route)(request, [SUBSCRIPTION]),
    install: () => dispatch('install', {}),
    activate: () => dispatch('activate', {}),
    message: (data: unknown) => dispatch('message', { data }),
    request: (url: string, mode = 'cors', method = 'GET') => dispatch('fetch', { request: { url, mode, method } }),
  };
}

const offline = () => Promise.reject(new TypeError('Failed to fetch'));
const get = (url: string, mode = 'cors'): FakeRequest => ({ url, method: 'GET', mode });
const PAGE_HTML = '<!doctype html><html>shell</html>';
/** Repli HTML du serveur (Rsbuild server.htmlFallback) pour un fichier absent : 200 et la page, pas le fichier. */
const htmlFallback = () => new Response(PAGE_HTML, { headers: { 'Content-Type': 'text/html; charset=utf-8' } });
const script = (body: string) => new Response(body, { headers: { 'Content-Type': 'text/javascript; charset=utf-8' } });

describe('service worker du shell', () => {
  it('l_api_n_est_jamais_mise_en_cache', async () => {
    const worker = loadWorker(() => Response.json({ items: [] }));

    expect(worker.route(get('http://localhost:8080/api/v1/quotes'))).toBe('network-only');
    expect(worker.route(get(`${SHELL}/api/v1/quotes`))).toBe('network-only');
    expect(worker.route(get('http://localhost:8080/dev/messages'))).toBe('network-only');
    expect(worker.route({ url: `${SHELL}/static/js/index.js`, method: 'POST', mode: 'cors' })).toBe('bypass');
    expect(worker.route(get('http://localhost:8180/realms/skyrocket/protocol/openid-connect/certs'))).toBe('bypass');
    // Le navigateur garde la main : aucune réponse du service worker, rien dans le cache.
    expect(await worker.request('http://localhost:8080/api/v1/quotes')).toBeUndefined();
    expect(await worker.request(`${SHELL}/api/v1/quotes`, 'navigate')).toBeUndefined();
    expect(worker.store.size).toBe(0);
    expect(worker.fetch).not.toHaveBeenCalled();
  });

  it('une_navigation_hors_ligne_rend_la_page_gardee', async () => {
    let online = true;
    const worker = loadWorker((url) => {
      if (!online) {
        return offline();
      }
      if (url === `${SHELL}/manifest.json`) {
        return Response.json({ allFiles: ['/static/js/index.1a2b.js', '/static/css/index.3c4d.css', '/index.html'] });
      }
      return new Response(url.endsWith('.html') ? '<html>shell</html>' : `contenu de ${url}`);
    });

    await worker.install();
    expect([...worker.store.keys()].sort()).toEqual([
      `${SHELL}/index.html`,
      `${SHELL}/static/css/index.3c4d.css`,
      `${SHELL}/static/js/index.1a2b.js`,
    ]);
    online = false;

    expect(worker.route(get(`${SHELL}/souscription/brouillons`, 'navigate'))).toBe('page');
    const page = await worker.request(`${SHELL}/souscription/brouillons`, 'navigate');
    expect(await page!.text()).toBe('<html>shell</html>');
  });

  it('les_fichiers_statiques_se_servent_du_cache', async () => {
    const worker = loadWorker((url) => new Response(`réseau ${url}`));
    worker.store.set(`${SUBSCRIPTION}/static/js/async/4.b5ee.js`, new Response('gardé'));

    expect(worker.route(get(`${SUBSCRIPTION}/static/js/async/4.b5ee.js`))).toBe('cache-first');
    expect(await (await worker.request(`${SUBSCRIPTION}/static/js/async/4.b5ee.js`))!.text()).toBe('gardé');
    expect(worker.fetch).not.toHaveBeenCalled();

    expect(await (await worker.request(`${SHELL}/static/js/lib-react.9f.js`))!.text()).toBe(`réseau ${SHELL}/static/js/lib-react.9f.js`);
    expect(worker.store.has(`${SHELL}/static/js/lib-react.9f.js`)).toBe(true);
    // Un fichier d'une origine inconnue n'est ni servi ni gardé.
    expect(worker.route(get('http://cdn.example/static/js/x.js'))).toBe('bypass');
  });

  it('le_manifeste_d_un_distant_se_relit_d_abord_sur_le_reseau', async () => {
    let version = 'v2';
    const worker = loadWorker((url) => (version === 'hors ligne' ? offline() : Response.json({ url, version })));
    worker.store.set(`${SUBSCRIPTION}/mf-manifest.json`, Response.json({ version: 'v1' }));

    expect(worker.route(get(`${SUBSCRIPTION}/mf-manifest.json`))).toBe('network-first');
    expect(worker.route(get(`${SUBSCRIPTION}/remoteEntry.js`))).toBe('network-first');
    expect(await (await worker.request(`${SUBSCRIPTION}/mf-manifest.json`))!.json()).toMatchObject({ version: 'v2' });

    version = 'hors ligne';
    expect(await (await worker.request(`${SUBSCRIPTION}/mf-manifest.json`))!.json()).toMatchObject({ version: 'v2' });
  });

  it('warm_garde_les_fichiers_du_manifeste_distant', async () => {
    const manifest = {
      metaData: { remoteEntry: { name: 'static/js/mfe_subscription.d84c.js', path: '' }, publicPath: 'auto' },
      exposes: [
        { assets: { js: { sync: ['static/js/async/__federation_expose_App.9c02.js'], async: ['static/js/async/7.aa.js'] }, css: { sync: ['static/css/async/App.18bb.css'], async: [] } } },
      ],
      shared: [{ assets: { js: { sync: ['static/js/async/1.11c4.js'], async: [] }, css: { sync: [], async: [] } } }],
    };
    const worker = loadWorker((url) => (url.endsWith('/mf-manifest.json') ? Response.json(manifest) : new Response(url)));

    await worker.message({ type: 'WARM' });

    expect([...worker.store.keys()].sort()).toEqual([
      `${SUBSCRIPTION}/mf-manifest.json`,
      `${SUBSCRIPTION}/static/css/async/App.18bb.css`,
      `${SUBSCRIPTION}/static/js/async/1.11c4.js`,
      `${SUBSCRIPTION}/static/js/async/7.aa.js`,
      `${SUBSCRIPTION}/static/js/async/__federation_expose_App.9c02.js`,
      `${SUBSCRIPTION}/static/js/mfe_subscription.d84c.js`,
    ]);
  });

  it('warm_retire_les_fichiers_d_une_version_precedente', async () => {
    const manifest = {
      metaData: { remoteEntry: { name: 'static/js/mfe_subscription.new.js', path: '' }, publicPath: 'auto' },
      exposes: [],
      shared: [],
    };
    let remoteUp = true;
    const worker = loadWorker((url) => {
      if (url === `${SHELL}/manifest.json`) {
        return Response.json({ allFiles: ['/index.html', '/static/js/index.new.js'] });
      }
      if (url.startsWith(SUBSCRIPTION) && !remoteUp) {
        return offline();
      }
      return url.endsWith('/mf-manifest.json') ? Response.json(manifest) : new Response(url);
    });
    worker.store.set(`${SHELL}/static/js/index.old.js`, new Response('ancien shell'));
    worker.store.set(`${SUBSCRIPTION}/static/js/mfe_subscription.old.js`, new Response('ancien distant'));

    remoteUp = false;
    await worker.message({ type: 'WARM' });
    // Distant injoignable : sans son manifeste, rien de lui n'est retiré.
    expect(worker.store.has(`${SUBSCRIPTION}/static/js/mfe_subscription.old.js`)).toBe(true);
    expect(worker.store.has(`${SHELL}/static/js/index.old.js`)).toBe(false);
    expect(worker.store.has(`${SHELL}/static/js/index.new.js`)).toBe(true);

    remoteUp = true;
    await worker.message({ type: 'WARM' });
    expect(worker.store.has(`${SUBSCRIPTION}/static/js/mfe_subscription.old.js`)).toBe(false);
    expect(worker.store.has(`${SUBSCRIPTION}/static/js/mfe_subscription.new.js`)).toBe(true);
  });

  it('un_fichier_statique_servi_en_html_est_rendu_sans_etre_garde', async () => {
    const worker = loadWorker(() => htmlFallback());

    const response = await worker.request(`${SHELL}/static/js/index.js`);

    expect(response!.status).toBe(200);
    expect(await response!.text()).toBe(PAGE_HTML);
    expect(worker.store.size).toBe(0);
  });

  it('l_installation_ne_garde_pas_le_repli_html_d_un_fichier_absent', async () => {
    // dist/manifest.json réécrit par rsbuild dev : il liste des fichiers que dist/ n'a pas.
    const worker = loadWorker((url) => {
      if (url === `${SHELL}/manifest.json`) {
        return Response.json({ allFiles: ['/index.html', '/static/js/index.js', '/static/js/lib-react.9f.js'] });
      }
      return url === `${SHELL}/static/js/lib-react.9f.js` ? script('react') : htmlFallback();
    });

    await worker.install();

    // La page, servie en HTML sous son propre nom, reste gardée.
    expect([...worker.store.keys()].sort()).toEqual([`${SHELL}/index.html`, `${SHELL}/static/js/lib-react.9f.js`]);
  });

  it('warm_ne_garde_pas_le_repli_html_d_un_fichier_absent', async () => {
    const manifest = {
      metaData: { remoteEntry: { name: 'static/js/mfe_subscription.d84c.js', path: '' }, publicPath: 'auto' },
      exposes: [{ assets: { js: { sync: ['static/js/async/absent.js'], async: [] }, css: { sync: [], async: [] } } }],
      shared: [],
    };
    const worker = loadWorker((url) => {
      if (url === `${SHELL}/manifest.json`) {
        return Response.json({ allFiles: ['/index.html', '/static/js/index.js'] });
      }
      if (url === `${SUBSCRIPTION}/mf-manifest.json`) {
        return Response.json(manifest);
      }
      return url === `${SUBSCRIPTION}/static/js/mfe_subscription.d84c.js` ? script('entrée') : htmlFallback();
    });

    await worker.message({ type: 'WARM' });

    expect([...worker.store.keys()].sort()).toEqual([
      `${SHELL}/index.html`,
      `${SUBSCRIPTION}/mf-manifest.json`,
      `${SUBSCRIPTION}/static/js/mfe_subscription.d84c.js`,
    ]);
  });

  it('l_activation_efface_le_cache_v1_qui_a_pu_garder_un_repli_html', async () => {
    const worker = loadWorker(() => htmlFallback());

    await worker.activate();

    // Seul l'ancien cache du shell part ; celui d'une autre application reste.
    expect(worker.caches.delete.mock.calls).toEqual([['skyrocket-shell-v1']]);
  });

  it('le_service_worker_s_inscrit_en_production_seulement', async () => {
    const active = { postMessage: vi.fn() };
    const container = { register: vi.fn(async () => undefined), ready: Promise.resolve({ active }) };

    await registerServiceWorker(container, [SUBSCRIPTION, 'http://localhost:3001'], false);
    expect(container.register).not.toHaveBeenCalled();

    await registerServiceWorker(container, [SUBSCRIPTION, 'http://localhost:3001'], true);
    expect(container.register).toHaveBeenCalledWith(
      `/sw.js?remotes=${encodeURIComponent('http://localhost:3004,http://localhost:3001')}`,
      { scope: '/' },
    );
    expect(active.postMessage).toHaveBeenCalledWith({ type: 'WARM' });
  });
});
