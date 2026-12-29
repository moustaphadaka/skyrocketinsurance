# Phase 2, incrément Q : workflows Arazzo et prompts MCP — plan d'implémentation

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Décrire les parcours de souscription au format Arazzo, les vérifier, les servir aux agents, en dériver les prompts MCP et les exécuter comme tests de bout en bout.

**Architecture:** Les documents Arazzo vivent à côté des contrats OpenAPI (`contracts/arazzo`). Un petit exécuteur Node (`tools/arazzo`) les contrôle statiquement (opérations connues, risque déclaré) et les exécute contre la pile réelle. Le cœur les sert tels quels, comme les contrats. La passerelle MCP les lit pour publier ses prompts.

**Tech Stack:** Arazzo 1.0.1, Spectral 6.17 (`spectral:arazzo`), Node 22 (`node:test`, `yaml`), Spring Boot 4.2 (cœur), Spring AI MCP 2.1 (prompts), Playwright n'est pas nécessaire.

**Spec:** `docs/PLAN-DIRECTEUR.md` §9.9 (workflows Arazzo : documentation, base des prompts MCP, guide des agents, tests de bout en bout automatisés), §9.8 (prompts MCP `souscrire_assurance_auto`, `comparer_formules`), §14 (tests de bout en bout : « workflows Arazzo exécutés automatiquement ») ; ADR-0011.

## Global Constraints

- Arazzo `1.0.1`, une seule source `core` de type `openapi` (`/openapi/all.json`) ; opérations désignées par `operationId`.
- Extensions de workflow : `x-skyrocket-actors` (rôles qui exécutent le workflow : `UNDERWRITER`, `BROKER`, `TENANT_ADMIN`), `x-agent-risk` (risque le plus élevé de ses étapes, `read`/`low`/`high`/`critical`, vérifié), `x-mcp-prompt` (facultatif : `name`, et `then` : workflows suivants faits par un utilisateur).
- Les clés d'idempotence ne figurent pas dans les documents : l'exécuteur en tire une par exécution d'étape quand l'opération déclare l'en-tête `Idempotency-Key`, et la garde pour les reprises.
- Aucun secret dans les documents ni dans les journaux ; jetons fournis par l'appelant de l'exécuteur.
- Français pour les textes (résumés, descriptions, messages des prompts).
- Maven, pas Gradle.

## Review Focus

1. Une étape dont le critère de succès échoue sans `onFailure` arrête le workflow avec l'étape, le statut HTTP et le détail RFC 9457 du cœur — jamais un succès silencieux. Test : tâche 2.
2. Une reprise (`onFailure: retry`) réutilise la même clé d'idempotence et s'arrête après `retryLimit`. Test : tâche 2.
3. Un workflow qui déclare `x-agent-risk: low` mais contient une étape `high` est signalé par le contrôle statique. Test : tâche 2.
4. Un prompt demandé sans argument obligatoire est refusé (erreur JSON-RPC « paramètres invalides ») au lieu de produire un texte avec des trous. Test : tâche 4.
5. Le nom d'un document servi par le cœur ne peut pas sortir du dossier `arazzo/` (`..`, barres) : 404. Test : tâche 3.

---

### Task 1: Documents Arazzo et règles Spectral

**Files:**
- Create: `contracts/arazzo/souscription-auto.arazzo.yaml`, `contracts/arazzo/transmission-courtier.arazzo.yaml`, `tools/spectral/.spectral-arazzo.yaml`, `tools/spectral/test/fixtures/arazzo-*.yaml`
- Modify: `tools/spectral/package.json` (`lint:arazzo`), `tools/spectral/test/run-tests.mjs`, `contracts/README.md`

**Interfaces:**
- Produces (souscription-auto) : `preparerDevisAuto` (inputs `phone`, `productCode`, `versionNumber`, `plan`, `effectiveDate`, `answers` ; outputs `partyId`, `quoteId`, `reference`, `premium`), `comparerFormules` (`quoteId`), `emettreEtDemanderAcceptation` (`quoteId`, `channel`), `accepterDevis` (`quoteId`, `code`), `demanderPaiementVirement` (`quoteId`, `bankName`, `payerName`, `externalReference` ; attend les pièces, contrôle final, demande de paiement ; output `paymentRequestId`), `validerVirement` (`paymentRequestId`, `statementReference`, acteur `TENANT_ADMIN`), `emettreContrat` (`quoteId` ; outputs `policyId`, `policyNumber`, `attestationNumber`, `plate`).
- Produces (transmission-courtier) : `transmettreDevis` (`quoteId`, `comment`, acteur `BROKER`), `prendreEnCharge` (`quoteId`, acteur `UNDERWRITER`).

