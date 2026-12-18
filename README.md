# SkyRocket Insurance

Plateforme IARD de bout en bout pour l'Afrique de l'Ouest (Guinée en P0, puis Sénégal et Côte d'Ivoire) :

1. **Usine à produits** : conception (Direction Technique), validation juridique (Direction Juridique) et publication (Administration globale) de produits d'assurance configurables.
2. **Souscription et gestion** : du besoin du client au devis, au contrat, à la mise en gestion et aux sinistres, pour les agents souscripteurs/délégataires, les courtiers et les gestionnaires sinistres.

SkyRocket démarre comme agent général ou délégataire adossé à un assureur porteur en Guinée, et comme éditeur SaaS pour plusieurs assureurs ; la plateforme lui permettra de devenir plus tard assureur agréé.

Frontend React en microfrontends, backend Java/Spring Boot, base PostgreSQL, APIs autoportantes et utilisables par des agents IA.

Les logiciels de gestion internes sont open source, hébergés et administrés en interne : Odoo Community pour la comptabilité SYSCOHADA, l'ERP et le CRM, Alfresco Community pour la gestion documentaire (§8.10 du plan).

**Statut : phase de planification.** Le plan directeur est en version 0.3 : les décisions de la direction du 18 décembre 2026 et leurs confirmations y sont intégrées (§17). Aucun développement ne démarre avant le GO.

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
