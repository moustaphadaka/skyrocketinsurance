# Frontend du back-office

Shell et microfrontends React 19 du back-office (§8.5 du plan directeur, ADR-0014), dans un espace de travail
pnpm piloté par Nx.

| Dossier | Contenu |
|---|---|
| `apps/shell` | Hôte Module Federation (port 3000) : connexion OIDC, navigation selon le rôle, langue, thème, chargement des microfrontends |
| `apps/mfe-product-studio` | Usine à produits (port 3001) : expose `./App` ; catalogue publié (`/produits/catalogue`) et atelier (`/produits/atelier`) : création de produit, éditeurs de la définition et du modèle tarifaire (variables, tables de décision, étapes dont le tarif minimum RC du pack, l'ajustement en pourcentage et le court terme, durée et options de fractionnement, jeux de tests avec prime TTC facultative), bilan des tests, simulateur avec trace (coefficients compris), quittance du pack juridictionnel (coût de police, taxes, arrondi, total TTC) et échéancier, pack en vigueur dans l'onglet Tarification, export et import Excel de chaque table de décision, onglet Comparaison (non-régression entre deux versions, cas par cas), contrôles, circuit de visas en HAL-FORMS, historique |
| `apps/mfe-admin` | Administration (port 3002, rôles `TENANT_ADMIN` et `PLATFORM_ADMIN`) : expose `./App` ; référentiels communs (`/administration/referentiels`) : listes, éléments d'une juridiction avec recherche et navigation dans la hiérarchie, statut « à valider », export Excel et, pour `PLATFORM_ADMIN` seulement, import d'un classeur qui remplace la liste |
| `packages/api-client` | Types générés depuis `contracts/openapi`, client `fetch`, erreurs RFC 9457, exécution des gabarits HAL-FORMS (`If-Match`, `Idempotency-Key`) ; fixtures de test sous `@skyrocket/api-client/testing` |
| `packages/auth` | Session OIDC (oidc-client-ts, code + PKCE), rôles métier |
| `packages/design-system` | Variables CSS, thème par locataire, composants (`Button`, `MoneyText`, `StatusBadge`…) |
| `packages/i18n` | Français et anglais, formats des montants et des dates, adaptateur React (`@skyrocket/i18n/react`) |
| `packages/mfe-runtime` | Contrat des props d'un microfrontend et limite d'erreur `RemoteBoundary` |

Les paquets internes sont consommés en source (pas de build séparé). Un microfrontend n'importe jamais un autre
microfrontend : il reçoit du shell `apiBaseUrl`, `locale`, `getAccessToken`, `basePath` et les rôles de
l'utilisateur (`roles`, pour adapter l'interface ; l'API vérifie elle-même chaque droit).

## Prérequis

Node.js 22.12 ou plus récent et pnpm 10 (`corepack enable` suffit : la version est fixée par `packageManager`).

```bash
pnpm install
```

## Développer

Backend et Keycloak locaux : voir [infra/docker-compose](../infra/docker-compose/README.md) (utilisateurs `dt`,
`dj`, `porteur` et `adm` pour l'usine à produits, `plateforme` pour l'administration des référentiels, mot de
passe `skyrocket`).

```bash
pnpm --filter @skyrocket/mfe-product-studio dev
```

```bash
pnpm --filter @skyrocket/mfe-admin dev
```

```bash
pnpm --filter @skyrocket/shell dev
```

Puis ouvrir http://localhost:3000. Un microfrontend peut aussi s'ouvrir seul, sur http://localhost:3001 ou
http://localhost:3002 (sans session : les appels protégés de l'API répondent 401).

Variables de build (préfixe `PUBLIC_`) : `PUBLIC_API_BASE_URL` (défaut `http://localhost:8080`),
`PUBLIC_OIDC_AUTHORITY` (défaut `http://localhost:8180/realms/skyrocket`), `PUBLIC_OIDC_CLIENT_ID`,
`PUBLIC_APP_URL`, `PUBLIC_PRODUCT_STUDIO_URL` et `PUBLIC_ADMIN_URL` (adresses des distants, défauts
`http://localhost:3001` et `http://localhost:3002`) et, pour un distant, `PUBLIC_SHELL_URL` (seule origine autorisée par son serveur de développement).

## Vérifier

```bash
pnpm verify
```

Tests (Vitest, Testing Library, MSW), vérification des types (TypeScript strict) et builds de production.

```bash
pnpm --filter @skyrocket/api-client generate
```

Régénère les types après une modification des contrats ; `check-generated` (lancé en intégration continue)
échoue s'ils ne sont plus à jour.

Contrôles dans Chromium sur les builds de production (après `pnpm build`, Chromium installé par
`pnpm exec playwright install chromium`) :

```bash
pnpm budget
```

Budgets de poids : JavaScript chargé à l'ouverture du shell ≤ 150 Ko gzip, à l'ouverture de chaque microfrontend
(usine à produits, puis administration) ≤ 250 Ko.

```bash
pnpm check:recovery
```

Panne d'un microfrontend : « Module indisponible » sans perdre la navigation, puis « Réessayer » remonte le module
une fois le distant revenu.

```bash
pnpm e2e:circuit
```

Circuit produit de bout en bout sur la pile locale réelle (PostgreSQL et Keycloak de `infra/docker-compose`,
backend en profil `dev` sur le port 8080, builds de production) : `dt` crée un produit `E2E-<horodatage>`, saisit
une définition (RC de catégorie fiscale `AUTO_RC`) puis un modèle tarifaire (variable `puissanceFiscale`, table
`RC_BASE`, étape de la garantie RC terminée par le tarif minimum RC du pack, deux jeux de tests dont l'un attend la
prime TTC) qui passent les neuf contrôles, vérifie « 2 tests sur 2 réussis », le simulateur (150 000 FG pour
10 CV) et la quittance du pack GN 2026.1 de développement (174 300 FG TTC), exporte la table `RC_BASE` en Excel et
la réimporte telle quelle, ajoute le fractionnement (annuel, ou semestriel majoré de 5 %) et vérifie qu'en
semestriel l'échéancier compte deux échéances dont la somme est la prime TTC, puis soumet ; `dj` donne le visa juridique ; `porteur` le visa de l'assureur porteur ;
`adm` publie. Le catalogue doit afficher le produit et l'historique chaque étape ; enfin `dt` crée la version
suivante, dont la comparaison avec la version publiée montre deux cas inchangés. Le script
sert lui-même le shell (port 3000) et l'usine à produits (port 3001), sauf si `E2E_SHELL_URL` désigne un shell
déjà servi ; une ligne ✔ ou ✘ par étape, code de sortie non nul en cas d'échec.

```bash
pnpm e2e:referentials
```

Référentiels communs sur la même pile : `plateforme` ouvre Administration → Référentiels, consulte le découpage
administratif de la Guinée (46 éléments, à valider), descend dans Conakry (5 communes), exporte la liste en Excel
et la réimporte telle quelle ; `adm` consulte et exporte la liste sans pouvoir l'importer. Le script sert
lui-même le shell (port 3000) et l'administration (port 3002), sauf si `E2E_SHELL_URL` désigne un shell déjà
servi.

```bash
pnpm e2e:organization
```

Organisation et délégations sur la même pile, remise à zéro, avec le vrai Keycloak : `adm` arrive sur
Administration → Organisation (7 organisations pour SkyRocket Guinée), crée l'agence `AG-MATOTO` sous le siège,
puis l'utilisateur `agent.matoto` (souscripteur, mot de passe temporaire montré une fois) ; il lui propose une
délégation (Auto Particulier Guinée, 400 000 000, remise 20 %, renvoi 1, émission) sans pouvoir l'approuver ;
`adm2` l'approuve, puis vérifie qu'une remise de 18 % est refusée (la convention la borne à 15 %) et qu'une
émission de 350 000 000 est autorisée (limite 400 000 000, délégation de l'utilisateur). Le script sert lui-même
le shell et l'administration, sauf si `E2E_SHELL_URL` désigne un shell déjà servi.
