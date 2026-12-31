/*
 * Service worker du shell (§8.5, hors ligne) : l'application s'ouvre sans réseau une fois visitée.
 *
 * - navigation : réseau d'abord, puis la page gardée (/index.html) ;
 * - fichiers /static/ du shell et des distants (noms empreints, immuables) : cache d'abord ; une réponse HTML sous
 *   /static/ (repli du serveur pour un fichier absent) passe sans être gardée ;
 * - mf-manifest.json et remoteEntry.js des distants : réseau d'abord, pour suivre leurs déploiements ;
 * - /api/ et /dev/ : réseau seul, jamais gardés (les données hors ligne vivent dans le coffre chiffré) ;
 * - toute autre origine : le navigateur garde la main.
 *
 * Les origines des distants arrivent par ?remotes= (inscription par le shell). À l'installation, les fichiers du
 * manifeste du shell (/manifest.json, Rsbuild) sont gardés ; le message WARM, envoyé à chaque ouverture, garde aussi
 * les fichiers listés par le mf-manifest.json de chaque distant et retire ceux d'une version précédente.
 */
'use strict';

// v2 : un repli HTML n'est plus gardé sous /static/ ; l'activation efface v1, qui a pu en garder (ADR-0043).
const CACHE = 'skyrocket-shell-v2';
const PAGE = '/index.html';
const REMOTES = (new URL(self.location.href).searchParams.get('remotes') || '')
  .split(',')
  .map((origin) => origin.trim())
  .filter(Boolean)
  .map((origin) => new URL(origin).origin);

/** Stratégie d'une requête : 'page', 'cache-first', 'network-first', 'network-only' ou 'bypass'. */
function route(request, remotes) {
  if (request.method !== 'GET') {
    return 'bypass';
  }
  const url = new URL(request.url);
  if (url.pathname.startsWith('/api/') || url.pathname.startsWith('/dev/')) {
    return 'network-only';
  }
  const shell = url.origin === self.location.origin;
  if (!shell && !remotes.includes(url.origin)) {
    return 'bypass';
  }
  if (request.mode === 'navigate') {
    return shell ? 'page' : 'bypass';
  }
  if (url.pathname.endsWith('/mf-manifest.json') || url.pathname.endsWith('/remoteEntry.js')) {
    return 'network-first';
  }
  return url.pathname.startsWith('/static/') ? 'cache-first' : 'bypass';
}
self.route = route;

/**
 * Réponse HTML sous /static/ : le repli du serveur (la page index.html, en 200) pour un fichier absent, pas le
 * fichier. Gardée, elle serait servie en script à chaque ouverture (« Unexpected token '<' », page blanche).
 */
function isHtmlFallback(url, response) {
  return new URL(url).pathname.startsWith('/static/') && /^text\/html\b/i.test(response.headers.get('Content-Type') || '');
}

/** Lit une ressource et la garde si le serveur l'a servie (réponse 2xx qui n'est pas un repli HTML). */
async function fetchAndKeep(cache, url) {
  const response = await fetch(url);
  if (response.ok && !isHtmlFallback(url, response)) {
    await cache.put(url, response.clone());
  }
  return response;
}

async function page(request) {
  const cache = await caches.open(CACHE);
  try {
    const response = await fetch(request);
    if (response.ok) {
      await cache.put(new URL(PAGE, self.location.origin).href, response.clone());
    }
    return response;
  } catch (error) {
    const kept = await cache.match(new URL(PAGE, self.location.origin).href);
    if (kept) {
      return kept;
    }
    throw error;
  }
}

async function cacheFirst(request) {
  const cache = await caches.open(CACHE);
  const kept = await cache.match(request.url);
  if (kept) {
    return kept;
  }
  try {
    // Lecture en CORS : une réponse opaque (script sans crossorigin) compterait des Mo dans le quota.
    return await fetchAndKeep(cache, request.url);
  } catch {
    return fetch(request);
  }
}

async function networkFirst(request) {
  const cache = await caches.open(CACHE);
  try {
    return await fetchAndKeep(cache, request.url);
  } catch (error) {
    const kept = await cache.match(request.url);
    if (kept) {
      return kept;
    }
    throw error;
  }
}

