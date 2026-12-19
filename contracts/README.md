# Contrats d'interface

Source de vérité des interfaces de la plateforme (§9.3 et §14 du plan directeur).

| Dossier | Contenu |
|---|---|
| `openapi/` | Un contrat OpenAPI 3.1 par module : `platform.yaml` (découverte, glossaire), `catalog.yaml` (catalogue publié) |
| `asyncapi/` | Événements (à venir avec les premiers événements publiés) |
| `arazzo/` | Workflows multi-étapes (à venir avec la souscription) |
| `schemas/` | JSON Schemas des objets de risque et des pièces (à venir avec l'usine à produits) |

Règles : [docs/api-guidelines.md](../docs/api-guidelines.md). Contrôle : `cd tools/spectral && npm test`.

Le backend copie ces fichiers dans son classpath au build et les sert sur `/openapi/{module}.json` ; un test vérifie que chaque opération décrite est implémentée et que chaque point d'accès public est décrit.
