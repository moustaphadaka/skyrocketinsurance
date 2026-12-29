# SkyRocket Insurance

Plateforme IARD de bout en bout pour l'Afrique de l'Ouest (Guinée en P0, puis Sénégal et Côte d'Ivoire) :

1. **Usine à produits** : conception (Direction Technique), validation juridique (Direction Juridique) et publication (Administration globale) de produits d'assurance configurables.
2. **Souscription et gestion** : du besoin du client au devis, au contrat, à la mise en gestion et aux sinistres, pour les agents souscripteurs/délégataires, les courtiers et les gestionnaires sinistres.

SkyRocket démarre comme agent général ou délégataire adossé à un assureur porteur en Guinée, et comme éditeur SaaS pour plusieurs assureurs ; la plateforme lui permettra de devenir plus tard assureur agréé.

Frontend React en microfrontends, backend Java/Spring Boot, base PostgreSQL, APIs autoportantes et utilisables par des agents IA.

Les logiciels de gestion internes sont open source, hébergés et administrés en interne : Odoo Community pour la comptabilité SYSCOHADA, l'ERP et le CRM, Alfresco Community pour la gestion documentaire (§8.10 du plan).

**Statut : phase 1, incrément A.** Le plan directeur est en version 0.5. Après le squelette de la phase 0 (shell du back-office → microfrontend de l'usine à produits → API du catalogue → PostgreSQL, avec Keycloak), l'atelier du Product Studio permet de définir une version de produit et de la faire passer par le circuit de validation : Direction Technique → Direction Juridique → assureur porteur → Administration (§4.5), avec actions HAL-FORMS, `Idempotency-Key` et `ETag`/`If-Match` (ADR-0010) et journal d'audit chaîné (ADR-0024).

## Organisation du dépôt

| Dossier | Contenu |
|---|---|
| [`docs/`](docs) | [Plan directeur](docs/PLAN-DIRECTEUR.md), [décisions d'architecture](docs/adr/README.md), [règles des APIs agent-ready](docs/api-guidelines.md) |
| [`contracts/openapi/`](contracts/openapi) | Contrats OpenAPI 3.1, source de vérité des APIs (ADR-0002) |
| [`backend/`](backend) | Java 25, Spring Boot 4, Maven : `shared-kernel` et `core-platform` (monolithe modulaire, ADR-0001) |
| [`frontend/`](frontend/README.md) | React 19, Rsbuild, Module Federation 2, pnpm et Nx : shell et microfrontends (ADR-0014) |
| [`infra/docker-compose/`](infra/docker-compose/README.md) | Environnement local : PostgreSQL 18 et Keycloak |
| [`tools/`](tools) | Règles Spectral des contrats, exécuteur et contrôle des workflows Arazzo, générateur du site du plan |

## Développer

Prérequis : Java 25, Docker, Node.js 22.12 ou plus récent avec pnpm 10 (`corepack enable`).

Contrats (règles « agent-ready ») :

```bash
cd tools/spectral && npm ci && npm test
```

Workflows Arazzo (cohérence avec les contrats, exécuteur) :

```bash
cd tools/arazzo && npm ci && npm test && npm run check
```

Backend (tests unitaires, tests d'intégration sur PostgreSQL 18 avec Testcontainers, modularité, conformité au contrat) :

```bash
cd backend && ./mvnw -B verify
```

Environnement local (PostgreSQL, Keycloak, backend en profil `dev`, test de fumée) : voir [infra/docker-compose](infra/docker-compose/README.md).

Frontend (tests, types, builds, budgets de poids) : voir [frontend](frontend/README.md).

```bash
cd frontend && pnpm install && pnpm verify
```

## Intégration continue

Le workflow [`.github/workflows/ci.yml`](.github/workflows/ci.yml) rejoue ces contrôles à chaque pull request et sur `main` : contrats (Spectral), backend (`./mvnw -B verify`, Java 25 Temurin), frontend (tests, types, builds, types d'API à jour, budgets de poids et reprise après la panne d'un microfrontend dans Chromium), puis les parcours de bout en bout sur la pile locale (Docker Compose, backend en profil `dev`, test de fumée, puis `pnpm e2e:organization`, `pnpm e2e:circuit`, `pnpm e2e:referentials` et `pnpm e2e:subscription`).

## Lire le plan directeur

- **En ligne** : [moustaphadaka.github.io/skyrocketinsurance](https://moustaphadaka.github.io/skyrocketinsurance/) — sommaire navigable, diagrammes, thème sombre, impression et export PDF.
- **Dans le dépôt** : [docs/PLAN-DIRECTEUR.md](docs/PLAN-DIRECTEUR.md).

## Publication du site

Le workflow [`.github/workflows/pages.yml`](.github/workflows/pages.yml) régénère et publie le site sur GitHub Pages à chaque modification de `docs/`. Le générateur se trouve dans [`tools/docs-site`](tools/docs-site). Le build échoue si un lien interne ou un renvoi « §N » du plan ne correspond à aucune section.

Pour générer le site en local (Node.js 22 ou plus récent) :

```bash
cd tools/docs-site
npm ci
npm run build   # écrit le site dans _site/ à la racine du dépôt
```

Le site utilise des modules JavaScript : pour le consulter en local, servez le dossier `_site/` avec un serveur HTTP (par exemple `python3 -m http.server -d _site`) plutôt que d'ouvrir le fichier directement.
