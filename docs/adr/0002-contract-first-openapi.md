# ADR-0002 — Contract-first OpenAPI 3.1, règles Spectral et extensions `x-agent-*`

- **Statut** : acceptée
- **Date** : 2026-12-19
- **Décideurs** : Direction Technique, architecte
- **Plan directeur** : §8.4, §9 (APIs agent-ready), §9.12

## Contexte

Les APIs servent à la fois le back-office, l'espace client, les partenaires et des agents IA. Un agent n'a pas
de contexte implicite : il ne dispose que du contrat. Le contrat doit donc être la source de vérité, lisible
sans connaître le code, et l'implémentation ne doit jamais s'en écarter silencieusement.

## Décision

- Les contrats **OpenAPI 3.1** sont écrits avant le code dans `contracts/openapi/`, un fichier par module
  (`platform.yaml`, `catalog.yaml` au départ), relus en revue de code.
- Les règles « agent-ready » de [docs/api-guidelines.md](../api-guidelines.md) sont vérifiées par **Spectral**
  (`tools/spectral`) : `operationId` verbe + nom, descriptions d'au moins 80 caractères, exemples, `x-agent-risk`
  obligatoire, erreurs en `application/problem+json`, pagination par curseur, `Idempotency-Key` sur les `POST`.
  Chaque règle a son test (contrat valide / contrat fautif) ; l'intégration continue échoue au premier
  avertissement.
- L'implémentation est contrôlée contre le contrat par `ContractConformanceTest` : chaque opération du contrat a
  un gestionnaire Spring dont la méthode porte le nom de l'`operationId`, et chaque point d'accès public figure
  dans un contrat. Les routes servies par un filtre (RFC 9728) sont déclarées comme telles et vérifiées par un
  appel.
- Les contrats sont **servis tels quels** (`/openapi/{module}.json`, `/openapi/all.json`) et annoncés par
  `/.well-known/api-catalog` et `/llms.txt`.
- Le frontend consomme des **types générés** depuis les contrats (`@skyrocket/api-client`, openapi-typescript) ;
  l'intégration continue échoue si les types versionnés ne correspondent plus aux contrats (`check-generated`).

## Conséquences

- Un changement d'API commence par une modification du contrat, visible en revue avant tout code.
- Le contrôle par les mappings Spring est déterministe et sans dépendance ; il ne vérifie pas encore les schémas
  des corps de réponse au-delà des tests d'API. springdoc (spécification effective) et oasdiff (détection des
  ruptures entre versions) arriveront avec les premières évolutions de contrats publiés.
- Orval (hooks TanStack générés) remplacera openapi-typescript quand les écrans auront assez d'opérations pour
  en tirer profit.

## Options écartées

| Option | Raison |
|---|---|
| Code-first (contrat généré par springdoc) | Le contrat suivrait le code au lieu de le guider ; descriptions pour agents négligées |
| Génération des interfaces serveur dès l'amorce | Peu d'opérations ; le test de conformité suffit pour l'instant |

## Références

- `contracts/openapi/`, `tools/spectral/.spectral.yaml`, `tools/spectral/test/`
- `backend/core-platform/src/test/java/com/skyrocket/core/ContractConformanceTest.java`
- `frontend/packages/api-client/scripts/generate.mjs`