- [ ] **Step 1: Write the failing rule tests.** Fixtures : un document valide ; un sans `x-skyrocket-actors` ; un `x-agent-risk: medium`. `run-tests.mjs` attend 0 alerte, puis l'alerte `skyrocket-arazzo-actors`, puis `skyrocket-arazzo-agent-risk-values`.
- [ ] **Step 2: Run** `cd tools/spectral && npm test`. Expected: FAIL (ruleset absent).
- [ ] **Step 3: Write `.spectral-arazzo.yaml`** (`extends: spectral:arazzo` ; règles `skyrocket-arazzo-actors`, `skyrocket-arazzo-agent-risk-values`, `skyrocket-arazzo-description` sur `info.description` et `workflows[*].description`) **and the two documents.** Chaque étape a une `description` en français, des `successCriteria` sur `$statusCode`, et ses sorties. `If-Match` vient de `$response.header.ETag` de l'étape précédente. `demanderPaiementVirement` attend les pièces par `getQuoteDocuments` avec `successCriteria` `$response.body#/complete == true` et `onFailure: retry` (2 s, 30 essais).
- [ ] **Step 4: Run** `npm test` et `npm run lint:arazzo`. Expected: PASS, 0 alerte.
- [ ] **Step 5: Commit** `feat(contracts): workflows Arazzo de souscription et de transmission`.

### Task 2: Exécuteur et contrôle statique `tools/arazzo`

**Files:**
- Create: `tools/arazzo/package.json` (`@skyrocket/arazzo`, dépendance `yaml`), `tools/arazzo/src/expressions.mjs`, `tools/arazzo/src/criteria.mjs`, `tools/arazzo/src/runner.mjs`, `tools/arazzo/src/check.mjs`, `tools/arazzo/bin/check.mjs`, `tools/arazzo/test/*.test.mjs`
- Modify: `.github/workflows/ci.yml` (job contrats : `npm ci && npm test && node bin/check.mjs` dans `tools/arazzo`)

**Interfaces:**
- Produces: `evaluate(expression, context)` ; `resolveValue(value, context)` (récursif, `{$…}` incrustés) ; `meets(criterion, context)` (conditions simples `==`, `!=`, `<`, `>`, `&&`) ; `runWorkflow(document, workflowId, { inputs, openapi, baseUrl, token, fetch, log })` → `{ outputs, steps }`, lève `WorkflowError { stepId, status, problem }` ; `checkDocument(document, openapi)` → `[{ workflowId, stepId?, message }]`.

- [ ] **Step 1: Write the failing tests** (serveur HTTP local) : `expressions` (`$inputs.x`, `$steps.a.outputs.b`, `$response.body#/items/0/id`, `$response.header.ETag`, `$statusCode`, chaîne avec `{$inputs.x}`) ; `criteria` ; `runner` : paramètres path/query/header, corps résolu, `Idempotency-Key` ajoutée si l'opération la déclare et gardée à la reprise, `retry` borné, échec avec le problème RFC 9457, sorties du workflow ; `check` : opération inconnue, risque au-dessus de `x-agent-risk`, workflow appelé inconnu.
- [ ] **Step 2: Run** `cd tools/arazzo && npm test`. Expected: FAIL (modules absents).
- [ ] **Step 3: Implement.** Les opérations se résolvent dans l'OpenAPI fourni (méthode, chemin, paramètres `$ref` compris). Un `$ref` de paramètre donne son nom réel. Les sorties s'évaluent après le succès.
- [ ] **Step 4: Run** `npm test` puis `node bin/check.mjs` (contrats et documents du dépôt). Expected: PASS, « 2 documents, N workflows sans alerte ».
- [ ] **Step 5: Commit** `feat(tools): exécuteur et contrôle des workflows Arazzo`.

### Task 3: Le cœur sert les workflows

**Files:**
- Modify: `backend/core-platform/pom.xml` (ressources `contracts/arazzo` → `arazzo/`), `DiscoveryController.java`, `llms.txt`, `SecurityConfig.java` (`/arazzo/**` public)
- Test: `DiscoveryControllerTest.java`

**Interfaces:**
- Produces: `GET /arazzo` → JSON `[{ name, title, workflows: [{ workflowId, summary }] }]` ; `GET /arazzo/{name}` → le document YAML (`application/yaml`), 404 si le nom n'est pas `^[a-z0-9-]+\.arazzo\.yaml$` ou absent.

- [ ] **Step 1: Write the failing tests** `sert_l_index_des_workflows`, `sert_un_document_arazzo`, `refuse_un_nom_hors_du_dossier` (`..%2F`, `x.yaml`, inconnu → 404), et l'assertion `llms.txt` contient `/arazzo/souscription-auto.arazzo.yaml`.
- [ ] **Step 2: Run** `./mvnw -B -q -pl core-platform test -Dtest=DiscoveryControllerTest`. Expected: FAIL.
- [ ] **Step 3: Implement** (lecture au démarrage, comme `llms.txt`).
- [ ] **Step 4: Run** the same. Expected: PASS.
- [ ] **Step 5: Commit** `feat(discovery): workflows Arazzo servis et annoncés`.

### Task 4: Prompts MCP dérivés des workflows

