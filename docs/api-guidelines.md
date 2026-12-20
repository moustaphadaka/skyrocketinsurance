# Règles des APIs agent-ready

Ces règles déclinent le §9 du [plan directeur](PLAN-DIRECTEUR.md). Elles s'appliquent à toutes les APIs : il n'existe pas d'API « spéciale IA » moins contrôlée. Les règles marquées **[Spectral]** sont vérifiées automatiquement par [`tools/spectral`](../tools/spectral) et bloquent l'intégration continue.

## 1. Contract-first

- Les contrats OpenAPI 3.1 de [`contracts/openapi`](../contracts/openapi) sont la source de vérité, relus en revue de code et versionnés : un fichier par module.
- L'implémentation est vérifiée contre eux en intégration continue : chaque opération du contrat a un gestionnaire, et chaque point d'accès public figure dans un contrat (`ContractConformanceTest`).
- Les contrats sont servis tels quels par la plateforme : `/openapi/{module}.json` et `/openapi/all.json` (contrat agrégé). Un composant partagé (par exemple `Problem`) doit être identique dans tous les contrats qui le déclarent, sinon l'agrégation échoue au démarrage.

## 2. Descriptions écrites pour être comprises sans contexte

- **[Spectral]** `operationId` en camelCase, verbe d'action connu suivi d'un nom (`listCatalogProducts`, `priceQuote`). Les verbes admis sont listés dans `.spectral.yaml`.
- **[Spectral]** Description d'au moins 80 caractères : objectif, quand l'utiliser, préconditions, effets de bord, erreurs fréquentes.
- **[Spectral]** Chaque réponse de succès porte un exemple réaliste (montants en GNF, plaques guinéennes, codes produits réels).
- Les valeurs d'énumération sont décrites une à une ; les termes métier renvoient au glossaire (`GET /api/v1/glossary`).

## 3. Métadonnées d'agentivité

| Extension | Obligatoire | Contenu |
|---|---|---|
| `x-agent-risk` | **[Spectral]** oui | `read`, `low`, `high` ou `critical` (§9.3) |
| `x-agent-requires-approval` | si l'action exige l'approbation d'un humain habilité | booléen |
| `x-side-effects` | si l'opération a des effets visibles | liste : envoie un SMS, crée une obligation financière, émet un document… |
| `x-idempotent` | recommandé | `true` si l'opération peut être rejouée sans effet supplémentaire |
| `x-required-scopes` | recommandé | portées OAuth nécessaires |
| `x-agent-hints` | facultatif | conseils d'usage (« appeler `price` après toute modification du risque ») |

## 4. Conventions

- Version majeure dans le chemin : `/api/v1`.
- Ressources au pluriel ; actions métier en sous-ressources (`POST /quotes/{id}/transfer`).
- Propriétés en camelCase ; énumérations en `UPPER_SNAKE_CASE`.
- Dates ISO 8601 en UTC ; devises ISO 4217 ; pays ISO 3166-1 alpha-2 ; téléphones E.164.
- **Montants en chaîne décimale avec leur devise** : `{ "amount": "1685000", "currency": "GNF" }`. Le GNF et le XOF n'ont pas de décimale.
- **[Spectral]** Listes paginées par curseur : paramètres `cursor` et `limit`, réponse `{ "items": [...], "nextCursor": "…" | null, "_links": { "self", "next" } }`. Une opération de liste a un `operationId` qui commence par `list`.
- Libellés rendus dans la langue demandée par `Accept-Language` (français par défaut, anglais), avec l'en-tête `Content-Language`.
- Liens hypermédia `_links` (HAL) ; actions possibles dans l'état courant en `_templates` (HAL-FORMS) dès que la ressource a un cycle de vie.

## 5. Erreurs actionnables (RFC 9457)

- **[Spectral]** Toute réponse 4xx ou 5xx est servie en `application/problem+json`.
- Champs : `type` (`https://api.skyrocket.example/problems/{code-en-minuscules-à-tirets}`), `title`, `status`, `detail`, `instance`, `code` (stable), `retryable`, `errors[{ pointer, code, message }]`, `remediation[{ action, description, method?, href? }]`, `traceId`.
- Codes stables en service : `VALIDATION_FAILED`, `AUTHENTICATION_REQUIRED`, `ACCESS_DENIED`, `TENANT_CONTEXT_MISSING`, `RESOURCE_NOT_FOUND`, `INTERNAL_ERROR` ; fiabilité : `PRECONDITION_REQUIRED` (428), `PRECONDITION_FAILED` (412), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_KEY_IN_USE` (409, à retenter) ; atelier de l'usine à produits : `RESOURCE_ALREADY_EXISTS`, `OPEN_VERSION_EXISTS`, `INVALID_STATE_TRANSITION` (409), `PRODUCT_CHECKS_FAILED` (422), `SEPARATION_OF_DUTIES` (403), `APPROVAL_FINGERPRINT_MISMATCH` (409) ; tarification : `PRICING_FAILED` (422 : modèle qui ne compile pas, ou calcul impossible avec le pointeur de l'étape). ; référentiels : `RESOURCE_IN_USE` (409 : élément retiré encore parent d'éléments d'une autre liste). Les codes du §9.5 (`QUOTE_EXPIRED`, `DELEGATION_LIMIT_EXCEEDED`, `APPROVAL_REQUIRED`…) s'ajoutent avec les modules qui les produisent. Un code publié ne change jamais de sens.

## 6. Fiabilité des appels

- **[Spectral]** En-tête `Idempotency-Key` déclaré sur tout `POST` non idempotent (sinon `x-idempotent: true`). Même clé et même contenu : même réponse ; même clé et contenu différent : `IDEMPOTENCY_KEY_REUSED`. Conservation 72 heures.
- `ETag` et `If-Match` sur toutes les modifications (412 en cas de conflit).
- Opérations longues : `202` avec `Location: /api/v1/operations/{id}`.
- Simulation sans effet : `dryRun=true`, `POST …/simulate`.
- Limitation de débit : `429` avec `Retry-After`.

## 7. Découverte

| Ressource | Rôle |
|---|---|
| `/.well-known/api-catalog` | Catalogue des APIs (RFC 9727) |
| `/.well-known/oauth-protected-resource` | Où obtenir un jeton (RFC 9728) |
| `/llms.txt` | Présentation en Markdown pour les modèles |
| `/openapi/{module}.json`, `/openapi/all.json` | Contrats OpenAPI 3.1 (modules `platform`, `catalog`, `audit`, `product-studio`) |
| `/api/v1/audit/verification` | Intégrité du journal d'audit chaîné du locataire (rôle `TENANT_ADMIN`) |
| `/api/v1/product-studio/…` | Atelier de l'usine à produits : versions, définitions, contrôles, actions possibles (`_templates` HAL-FORMS et `allowed-actions`), historique |
| `/api/v1/glossary` | Glossaire français-anglais |

## 8. Vérifier un contrat

```bash
cd tools/spectral
npm ci
npm run lint   # contrats du dépôt
npm test       # règles + contrats
```
