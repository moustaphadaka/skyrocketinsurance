# Contrats d'interface

Source de vérité des interfaces de la plateforme (§9.3 et §14 du plan directeur).

| Dossier | Contenu |
|---|---|
| `openapi/` | Un contrat OpenAPI 3.1 par module : `platform.yaml` (découverte, glossaire), `catalog.yaml` (catalogue publié) |
| `asyncapi/` | Événements (à venir avec les premiers événements publiés) |
| `arazzo/` | Workflows Arazzo 1.0 (§9.9, ADR-0044) : `souscription-auto.arazzo.yaml`, `transmission-courtier.arazzo.yaml`, `gestion-contrat.arazzo.yaml` (suspension, remise en vigueur, résiliation, annulation, duplicata, avenant tarifé ; ADR-0006, ADR-0046), `quittancement.arazzo.yaml` (encaissement d'une échéance, remboursement de l'assuré ; ADR-0045), `renouvellement.arazzo.yaml` (proposition du terme suivant, non-renouvellement ; ADR-0047) |
| `schemas/` | JSON Schemas des objets de risque et des pièces (à venir avec l'usine à produits) |

Règles : [docs/api-guidelines.md](../docs/api-guidelines.md). Contrôle : `cd tools/spectral && npm test`.

Chaque workflow Arazzo désigne ses opérations par `operationId` (source `core`, `/openapi/all.json`) et porte trois
extensions : `x-skyrocket-actors` (rôles qui l'exécutent : `UNDERWRITER`, `BROKER`, `TENANT_ADMIN`), `x-agent-risk`
(risque le plus élevé de ses étapes : `read`, `low`, `high` ou `critical`) et, au besoin, `x-mcp-prompt` (`name` du
prompt MCP qui en dérive, `then` : workflows suivants, faits par un utilisateur). Les clés d'idempotence n'y figurent
pas : l'exécuteur en tire une par étape. Contrôles : `npm test` et `npm run lint:arazzo` dans `tools/spectral`
(règles Spectral), `npm test` et `npm run check` dans `tools/arazzo` (chaque opération existe dans les contrats, ses
paramètres obligatoires sont fournis, le risque déclaré couvre celui des étapes). Le cœur sert ces documents sur
`GET /arazzo` (catalogue) et `GET /arazzo/{name}` ; la passerelle MCP en dérive ses prompts ; `pnpm e2e:arazzo` les
exécute de bout en bout (ADR-0044).

Le backend copie ces fichiers dans son classpath au build et les sert sur `/openapi/{module}.json` ; un test vérifie que chaque opération décrite est implémentée et que chaque point d'accès public est décrit.
