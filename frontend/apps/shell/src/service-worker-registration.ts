/** Ce que le shell utilise de `navigator.serviceWorker`. */
export interface ServiceWorkerHost {
  register(url: string, options: { scope: string }): Promise<unknown>;
  readonly ready: Promise<{ readonly active: { postMessage(message: unknown): void } | null }>;
}

/**
 * Inscrit le service worker hors ligne (public/sw.js) puis lui demande de garder les fichiers des distants (WARM).
 * En production seulement : en développement, le rechargement à chaud de Rsbuild doit toujours lire le réseau.
 */
export async function registerServiceWorker(
  host: ServiceWorkerHost | undefined,
  remoteOrigins: readonly string[],
  production: boolean,
): Promise<void> {
  if (!production || !host) {
    return;
  }
  await host.register(`/sw.js?remotes=${encodeURIComponent(remoteOrigins.join(','))}`, { scope: '/' });
  const registration = await host.ready;
  registration.active?.postMessage({ type: 'WARM' });
}
