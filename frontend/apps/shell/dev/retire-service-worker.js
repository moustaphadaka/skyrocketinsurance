/*
 * Script en ligne de la page du serveur de développement (rsbuild.config.ts, `rsbuild dev` seulement).
 *
 * Un build de production ouvert sur la même origine (aperçu, parcours E2E, budget) inscrit le service worker hors
 * ligne (public/sw.js). Il reste inscrit sous `rsbuild dev` et sert alors les fichiers /static/ depuis son cache, or en
 * développement ces fichiers ne portent pas d'empreinte : après un changement de code, la page reçoit l'ancien
 * index.js, dont le rechargement à chaud ne correspond plus au serveur et recharge la page, qui reçoit encore l'ancien
 * index.js… La page (navigation) vient toujours du réseau : ce script, placé dedans, agit même quand les autres
 * scripts viennent du cache périmé. Il retire le service worker et ses caches, puis recharge une seule fois si la
 * page en dépendait ; la page rechargée n'est plus servie par lui et ne recharge plus.
 *
 * La valeur du script est la promesse du retrait (lue par le test, ignorée par le navigateur).
 */
(async () => {
  const container = navigator.serviceWorker;
  if (!container) {
    return;
  }
  const controlled = Boolean(container.controller);
  try {
    const registrations = await container.getRegistrations();
    const retired = await Promise.all(registrations.map((registration) => registration.unregister()));
    const names = await caches.keys();
    await Promise.all(names.filter((name) => name.startsWith('skyrocket-shell-')).map((name) => caches.delete(name)));
    if (controlled && retired.length > 0 && retired.every(Boolean)) {
      location.reload();
    }
  } catch {
    // Retrait impossible : la page reste telle quelle, sans rechargement en boucle.
  }
})();