self.addEventListener('fetch', (event) => {
  const strategy = route(event.request, REMOTES);
  if (strategy === 'page') {
    event.respondWith(page(event.request));
  } else if (strategy === 'cache-first') {
    event.respondWith(cacheFirst(event.request));
  } else if (strategy === 'network-first') {
    event.respondWith(networkFirst(event.request));
  }
});

/** Fichiers du shell d'après /manifest.json (Rsbuild output.manifest) : la page et les fichiers /static/. */
async function shellFiles() {
  const response = await fetch(new URL('/manifest.json', self.location.origin).href);
  if (!response.ok) {
    throw new Error(`manifest.json : ${response.status}`);
  }
  const manifest = await response.json();
  return (manifest.allFiles || [])
    .filter((file) => file === PAGE || file.startsWith('/static/'))
    .map((file) => new URL(file, self.location.origin).href);
}

/** Fichiers d'un distant d'après son mf-manifest.json (entrée, modules exposés, dépendances partagées). */
async function remoteFiles(cache, origin) {
  const manifestUrl = new URL('/mf-manifest.json', origin).href;
  const response = await fetchAndKeep(cache, manifestUrl);
  if (!response.ok) {
    throw new Error(`${manifestUrl} : ${response.status}`);
  }
  const manifest = await response.json();
  const meta = manifest.metaData || {};
  const base = meta.publicPath && meta.publicPath !== 'auto' ? new URL(meta.publicPath, manifestUrl).href : manifestUrl;
  const names = [];
  if (meta.remoteEntry && meta.remoteEntry.name) {
    names.push(`${meta.remoteEntry.path ? `${meta.remoteEntry.path.replace(/\/$/, '')}/` : ''}${meta.remoteEntry.name}`);
  }
  for (const item of [...(manifest.exposes || []), ...(manifest.shared || [])]) {
    for (const kind of ['js', 'css']) {
      const assets = (item.assets && item.assets[kind]) || {};
      names.push(...(assets.sync || []), ...(assets.async || []));
    }
  }
  return names.map((name) => new URL(name, base).href);
}

/** Garde les fichiers absents du cache ; la page, qui change à chaque déploiement, est toujours relue. */
async function keepAll(cache, urls) {
  await Promise.allSettled(
    urls.map(async (url) => {
      if (new URL(url).pathname === PAGE || !(await cache.match(url))) {
        await fetchAndKeep(cache, url);
      }
    }),
  );
}

/** Garde les fichiers listés et retire les fichiers /static/ de la même origine qu'aucun manifeste ne liste plus. */
async function refresh(cache, origin, urls) {
  await keepAll(cache, urls);
  const listed = new Set(urls);
  const stale = (await cache.keys()).filter((request) => {
    const url = new URL(request.url);
    return url.origin === origin && url.pathname.startsWith('/static/') && !listed.has(request.url);
  });
  await Promise.all(stale.map((request) => cache.delete(request)));
}

async function warm() {
  const cache = await caches.open(CACHE);
  await Promise.allSettled([
    shellFiles().then((urls) => refresh(cache, self.location.origin, urls)),
    ...REMOTES.map((origin) => remoteFiles(cache, origin).then((urls) => refresh(cache, origin, urls))),
  ]);
}

self.addEventListener('install', (event) => {
  event.waitUntil(
    caches
      .open(CACHE)
      .then((cache) => shellFiles().then((urls) => keepAll(cache, urls)))
      .catch(() => undefined)
      .then(() => self.skipWaiting()),
  );
});

self.addEventListener('activate', (event) => {
  event.waitUntil(
    caches
      .keys()
      .then((names) => Promise.all(names.filter((name) => name.startsWith('skyrocket-shell-') && name !== CACHE).map((name) => caches.delete(name))))
      .then(() => self.clients.claim()),
  );
});

self.addEventListener('message', (event) => {
  if (event.data && event.data.type === 'WARM') {
    event.waitUntil(warm());
  }
});
