# ADR-0014 — Microfrontends avec Module Federation 2 et design system partagé

- **Statut** : acceptée
- **Date** : 2026-12-19
- **Décideurs** : Direction Technique, architecte, équipes frontend
- **Plan directeur** : §8.5, §14

## Contexte

Le back-office réunit des métiers différents (usine à produits, souscription, contrats, sinistres,
administration…) portés par plusieurs équipes (§15). Chaque partie doit pouvoir être livrée seule, et la panne
d'une partie ne doit pas empêcher les autres de travailler. Les agents terrain utilisent des réseaux lents :
le plan fixe des budgets de poids (shell ≤ 150 Ko compressés au chargement initial, ≤ 250 Ko par
microfrontend).

## Décision

- **Rsbuild (Rspack) et Module Federation 2** : le `shell` est l'hôte ; chaque microfrontend est un distant qui
  expose `./App` et publie un manifeste `mf-manifest.json`. L'adresse des distants est une variable de build
  (`PUBLIC_PRODUCT_STUDIO_URL`), puis un manifeste par environnement.
- **Contrat entre le shell et un distant** : le distant reçoit des props (`apiBaseUrl`, `locale`,
  `getAccessToken`, `basePath`) définies dans `@skyrocket/mfe-runtime` ; aucun import direct entre
  microfrontends, aucun état partagé implicite. Communication par l'URL, par les props, par les événements du
  shell ou par le backend.
- **Routage** : le shell ne route qu'entre microfrontends (chemin de premier niveau, `/produits/…`) avec un
  routeur minimal sur l'historique du navigateur ; chaque distant possède son **React Router** monté sous son
  `basePath`. Le shell prévient les distants d'une navigation par un événement `popstate`. Cela précise la ligne
  « Routage » du §8.5 : React Router dans le shell aurait été partagé en singleton sans élagage et faisait
  dépasser le budget du shell (248 Ko mesurés).
- **Dépendances partagées** en singleton : `react`, `react-dom`, `i18next`, avec la stratégie `loaded-first`
  (le shell ne précharge pas les distants au démarrage). Les paquets internes (`design-system`, `api-client`,
  `auth`, `i18n`, `mfe-runtime`) sont consommés en source et compilés dans chaque application.
- **Isolation des pannes** : chaque distant est monté dans une `RemoteBoundary` ; en cas d'échec, le shell
  affiche « Module indisponible » et garde sa navigation. Les distants sont chargés par `loadRemote` du runtime
  Module Federation, qui refait la requête à chaque essai : « Réessayer » remonte le module une fois le distant
  revenu, sans recharger la page (un `import()` statique du distant garde l'échec en cache).
- **Design system** : variables CSS (thème par locataire, ADR-0020) et composants React accessibles
  (`Button`, `MoneyText`, `StatusBadge`…) ; Radix UI et Tailwind CSS arriveront avec les composants complexes,
  les variables CSS servant de thème.
- **Contrôles automatiques** dans l'intégration continue, dans Chromium sur les builds de production :
  `check-bundle-budget.mjs` additionne le JavaScript réellement chargé (gzip) à l'ouverture du shell puis d'un
  microfrontend ; `check-remote-recovery.mjs` coupe le distant, vérifie « Module indisponible », le rétablit et
  vérifie que « Réessayer » monte le module.

## Conséquences

- Les équipes livrent leurs microfrontends séparément ; une panne reste locale.
- Chaque nouvelle dépendance partagée ou bibliothèque lourde se voit dans les budgets dès la revue.
- Le routeur du shell est volontairement limité (chemins, liens, retour arrière) ; s'il doit grandir (routes
  imbriquées, chargement de données), on réévaluera React Router dans le shell à l'aune du budget.
- Les serveurs de développement des distants n'autorisent que l'origine du shell (CORS).

## Options écartées

| Option | Raison |
|---|---|
| Application unique (SPA monolithique) | Livraisons couplées entre équipes ; une erreur peut tout bloquer |
| iframes | Expérience dégradée (navigation, thème, accessibilité), communication laborieuse |
| Module Federation 1 / Webpack | Pas de manifeste ni de runtime de chargement dynamique ; builds plus lents |
| React Router partagé dans le shell | Budget du shell dépassé |

## Références

- `frontend/apps/shell/`, `frontend/apps/mfe-product-studio/`, `frontend/module-federation.shared.ts`
- `frontend/packages/mfe-runtime/`, `frontend/packages/design-system/`
- `frontend/scripts/check-bundle-budget.mjs`, `frontend/scripts/check-remote-recovery.mjs`
- Module Federation 2 : https://module-federation.io/
