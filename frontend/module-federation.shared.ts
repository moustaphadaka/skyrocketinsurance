/**
 * Dépendances partagées entre le shell et les microfrontends (Module Federation 2) : une seule instance
 * de React (obligatoire pour les hooks) et d'i18next. Les routeurs ne sont pas partagés : le shell route
 * par l'adresse, chaque microfrontend embarque son routeur, élagué à ce qu'il utilise. Les versions
 * requises viennent des package.json.
 */
export const shared = {
  react: { singleton: true },
  'react-dom': { singleton: true },
  i18next: { singleton: true },
};

/**
 * Les entrées des distants ne sont téléchargées qu'à l'ouverture d'un module : le démarrage du shell ne
 * dépend ni de leur disponibilité ni de leur poids.
 */
export const shareStrategy = 'loaded-first' as const;