**Files:**
- Create: `backend/agent-gateway/src/main/java/com/skyrocket/gateway/prompt/WorkflowPrompts.java`
- Modify: `backend/agent-gateway/pom.xml` (ressources `contracts/arazzo`), configuration MCP (capacité prompts)
- Test: `backend/agent-gateway/src/test/java/com/skyrocket/gateway/prompt/WorkflowPromptsTest.java`

**Interfaces:**
- Consumes: `ToolSpec.operationId()` des outils (T3 de 2P).
- Produces: bean `List<SyncPromptSpecification>` : `souscrire_assurance_auto` (de `preparerDevisAuto`, suite `then`), `comparer_formules` (de `comparerFormules`).

- [ ] **Step 1: Write the failing tests** : `prompts/list` donne les deux prompts, leurs arguments (obligatoires d'après `inputs.required`) ; `prompts/get souscrire_assurance_auto` rend un message utilisateur qui cite chaque étape avec son outil (`find_customer`, `create_quote`, `price_quote`…), les valeurs données, et « À faire par un utilisateur dans l'application » pour l'émission et le paiement ; argument obligatoire manquant → erreur -32602.
- [ ] **Step 2: Run** `./mvnw -B -q -pl agent-gateway test -Dtest=WorkflowPromptsTest`. Expected: FAIL.
- [ ] **Step 3: Implement.** Un outil correspond à une étape par son `operationId` ; une étape sans outil est une action d'utilisateur.
- [ ] **Step 4: Run** the same, puis `./mvnw -B -q -pl agent-gateway verify`. Expected: PASS.
- [ ] **Step 5: Commit** `feat(gateway): prompts MCP dérivés des workflows Arazzo`.

### Task 5: Parcours `e2e:arazzo`, CI, ADR-0044, docs

**Files:**
- Create: `frontend/scripts/e2e-arazzo.mjs`, `frontend/scripts/fixtures/specimens/carte-grise-valide.png` (par `generate.py`), `docs/adr/0044-workflows-arazzo.md`
- Modify: `frontend/scripts/fixtures/specimens/generate.py`, `frontend/package.json` (`e2e:arazzo`), `frontend/scripts/e2e-mcp.mjs` (prompts), `.github/workflows/ci.yml`, READMEs, `docs/adr/README.md`, `docs/PLAN-DIRECTEUR.md` (0.30), `docs/ETAT-AVANCEMENT.md`

- [ ] **Step 1: Write the journey.** Jetons par mot de passe (`skyrocket-dev-cli`). Étapes :
  1. `agent` : `preparerDevisAuto` (Mamadou DIALLO, Tiers, plaque `RC-7310-GN`, 7 CV), puis `comparerFormules`.
  2. `agent` : `emettreEtDemanderAcceptation` (SMS) ; code lu dans la boîte de développement ; `accepterDevis`.
  3. Les trois spécimens valides sont déposés par l'API (fixture, hors workflow) ; `demanderPaiementVirement` attend les pièces validées, fait le contrôle final et déclare le virement.
  4. `adm` : `validerVirement` ; `agent` : `emettreContrat` → contrat émis, attestation valide à la plaque `RC-7310-GN`.
  5. `courtier` : `preparerDevisAuto`, `emettreEtDemanderAcceptation`, `accepterDevis`, `transmettreDevis` ; `agent` : `prendreEnCharge`.
  6. `e2e:mcp` : `prompts/list` et `prompts/get souscrire_assurance_auto`.
- [ ] **Step 2: Run it** sur la pile locale. Expected: chaque étape ✔.
- [ ] **Step 3: CI.** `npm ci` de `tools/arazzo` dans le job e2e ; `pnpm e2e:arazzo` après `e2e:mcp`.
- [ ] **Step 4: Docs.** ADR-0044 (documents, extensions, exécuteur, prompts, reports) ; README des contrats et du frontend ; `llms.txt` déjà fait (T3) ; plan directeur 0.30 ; état d'avancement (phase 2 : livrable « workflows Arazzo »).
- [ ] **Step 5: Commit** `test(e2e): workflows Arazzo exécutés ; docs: ADR-0044`.

## Closing checks

- `cd backend && ./mvnw -B -q verify` → exit 0
- Spectral (`npm test`, `npm run lint`, `npm run lint:arazzo`) et `check-generated` → OK
- `cd tools/arazzo && npm test && node bin/check.mjs` → OK
- `cd frontend && pnpm verify && pnpm budget` → exit 0
- `e2e:mcp` et `e2e:arazzo` sur la pile locale → tous ✔ ; chaîne complète en CI
- Site de documentation → se génère

## Reportés (hors de cet incrément)

- Workflows `souscription-moto` et `souscription-mrh` (questionnaires de ces produits à faire), `renouvellement` et `declaration-sinistre` (phase 3), `conception-produit` (définitions volumineuses : après l'outillage d'import).
- Prompts `souscrire_assurance_moto`, `souscrire_mrh`, `declarer_sinistre`.
- Critères `jsonpath`/`xpath` et actions `goto` de l'exécuteur ; dépôt de fichiers multipart décrit dans Arazzo.
