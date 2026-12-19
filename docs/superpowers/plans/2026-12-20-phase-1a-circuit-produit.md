# Phase 1, incrément A — Définition d'une version de produit et circuit de validation : plan d'implémentation

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** permettre à la Direction Technique de définir une version de produit (formules, garanties, plafonds, franchises, libellés bilingues), de la faire contrôler automatiquement puis viser par la Direction Juridique et l'assureur porteur, et à l'Administration de la publier, la suspendre ou la retirer — par API agent-ready et par les écrans du Product Studio, chaque étape étant tracée dans un journal d'audit chaîné.

**Architecture:** le module `product` de `core-platform` gagne un sous-paquet interne `studio` : modèle de définition (JSON validé), contrôles automatiques, politique de cycle de vie (machine à états, rôles, séparation des tâches) qui produit à la fois les refus motivés et les actions HAL-FORMS `_templates`. Un nouveau module `audit` tient un journal append-only chaîné par empreintes SHA-256, par locataire. Le socle web ajoute ETag/If-Match, l'idempotence des `POST` (`Idempotency-Key`) et des messages d'erreur bilingues. Le microfrontend `mfe-product-studio` ajoute l'atelier : liste des versions, création, éditeur de définition, contrôles, actions pilotées par `_templates`, historique.

**Tech Stack:** inchangée depuis la phase 0 — Java 25, Maven (wrapper), Spring Boot 4.2.1, Spring Modulith 2.2.0, JdbcClient, Flyway, PostgreSQL 18, Testcontainers ; React 19, TanStack Query 5, React Router 8 (dans le distant), Vitest, MSW ; Keycloak 26.8 ; Playwright (Chromium).

**Spec:** `docs/PLAN-DIRECTEUR.md` — §3.4 (matrice des droits), §3.6 (séparation des tâches), §4.1, §4.2 (méta-modèle), §4.4 (cycle de vie), §4.5 (contrôles), §4.8 (écrans), §9.3 à §9.6, §9.11 (ressources de l'usine à produits), §15.2 (phase 1) ; ADR-0007, ADR-0009, ADR-0014, ADR-0021.

## Global Constraints

- Toutes les contraintes du plan de la phase 0 (`docs/superpowers/plans/2026-12-19-phase-0-squelette.md`, section Global Constraints) restent valables : Maven, RLS, `/api/v1`, camelCase, `UPPER_SNAKE_CASE`, montants en chaîne décimale avec devise, pagination par curseur, RFC 9457, contrats d'abord, budgets frontend.
- Acteurs du circuit : DT = `PRODUCT_DESIGNER`, DJ = `LEGAL_REVIEWER`, AP (assureur porteur) = `RISK_CARRIER`, ADM = `TENANT_ADMIN`. Lecture de l'atelier : ces quatre rôles seulement.
- Matrice (§3.4) : créer ou modifier un brouillon, soumettre : DT et ADM ; viser, rejeter ou demander des corrections juridiques : DJ ; viser ou demander des corrections pour l'assureur porteur : AP ; publier, suspendre, réactiver, retirer : ADM.
- Séparation des tâches (§3.6 n°1) : un concepteur ne vise pas son propre produit (le visa juridique et le visa du porteur sont refusés à l'auteur et au soumissionnaire de la version) ; un juriste ne publie pas (la publication est refusée à l'auteur du visa juridique et à celui du visa du porteur).
- Statuts (§4.4, déjà en base) : `DRAFT`, `TECH_REVIEW`, `SUBMITTED`, `CHANGES_REQUESTED`, `LEGALLY_APPROVED`, `REJECTED`, `CARRIER_APPROVED`, `SCHEDULED`, `PUBLISHED`, `SUSPENDED`, `RETIRED`, `ARCHIVED`. Cet incrément n'emploie ni `TECH_REVIEW`, ni `SCHEDULED`, ni `ARCHIVED`.
- Versions `MAJEUR.MINEUR` ; une version publiée n'est jamais modifiée ; une seule version ouverte (`DRAFT`, `SUBMITTED`, `CHANGES_REQUESTED`, `LEGALLY_APPROVED`, `CARRIER_APPROVED`) par produit.
- Les visas sont rattachés à l'empreinte exacte de la version : SHA-256 hexadécimal du JSON canonique (clés triées) de `{code, number, definition}`. Publier exige que l'empreinte courante égale celle du visa juridique (et du visa du porteur si le produit est porté par un tiers).
- Niveaux `x-agent-risk` (§9.3) : lectures `read` ; créer un produit, une version, modifier un brouillon `low` ; demander des corrections, rejeter, suspendre, réactiver `high` ; soumettre, viser, publier, retirer `critical`. `publishProductVersion` porte `x-agent-requires-approval: true` et sa description dit qu'elle est interdite aux agents IA au P0.
- Fiabilité (§9.6) : `ETag` sur chaque version (`"<n>"`, n = colonne `version`) ; `If-Match` obligatoire sur `PUT …/definition` et sur chaque transition (absent : 428 `PRECONDITION_REQUIRED` ; périmé : 412 `PRECONDITION_FAILED`). `Idempotency-Key` obligatoire sur tout `POST /api/v1/**` : même clé et même requête → même réponse rejouée ; même clé, requête différente → 422 `IDEMPOTENCY_KEY_REUSED` ; conservation 72 heures ; réponses 5xx non conservées.
- Erreurs et messages bilingues : `detail`, `errors[].message` et `remediation[].description` rendus dans la langue d'`Accept-Language` (français par défaut, ADR-0021).
- Montants des plafonds et franchises : devise du produit (GNF au P0), sans décimale en GNF et XOF ; pourcentages dans ]0, 100].
- Journal d'audit : append-only (le rôle applicatif n'a ni `UPDATE` ni `DELETE` sur les entrées), chaîné par locataire, vérifiable.

## Review Focus

1. Double clic ou nouvel essai sur une transition (même `Idempotency-Key` rejouée, ou deux requêtes concurrentes avec le même `If-Match`) : une seule transition et une seule entrée d'audit ; la seconde reçoit la réponse rejouée ou 412 (tests dans la tâche 6).
2. Deux concepteurs modifient le même brouillon : le second `PUT` reçoit 412 avec une piste « relire la version », et l'écran propose de recharger sans perdre la saisie de vue (tests dans les tâches 5 et 8).
3. Définition malformée (type faux, énumération inconnue, champ inconnu, montant décimal en GNF, liste démesurée) : 400 `VALIDATION_FAILED` avec pointeur JSON, jamais 500 (test dans la tâche 5).
4. Ajouts concurrents au journal d'audit et altération directe d'une entrée en base : chaîne contiguë sous concurrence, altération détectée à la bonne position (tests dans la tâche 2).
5. Utilisateur anglophone : contrôles, refus motivés et problèmes rendus en anglais (tests dans les tâches 1, 4 et 6).

---

### Task 1: Socle — messages bilingues, nouveaux codes d'erreur, ETag et idempotence

**Files:**
- Create: `backend/shared-kernel/src/main/java/com/skyrocket/kernel/error/LocalizedMessage.java`
- Modify: `backend/shared-kernel/src/main/java/com/skyrocket/kernel/error/{ErrorCode,BusinessException,FieldViolation,Remediation}.java` et leurs appelants (`CursorPage`, `ProblemDetailsAdvice`, `ProblemFactory`, `ProblemBody`, contrôleurs existants)
- Create: `backend/core-platform/src/main/java/com/skyrocket/core/common/web/EntityTags.java`, `.../common/web/idempotency/{IdempotencyFilter,IdempotencyStore,StoredResponse}.java`, `.../common/security/Actor.java`
- Create: `backend/core-platform/src/main/resources/db/migration/common/V2026_12_20_0900__idempotence.sql`
- Modify: `SecurityConfig` (filtre d'idempotence après `TenantResolutionFilter`)
- Test: `ErrorCodeTest`, `ProblemDetailsAdviceTest`, `.../common/web/EntityTagsTest.java`, `.../common/web/idempotency/IdempotencyTest.java` (contrôleur de test déclaré dans une `@TestConfiguration` importée par ce seul test, pour ne pas publier de route hors contrat)

**Interfaces:**
- Produces: `record LocalizedMessage(String fr, String en)` avec `String in(String language)` et `static LocalizedMessage of(String fr, String en)` ; `FieldViolation(String pointer, String code, LocalizedMessage message)` ; `Remediation(String action, LocalizedMessage description, String method, String href)` ; `BusinessException(ErrorCode, LocalizedMessage detail, List<FieldViolation>, List<Remediation>)` (et la surcharge sans listes).
- Produces: `ErrorCode` + `PRECONDITION_FAILED(412)`, `PRECONDITION_REQUIRED(428)`, `IDEMPOTENCY_KEY_REUSED(422)`, `IDEMPOTENCY_KEY_IN_USE(409, retryable)`, `RESOURCE_ALREADY_EXISTS(409)`, `INVALID_STATE_TRANSITION(409)`, `OPEN_VERSION_EXISTS(409)`, `PRODUCT_CHECKS_FAILED(422)`, `SEPARATION_OF_DUTIES(403)`, `APPROVAL_FINGERPRINT_MISMATCH(409)` — titres fr/en ; `forStatus(412|428)` renvoie les deux premiers.
- Produces: `EntityTags.of(long version) -> String` (`"\"3\""`), `EntityTags.requireMatch(HttpServletRequest, long current, String selfHref)` (lève 428 sans `If-Match`, 412 avec piste `{action: "reloadResource", method: "GET", href: selfHref}` si différent ; accepte `W/"3"` et `"3"`).
- Produces: `record Actor(String subject, String username, Set<String> roles)` avec `static Actor current()` (jeton JWT courant ; `preferred_username` ; rôles métier comme `rolesFromAccessToken` du frontend) et `boolean has(String role)`.
- Produces: table `common.idempotency_record(tenant_id, key, request_hash, status, content_type, body bytea, location, etag, created_at)` sous RLS ; `IdempotencyFilter` sur `POST /api/v1/**`.

- [ ] **Step 1: Write the failing tests**
  - `ErrorCodeTest` : `PRECONDITION_REQUIRED.status() == 428`, `forStatus(412) == PRECONDITION_FAILED`, `IDEMPOTENCY_KEY_IN_USE.retryable()`, slug `idempotency-key-reused`.
  - `ProblemDetailsAdviceTest` : une `BusinessException(VALIDATION_FAILED, of("Limite invalide", "Invalid limit"), [FieldViolation("/limit","OUT_OF_RANGE", of("Entre 1 et 200","Between 1 and 200"))], [])` est rendue avec `detail == "Invalid limit"` et `errors[0].message == "Between 1 and 200"` pour `Accept-Language: en`, en français sans en-tête.
  - `EntityTagsTest` : `of(3)` → `"3"` entre guillemets ; `If-Match` absent → `BusinessException` code `PRECONDITION_REQUIRED` ; `"2"` pour version 3 → `PRECONDITION_FAILED` avec la piste `reloadResource` ; `W/"3"` accepté.
  - `IdempotencyTest` (contrôleur de test `POST /api/v1/test/echo` qui compte ses appels et renvoie 201 + `Location`) : sans clé → 400 pointeur `/headers/Idempotency-Key` ; même clé, même corps, deux fois → deux réponses identiques (statut, corps, `Location`) et un seul appel du contrôleur ; même clé, autre corps → 422 `IDEMPOTENCY_KEY_REUSED` ; même clé, autre locataire → traité indépendamment ; réponse 500 du contrôleur → non conservée (le nouvel essai rappelle le contrôleur) ; clé de plus de 72 heures → traitée comme nouvelle.
- [ ] **Step 2: Run to verify failure** — Run: `cd backend && ./mvnw -B -q verify` — Expected: FAIL (compilation : `LocalizedMessage`, codes, `EntityTags`, filtre absents).
- [ ] **Step 3: Implement.** Les messages existants (curseur, limite, validation du framework) reçoivent leur traduction anglaise. Empreinte de requête : SHA-256 de `méthode + chemin + requête + If-Match + corps`. Le filtre réserve la clé (insertion `status = 0`) avant d'appeler la chaîne : une réservation concurrente encore en cours donne 409 `IDEMPOTENCY_KEY_IN_USE` ; une réponse 5xx ou une exception supprime la réservation. Clé : 1 à 255 caractères imprimables.
- [ ] **Step 4: Run to verify pass** — Run: `cd backend && ./mvnw -B -q verify` — Expected: BUILD SUCCESS.
- [ ] **Step 5: Commit** — `feat(core): messages d'erreur bilingues, ETag/If-Match et idempotence des POST`

### Task 2: Module `audit` — journal chaîné, append-only, vérifiable

**Files:**
- Create: `backend/core-platform/src/main/java/com/skyrocket/core/audit/{AuditTrail,AuditRecord,AuditEntry,AuditVerification,AuditController}.java`, `.../audit/internal/{AuditRepository,AuditHashes}.java`
- Create: `backend/core-platform/src/main/resources/db/migration/audit/V2026_12_20_0910__journal_audit.sql`
- Create: `contracts/openapi/audit.yaml`
- Modify: `application.yml` (emplacement Flyway `classpath:db/migration/audit`), `resources/discovery/llms.txt`, `docs/api-guidelines.md` (§7, ressource ajoutée)
- Test: `.../audit/AuditTrailTest.java`, `.../audit/AuditApiTest.java`, `ContractConformanceTest` (inchangé, doit rester vert)

**Interfaces:**
- Produces: `AuditTrail` (bean Spring, API publique du module) :
  - `AuditEntry record(AuditRecord record)` — `record AuditRecord(String action, String objectType, UUID objectId, String objectLabel, Actor actor, Map<String, Object> details)` ; s'exécute dans la transaction de l'appelant (`Propagation.MANDATORY`).
  - `CursorPage<AuditEntry> entriesFor(String objectType, UUID objectId, CursorPage.Request page)` — ordre chronologique.
  - `AuditVerification verify()` — `record AuditVerification(boolean valid, long entriesChecked, Long firstInvalidSequence)`.
  - `record AuditEntry(long sequence, Instant occurredAt, String action, String objectType, UUID objectId, String objectLabel, String actorSubject, String actorName, Map<String, Object> details, String hash)`.
- Produces: contrat `audit.yaml` : `GET /api/v1/audit/verification` (`verifyAuditTrail`, `x-agent-risk: read`, réservé à `TENANT_ADMIN`, 403 sinon), schéma `AuditVerification`.
- Tables : `audit.entry(tenant_id, sequence, occurred_at, action, object_type, object_id, object_label, actor_subject, actor_name, details jsonb, previous_hash, hash, primary key (tenant_id, sequence))`, `audit.chain_head(tenant_id primary key, sequence, hash)` ; RLS forcée sur les deux ; rôle applicatif : `select, insert` sur `entry`, `select, insert, update` sur `chain_head`.

- [ ] **Step 1: Write the failing tests**
  - `AuditTrailTest` : trois enregistrements → séquences 1, 2, 3, `previous_hash` de chacune égal au `hash` de la précédente (empreinte initiale : 64 zéros) et `verify()` valide ; vingt enregistrements lancés en parallèle (transactions distinctes) → séquences 1 à 20 sans trou, chaîne valide ; entrée n°2 altérée par le rôle propriétaire (`OwnerDatabase`) → `verify()` = `{valid: false, firstInvalidSequence: 2}` ; `update`/`delete` sur `audit.entry` par le rôle applicatif → erreur de permission ; les entrées d'un locataire sont invisibles d'un autre et chaque locataire a sa propre chaîne ; `record` hors transaction → `IllegalTransactionStateException`.
  - `AuditApiTest` : `GET /api/v1/audit/verification` → 200 `{valid: true, entriesChecked: …}` pour `TENANT_ADMIN`, 403 `ACCESS_DENIED` pour `PRODUCT_DESIGNER`, 401 sans jeton.
- [ ] **Step 2: Run to verify failure** — Run: `cd backend && ./mvnw -B -q verify` — Expected: FAIL.
- [ ] **Step 3: Implement.** Empreinte : SHA-256 hexadécimal de `previous_hash | sequence | occurred_at (ISO-8601, microsecondes) | tenant_id | actor_subject | action | object_type | object_id | JSON canonique de details` ; l'ajout verrouille `chain_head` (`select … for update`, insertion de la tête au premier ajout). `occurred_at` tronqué à la microseconde avant calcul (précision PostgreSQL).
- [ ] **Step 4: Run to verify pass** — Run: `cd backend && ./mvnw -B -q verify && (cd ../tools/spectral && npm test)` — Expected: BUILD SUCCESS ; Spectral « 3 contrat(s) sans alerte ».
- [ ] **Step 5: Commit** — `feat(audit): journal d'audit chaîné par locataire, append-only et vérifiable`

### Task 3: Définition de produit, contrôles automatiques et empreinte (Java pur)

**Files:**
- Create: `backend/core-platform/src/main/java/com/skyrocket/core/product/studio/definition/{ProductDefinition,Coverage,Plan,PlanCoverage,Inclusion,CoverageNature,Limit,LimitBasis,LimitType,Deductible,DeductibleType,DefinitionReader}.java`
- Create: `.../product/studio/checks/{ProductChecks,CheckResult,CheckStatus,Finding,ProductHeader}.java`, `.../product/studio/{VersionNumber,DefinitionFingerprint}.java`
- Test: `.../product/studio/definition/DefinitionReaderTest.java`, `.../product/studio/checks/ProductChecksTest.java`, `.../product/studio/VersionNumberTest.java`, `.../product/studio/DefinitionFingerprintTest.java`

**Interfaces:**
- Produces: `record ProductDefinition(LocalizedText name, LocalizedText description, List<Coverage> coverages, List<Plan> plans)` (`description` facultative) ; `record Coverage(String code, LocalizedText name, CoverageNature nature, boolean mandatoryByLaw, String taxCategory, String regulatoryCode, List<Limit> limits, List<Deductible> deductibles)` ; `record Plan(String code, LocalizedText name, List<PlanCoverage> coverages)` ; `record PlanCoverage(String coverageCode, Inclusion inclusion)` ; `enum Inclusion {INCLUDED, OPTIONAL}` ; `enum CoverageNature {LIABILITY, OWN_DAMAGE, THEFT, FIRE, GLASS_BREAKAGE, NATURAL_EVENTS, ELECTRICAL_DAMAGE, WATER_DAMAGE, ASSISTANCE, LEGAL_DEFENCE, DRIVER_PERSONAL_ACCIDENT, PASSENGERS, OTHER}` ; `record Limit(LimitBasis basis, LimitType type, Money amount, BigDecimal percentage)` avec `LimitBasis {PER_CLAIM, PER_YEAR, PER_EVENT, PER_VICTIM}`, `LimitType {FIXED, PERCENT_OF_SUM_INSURED, UNLIMITED}` ; `record Deductible(DeductibleType type, Money amount, BigDecimal percentage, Money minimum, Money maximum)` avec `DeductibleType {FIXED, PERCENT_OF_CLAIM}`.
- Produces: `DefinitionReader.read(JsonNode json) -> ProductDefinition` (lève `BusinessException(VALIDATION_FAILED)` avec un `FieldViolation` par erreur : pointeur RFC 6901, codes `REQUIRED`, `INVALID_TYPE`, `UNKNOWN_VALUE`, `UNKNOWN_FIELD`, `TOO_LONG`, `TOO_MANY`, `INVALID_FORMAT`) ; `DefinitionReader.write(ProductDefinition) -> JsonNode` ; limites : 100 garanties, 20 formules, 10 plafonds et 10 franchises par garantie, libellés ≤ 200 caractères, description ≤ 2000, codes `^[A-Z][A-Z0-9_]{0,39}$`, `taxCategory` et `regulatoryCode` ≤ 40.
- Produces: `ProductChecks.run(ProductHeader header, ProductDefinition definition) -> List<CheckResult>` ; `record ProductHeader(String code, String lineOfBusiness, String jurisdiction, CurrencyCode currency)` ; `record CheckResult(String code, CheckStatus status, List<Finding> findings)` ; `enum CheckStatus {PASSED, FAILED}` ; `record Finding(String pointer, LocalizedMessage message)` ; `static boolean allPassed(List<CheckResult>)`. Codes de contrôle, toujours dans cet ordre : `STRUCTURE` (§4.5 n°1 : au moins une garantie et une formule, codes uniques, références existantes, aucune garantie orpheline), `COVERAGE_ATTRIBUTES` (n°2 partiel : catégorie fiscale et code réglementaire renseignés), `MOTOR_LIABILITY` (n°3 : pour `AUTOMOBILE` et `DEUX_TROIS_ROUES`, une garantie `LIABILITY` obligatoire par la loi, `INCLUDED` dans chaque formule ; `PASSED` sans constat pour les autres branches), `AMOUNTS` (devise du produit, pas de décimale en GNF/XOF, pourcentage dans ]0, 100], champs cohérents avec le type), `TRANSLATIONS` (n°12 : `fr` et `en` non vides pour le nom du produit, sa description si présente, chaque formule et chaque garantie).
- Produces: `VersionNumber.parse(String) -> VersionNumber`, `nextMajor()` (`1.3` → `2.0`), `nextMinor()` (`1.3` → `1.4`), `toString()`, `Comparable` ; `DefinitionFingerprint.of(String code, String number, JsonNode definition) -> String` (64 caractères hexadécimaux, indépendant de l'ordre des clés).

- [ ] **Step 1: Write the failing tests** — `DefinitionReaderTest` : la définition complète d'« Auto Particulier Guinée » (formules `TIERS`, `TIERS_PLUS`, `TOUS_RISQUES` ; garanties `RC` illimitée par sinistre, `DEFENSE_RECOURS`, `BRIS_GLACES` franchise fixe 50 000 GNF, `VOL` et `DOMMAGES` franchise 10 % minimum 250 000 GNF) se lit puis s'écrit à l'identique ; `"nature": "FLOOD"` → violation `/coverages/0/nature` `UNKNOWN_VALUE` ; champ `"foo"` → `/foo` `UNKNOWN_FIELD` ; 101 garanties → `/coverages` `TOO_MANY` ; `"amount": "12.5"` en GNF n'est pas une erreur de lecture (le contrôle `AMOUNTS` le signale). `ProductChecksTest` : la définition complète → cinq contrôles `PASSED` ; formule `TIERS` sans `RC` → `MOTOR_LIABILITY` `FAILED` avec le pointeur `/plans/0/coverages` ; garantie `VOL` dans aucune formule → `STRUCTURE` `FAILED` pointeur `/coverages/3` ; nom anglais vide d'une formule → `TRANSLATIONS` `FAILED` pointeur `/plans/1/name/en` ; franchise en XOF pour un produit GNF → `AMOUNTS` `FAILED` ; produit `HABITATION` sans `RC` → `MOTOR_LIABILITY` `PASSED` ; messages des constats lisibles en français et en anglais. `VersionNumberTest` et `DefinitionFingerprintTest` : cas ci-dessus, `parse("1")` et `parse("1.0.0")` refusés, même empreinte pour deux JSON aux clés dans un autre ordre, empreinte différente si un libellé change.
- [ ] **Step 2: Run to verify failure** — Run: `cd backend && ./mvnw -B -q -pl core-platform test -Dtest='DefinitionReaderTest,ProductChecksTest,VersionNumberTest,DefinitionFingerprintTest'` — Expected: FAIL (classes absentes).
- [ ] **Step 3: Implement** les types et fonctions ci-dessus ; JSON canonique par un `JsonMapper` qui trie les clés des objets.
- [ ] **Step 4: Run to verify pass** — même commande — Expected: PASS ; puis `./mvnw -B -q verify` (modularité incluse) — BUILD SUCCESS.
- [ ] **Step 5: Commit** — `feat(product): définition de produit, contrôles automatiques et empreinte`

### Task 4: Politique de cycle de vie et actions HAL-FORMS (Java pur)

**Files:**
- Create: `backend/core-platform/src/main/java/com/skyrocket/core/product/studio/lifecycle/{VersionStatus,StudioAction,VersionState,LifecyclePolicy,Decision,ActionTemplates}.java`, `.../common/web/HalFormsTemplate.java`
- Test: `.../product/studio/lifecycle/LifecyclePolicyTest.java`, `.../product/studio/lifecycle/ActionTemplatesTest.java`

**Interfaces:**
- Consumes: `Actor` (tâche 1), `LocalizedMessage`, `ErrorCode`.
- Produces: `enum VersionStatus` (les 12 statuts) ; `enum StudioAction {UPDATE_DEFINITION, SUBMIT, REQUEST_LEGAL_CHANGES, APPROVE_LEGAL, REJECT, APPROVE_CARRIER, REQUEST_CARRIER_CHANGES, PUBLISH, SUSPEND, REACTIVATE, RETIRE}` avec pour chacune le nom de gabarit HAL-FORMS (`updateDefinition`, `submit`, `requestLegalChanges`, `approveLegal`, `reject`, `approveCarrier`, `requestCarrierChanges`, `publish`, `suspend`, `reactivate`, `retire`), son chemin relatif (`definition`, `submit`, `legal-review/request-changes`, `legal-review/approve`, `legal-review/reject`, `carrier-review/approve`, `carrier-review/request-changes`, `publish`, `suspend`, `reactivate`, `retire`) et sa méthode (`PUT` pour `UPDATE_DEFINITION`, `POST` sinon).
- Produces: `record VersionState(VersionStatus status, boolean thirdPartyCarrier, String createdBy, String submittedBy, String legalApprovedBy, String legalFingerprint, String carrierApprovedBy, String carrierFingerprint, String currentFingerprint, boolean checksPassed)` (sujets des acteurs) ; `record Decision(StudioAction action, boolean allowed, ErrorCode reason, LocalizedMessage explanation)` ; `LifecyclePolicy.decide(StudioAction, VersionState, Actor) -> Decision` ; `LifecyclePolicy.decideAll(VersionState, Actor) -> List<Decision>` (ordre de l'énumération) ; `LifecyclePolicy.target(StudioAction) -> VersionStatus` selon l'état (`REQUEST_*_CHANGES` → `CHANGES_REQUESTED`, `PUBLISH`/`REACTIVATE` → `PUBLISHED`…).
- Ordre d'évaluation des refus : statut (`INVALID_STATE_TRANSITION`), rôle (`ACCESS_DENIED`), porteur tiers absent pour les actions du porteur (`INVALID_STATE_TRANSITION`, explication « produit sans assureur porteur tiers »), séparation des tâches (`SEPARATION_OF_DUTIES`), contrôles pour `SUBMIT` (`PRODUCT_CHECKS_FAILED`), empreintes pour `PUBLISH` (`APPROVAL_FINGERPRINT_MISMATCH`).
- Produces: `record HalFormsTemplate(String method, String target, String title, List<Property> properties)` avec `record Property(String name, boolean required, String type, Integer maxLength)` ; `ActionTemplates.forAllowed(List<Decision>, String versionHref, String language) -> Map<String, HalFormsTemplate>` ; propriétés : `comment` (obligatoire, ≤ 2000) pour `requestLegalChanges` et `requestCarrierChanges`, `reason` (obligatoire, ≤ 2000) pour `reject`, `suspend` et `retire`, `comment` (facultatif) pour `approveLegal` et `approveCarrier`, `commercialStart` (obligatoire, `date`) pour `publish`, `definition` (obligatoire, `object`) pour `updateDefinition`.

- [ ] **Step 1: Write the failing tests** — `LifecyclePolicyTest`, paramétré sur une table (statut, rôle, action → autorisé ou code de refus) couvrant chaque ligne de la matrice des Global Constraints et chaque transition du §4.4 employée ici ; plus : l'auteur du brouillon qui a aussi `LEGAL_REVIEWER` → `APPROVE_LEGAL` refusé `SEPARATION_OF_DUTIES` ; l'auteur du visa juridique qui a aussi `TENANT_ADMIN` → `PUBLISH` refusé `SEPARATION_OF_DUTIES` ; `PUBLISH` depuis `LEGALLY_APPROVED` autorisé sans porteur tiers, refusé avec porteur tiers ; empreinte courante ≠ empreinte du visa → `APPROVAL_FINGERPRINT_MISMATCH` ; `SUBMIT` avec contrôles en échec → `PRODUCT_CHECKS_FAILED` ; `REJECTED` → aucune action autorisée ; explication en anglais disponible. `ActionTemplatesTest` : DT sur un brouillon valide → gabarits `updateDefinition` (`PUT`, cible `…/definition`) et `submit` seulement ; DJ sur `SUBMITTED` → `approveLegal`, `requestLegalChanges` (propriété `comment` obligatoire), `reject` ; titres en anglais pour `language = "en"`.
- [ ] **Step 2: Run to verify failure** — Run: `cd backend && ./mvnw -B -q -pl core-platform test -Dtest='LifecyclePolicyTest,ActionTemplatesTest'` — Expected: FAIL.
- [ ] **Step 3: Implement** la politique comme une table de règles par action (statuts de départ, rôles, contrôles supplémentaires), sans `if` dispersés.
- [ ] **Step 4: Run to verify pass** — même commande — Expected: PASS.
- [ ] **Step 5: Commit** — `feat(product): politique du cycle de vie des versions et actions HAL-FORMS`

### Task 5: API de l'atelier — produits, brouillons, contrôles, historique

**Files:**
- Create: `backend/core-platform/src/main/resources/db/migration/product/V2026_12_20_0920__atelier.sql`, `.../db/dev-seed/V2026_12_20_1000__definitions_dev.sql`
- Create: `.../product/studio/{ProductStudioController,ProductStudioService,StudioRepository,StudioVersion,StudioVersionSummary,CreateProductRequest,CreateVersionRequest,AllowedAction}.java`
- Create: `contracts/openapi/product-studio.yaml`
- Modify: `resources/discovery/llms.txt`, `docs/api-guidelines.md` (codes d'erreur en service)
- Test: `.../product/studio/ProductStudioApiTest.java`, `DevSeedTest` (définitions de démonstration au vert)

**Interfaces:**
- Consumes: tâches 1 à 4 (`EntityTags`, filtre d'idempotence, `Actor`, `AuditTrail.record/entriesFor`, `DefinitionReader`, `ProductChecks`, `DefinitionFingerprint`, `VersionNumber`, `LifecyclePolicy`, `ActionTemplates`).
- Migration : `product.product` + `third_party_carrier boolean not null default true`, `currency text not null default 'GNF'` ; `product.product_version` + `definition jsonb not null default '{}'`, `fingerprint text`, `created_by text`, `created_by_name text`, `submitted_by text`, `legal_approved_by text`, `legal_approved_at timestamptz`, `legal_fingerprint text`, `carrier_approved_by text`, `carrier_approved_at timestamptz`, `carrier_fingerprint text`, `status_changed_at timestamptz not null default now()` ; index unique partiel `(tenant_id, product_id) where status in ('DRAFT','SUBMITTED','CHANGES_REQUESTED','LEGALLY_APPROVED','CARRIER_APPROVED')`.
- Contrat `product-studio.yaml` (base `/api/v1/product-studio`, sécurité bearer, erreurs en `Problem`) :
  - `GET /versions` `listProductVersions` (`read`) : `cursor`, `limit` (1–200, défaut 50), `status` (répétable) ; éléments `StudioVersionSummary {code, number, name, lineOfBusiness, jurisdiction, status, statusChangedAt, _links.self, _templates}` ; `_templates.createProduct` au niveau de la page si l'appelant peut créer.
  - `POST /products` `createProduct` (`low`) : `{code, lineOfBusiness, jurisdiction, currency, name{fr,en}, thirdPartyCarrier}` → 201, `Location` et `ETag` de la version `1.0` en `DRAFT`, définition initiale `{name, coverages: [], plans: []}` ; code déjà pris dans le locataire → 409 `RESOURCE_ALREADY_EXISTS`.
  - `GET /products/{code}/versions/{version}` `getProductVersion` (`read`) : `StudioVersion {code, number, status, lineOfBusiness, jurisdiction, currency, thirdPartyCarrier, definition, fingerprint, checksPassed, createdBy{name}, approvals{legal{by, at}, carrier{by, at}}, commercialStart, publishedAt, _links{self, checks, allowedActions, history, product-versions}, _templates}` + `ETag`.
  - `PUT /products/{code}/versions/{version}/definition` `updateProductDefinition` (`low`, `If-Match`) → 200 `StudioVersion` + nouvel `ETag`.
  - `GET …/versions/{version}/checks` `getProductVersionChecks` (`read`) → `{passed, checks: [{code, status, findings: [{pointer, message}]}]}`.
  - `GET …/versions/{version}/allowed-actions` `getProductVersionAllowedActions` (`read`) → `{actions: [{action, allowed, reason, explanation}]}`, toutes les actions dans l'ordre de `StudioAction` (§9.4 : pourquoi une action est indisponible ; pas une liste paginée).
  - `GET …/versions/{version}/history` `listProductVersionHistory` (`read`, curseur) → entrées d'audit `{sequence, occurredAt, action, actorName, details}`.
  - `POST /products/{code}/versions` `createProductVersion` (`low`) : `{basedOn: "1.0", kind: "MAJOR" | "MINOR"}` → 201, copie de la définition, numéro suivant le plus grand numéro existant ; version ouverte existante → 409 `OPEN_VERSION_EXISTS` avec une piste vers elle.
- Accès : rôles de lecture des Global Constraints, sinon 403 `ACCESS_DENIED` ; produit d'un autre locataire → 404. Chaque écriture enregistre une entrée d'audit (`PRODUCT_CREATED`, `VERSION_CREATED`, `DEFINITION_UPDATED`) dans la même transaction.
- Données de démonstration : définitions complètes et bilingues des trois versions `0.1` publiées (Auto : `TIERS`, `TIERS_PLUS`, `TOUS_RISQUES` ; Deux et trois roues : `TIERS`, `TIERS_PLUS` ; MRH : `ESSENTIELLE`, `CONFORT`), sans empreinte ni visa stockés (versions antérieures au circuit). L'empreinte affichée est celle stockée à la soumission, sinon celle calculée sur la définition courante.

- [ ] **Step 1: Write the failing tests** — `ProductStudioApiTest` (jetons de test `dt`, `dj`, `porteur`, `adm`, `agent`) : création → 201, `Location` `/api/v1/product-studio/products/AUTO-TEST-GN/versions/1.0`, `ETag` `"0"`, statut `DRAFT`, entrée d'audit `PRODUCT_CREATED` ; même code → 409 ; même code dans un autre locataire → 201 ; `GET` par `dt` → gabarit `updateDefinition` mais pas `submit` (contrôles en échec) et `getProductVersionAllowedActions` explique `PRODUCT_CHECKS_FAILED` pour `SUBMIT` ; `PUT` de la définition complète avec `If-Match: "0"` → 200, `ETag` `"1"`, `checksPassed: true`, gabarit `submit` présent ; `PUT` sans `If-Match` → 428 ; `PUT` avec `"0"` après la mise à jour → 412 avec la piste `reloadResource` ; `PUT` d'une définition avec `nature` inconnue → 400 pointeur `/coverages/0/nature` ; `GET` par `dj` d'un brouillon → aucun gabarit ; `agent` → 403 ; `listProductVersions` → les versions du locataire avec `_templates` par élément et `createProduct` au niveau de la page pour `dt`, pas pour `dj` ; `createProductVersion` `MAJOR` depuis `0.1` publiée de `AUTO-PART-GN` → `1.0` `DRAFT` avec la définition copiée ; second appel → 409 `OPEN_VERSION_EXISTS` ; historique : `VERSION_CREATED` puis `DEFINITION_UPDATED`. `DevSeedTest` : les trois définitions de démonstration passent tous les contrôles.
- [ ] **Step 2: Run to verify failure** — Run: `cd backend && ./mvnw -B -q verify` — Expected: FAIL.
- [ ] **Step 3: Implement** le contrat, la migration, le dépôt (requêtes filtrées par `tenant_id` en plus de la RLS), le service transactionnel (décision de la politique avant toute écriture ; refus → `BusinessException` du code de la décision avec son explication), le contrôleur (méthodes nommées comme les `operationId`), puis les données de démonstration.
- [ ] **Step 4: Run to verify pass** — Run: `cd backend && ./mvnw -B -q verify && (cd ../tools/spectral && npm test)` — Expected: BUILD SUCCESS ; Spectral sans alerte (4 contrats).
- [ ] **Step 5: Commit** — `feat(product): atelier — création, brouillons, contrôles, actions possibles et historique`

### Task 6: API de l'atelier — circuit de validation et de publication

**Files:**
- Modify: `contracts/openapi/product-studio.yaml`, `ProductStudioController`, `ProductStudioService`, `StudioRepository`, `tools/spectral/.spectral.yaml` (verbe `reactivate`)
- Test: `.../product/studio/ProductCircuitApiTest.java`, `tools/spectral/test` (fixture du verbe)

**Interfaces:**
- Consumes: tâche 5.
- Contrat — tous en `POST` sur `/api/v1/product-studio/products/{code}/versions/{version}/…`, `If-Match` et `Idempotency-Key` obligatoires, réponse 200 `StudioVersion` + `ETag` : `submit` `submitProductVersion` ; `legal-review/request-changes` `requestLegalChanges` `{comment}` ; `legal-review/approve` `approveLegalReview` `{comment?}` ; `legal-review/reject` `rejectProductVersion` `{reason}` ; `carrier-review/approve` `approveCarrierReview` `{comment?}` ; `carrier-review/request-changes` `requestCarrierChanges` `{comment}` ; `publish` `publishProductVersion` `{commercialStart}` (date ≥ date du jour UTC) ; `suspend` `suspendProductVersion` `{reason}` ; `reactivate` `reactivateProductVersion` ; `retire` `retireProductVersion` `{reason}`.
- Effets : `SUBMIT` fige l'empreinte (`fingerprint`), `APPROVE_LEGAL` et `APPROVE_CARRIER` enregistrent auteur, date et empreinte du visa ; `PUBLISH` pose `commercial_start` et `published_at` ; `REQUEST_*_CHANGES` efface les visas déjà donnés ; chaque transition écrit une entrée d'audit `VERSION_<ACTION>` avec `{from, to, fingerprint, comment|reason}`.

- [ ] **Step 1: Write the failing tests** — `ProductCircuitApiTest` : circuit complet sur un produit porté par un tiers — `dt` soumet, `dj` vise, `porteur` vise, `adm` publie au `2027-09-01` → statut `PUBLISHED`, la version apparaît dans `GET /api/v1/catalog/products`, l'historique liste les six entrées dans l'ordre et `GET /api/v1/audit/verification` reste valide ; produit sans porteur tiers : `adm` publie directement depuis `LEGALLY_APPROVED`, et `approveCarrierReview` → 409 `INVALID_STATE_TRANSITION` ; `dj` demande des corrections avec `comment` → `CHANGES_REQUESTED`, `dt` modifie et soumet de nouveau ; `requestLegalChanges` sans `comment` → 400 pointeur `/comment` ; `rejectProductVersion` → `REJECTED`, plus aucun gabarit ; soumission avec contrôles en échec → 422 `PRODUCT_CHECKS_FAILED`, `errors[]` aux pointeurs des constats, piste `getProductVersionChecks` ; utilisateur `DT` + `DJ` auteur du brouillon → visa juridique 403 `SEPARATION_OF_DUTIES` ; `dj` qui tente de publier → 403 `ACCESS_DENIED` ; `publish` avec `commercialStart` passée → 400 ; même `approveLegalReview` rejoué avec la même `Idempotency-Key` → même 200, une seule entrée d'audit ; deux `approveLegalReview` simultanés avec le même `If-Match` et des clés différentes → un 200 et un 412 ; suspendre, réactiver, retirer → statuts et entrées d'audit attendus, et une version retirée n'est plus proposée par le catalogue ; problème rendu en anglais avec `Accept-Language: en`.
- [ ] **Step 2: Run to verify failure** — Run: `cd backend && ./mvnw -B -q verify` — Expected: FAIL.
- [ ] **Step 3: Implement** une méthode de service générique `transition(code, number, StudioAction, ActionInput, ifMatch, actor)` (verrou optimiste : `update … where version = ?`, 0 ligne → 412) et les dix opérations du contrôleur qui y délèguent. Le catalogue (`CatalogRepository`) ne change pas : il lit déjà la dernière version `PUBLISHED`.
- [ ] **Step 4: Run to verify pass** — Run: `cd backend && ./mvnw -B -q verify && (cd ../tools/spectral && npm test)` — Expected: BUILD SUCCESS ; Spectral sans alerte.
- [ ] **Step 5: Commit** — `feat(product): circuit DT → DJ → assureur porteur → Administration, publication et retrait`

### Task 7: Client d'API et atelier en lecture — liste, version, contrôles, actions, historique

**Files:**
- Modify: `frontend/packages/api-client/src/{client.ts,types.ts,index.ts}`, `src/generated/*` (régénéré : `audit.ts`, `product-studio.ts`)
- Create: `frontend/packages/api-client/src/hal-forms.ts`
- Create: `frontend/apps/mfe-product-studio/src/studio/{StudioListPage,VersionPage,ChecksPanel,ActionsBar,ActionDialog,HistoryPanel,DefinitionView}.tsx`, `src/studio/labels.ts`
- Modify: `frontend/apps/mfe-product-studio/src/{App.tsx,i18n.ts,studio.css}` (onglets « Catalogue » et « Atelier », routes `atelier` et `atelier/:code/:version`)
- Test: `frontend/packages/api-client/src/{client.test.ts,hal-forms.test.ts}`, `frontend/apps/mfe-product-studio/src/studio/{studio-list.test.tsx,version-page.test.tsx}`

**Interfaces:**
- Consumes: contrat `product-studio.yaml` (tâches 5 et 6).
- Produces (api-client) : `listProductVersions(page & {status?: string[]}) -> Promise<StudioVersionPage>` ; `getProductVersion(code, version) -> Promise<{version: StudioVersion, etag: string}>` ; `getProductVersionChecks(code, version)` ; `listProductVersionHistory(code, version, page)` ; `updateProductDefinition(code, version, definition, etag) -> Promise<{version, etag}>` ; `createProduct(request, idempotencyKey) -> Promise<{version, etag}>` ; `createProductVersion(code, request, idempotencyKey)` ; `submitTemplate(template: HalFormsTemplate, body: Record<string, unknown>, options: {etag: string, idempotencyKey: string}) -> Promise<{version: StudioVersion, etag: string}>` (envoie `If-Match`, `Idempotency-Key` pour `POST`, `Content-Type: application/json`) ; `newIdempotencyKey() -> string` (`crypto.randomUUID()`).
- Écrans : liste avec filtre « À traiter » (versions ayant au moins un gabarit) et « Tout » ; page de version : en-tête (nom, code, numéro, statut), onglets Définition / Contrôles / Historique, barre d'actions = un bouton par gabarit, dans l'ordre de `StudioAction`, chacun ouvrant une boîte de dialogue générée depuis les `properties` du gabarit (zone de texte pour `comment`/`reason`, date pour `commercialStart`) ; la clé d'idempotence est créée à l'ouverture de la boîte et réutilisée si l'utilisateur réessaie ; un 412 affiche « La version a changé, rechargez-la » avec un bouton qui relit la version.

- [ ] **Step 1: Write the failing tests** — `hal-forms.test.ts` (MSW) : `submitTemplate` envoie la méthode et la cible du gabarit, `If-Match`, `Idempotency-Key` et le corps JSON, et renvoie la version et le nouvel `ETag` ; un problème 412 devient `ApiProblemError` de code `PRECONDITION_FAILED`. `client.test.ts` : `getProductVersion` renvoie l'`ETag` de la réponse. `studio-list.test.tsx` : trois versions dont une avec gabarit → filtre « À traiter » par défaut n'en montre qu'une, « Tout » les trois, avec leur statut traduit. `version-page.test.tsx` : version `SUBMITTED` avec gabarits `approveLegal`, `requestLegalChanges`, `reject` → trois boutons ; « Demander des corrections » ouvre une boîte avec un champ commentaire obligatoire (bouton d'envoi désactivé tant qu'il est vide) ; l'envoi appelle la cible avec `If-Match` et affiche le nouveau statut ; même clé d'idempotence au second essai après une erreur réseau ; 412 → message et bouton « Recharger » ; onglet Contrôles : constats en échec avec leur message ; onglet Historique : entrées dans l'ordre ; en anglais, libellés anglais.
- [ ] **Step 2: Run to verify failure** — Run: `cd frontend && pnpm nx run-many -t test -p @skyrocket/api-client @skyrocket/mfe-product-studio` — Expected: FAIL.
- [ ] **Step 3: Implement** (`pnpm --filter @skyrocket/api-client generate` d'abord) ; aucun statut ni règle du cycle de vie codé côté écran : seuls les `_templates` décident des boutons.
- [ ] **Step 4: Run to verify pass** — Run: `cd frontend && pnpm verify && pnpm --filter @skyrocket/api-client check-generated` — Expected: PASS.
- [ ] **Step 5: Commit** — `feat(product-studio): atelier — versions, contrôles, actions HAL-FORMS et historique`

### Task 8: Atelier — création de produit, nouvelle version et éditeur de définition

**Files:**
- Create: `frontend/apps/mfe-product-studio/src/studio/{NewProductPage,DefinitionEditor,CoverageEditor,PlanEditor,MoneyInput,definition-state.ts}.tsx`
- Modify: `VersionPage.tsx` (édition quand le gabarit `updateDefinition` existe ; bouton « Nouvelle version » sur une version publiée), `App.tsx` (route `atelier/nouveau`), `i18n.ts`
- Test: `frontend/apps/mfe-product-studio/src/studio/{definition-state.test.ts,new-product.test.tsx,definition-editor.test.tsx}`

**Interfaces:**
- Consumes: tâche 7 (`createProduct`, `createProductVersion`, `updateProductDefinition`, `getProductVersionChecks`).
- Produces: `definitionReducer(state: ProductDefinition, action: DefinitionAction) -> ProductDefinition` avec les actions `setName`, `setDescription`, `addCoverage`, `updateCoverage`, `removeCoverage` (retire aussi ses références dans les formules), `addLimit`, `removeLimit`, `addDeductible`, `removeDeductible`, `addPlan`, `updatePlan`, `removePlan`, `setPlanCoverage(planIndex, coverageCode, inclusion | null)`.
- Éditeur : informations générales (nom et description fr/en) ; tableau des garanties (code, libellés fr/en, nature, obligatoire par la loi, catégorie fiscale, code réglementaire, plafonds et franchises en lignes ajoutables) ; matrice formules × garanties (inclus, optionnel, absent) ; « Enregistrer » envoie `PUT …/definition` avec l'`ETag` courant puis rafraîchit les contrôles ; les erreurs 400 sont affichées à côté du champ désigné par le pointeur ; montants saisis en entier pour GNF/XOF, affichés avec `formatMoney`.

- [ ] **Step 1: Write the failing tests** — `definition-state.test.ts` : `removeCoverage` d'une garantie incluse dans deux formules la retire des deux ; `setPlanCoverage(…, null)` l'enlève de la formule. `new-product.test.tsx` : formulaire (code, branche, pays, nom fr/en, porté par un assureur tiers) → `POST` avec `Idempotency-Key` puis navigation vers `atelier/AUTO-TEST-GN/1.0` ; 409 `RESOURCE_ALREADY_EXISTS` → message sous le champ code. `definition-editor.test.tsx` : ajout d'une garantie `RC` et d'une formule `TIERS` qui l'inclut, enregistrement → corps du `PUT` attendu et `If-Match` courant ; 400 avec pointeur `/coverages/0/taxCategory` → message à côté du champ catégorie fiscale de la première garantie ; 412 → message « modifiée par quelqu'un d'autre » et rechargement proposé sans effacer la saisie avant confirmation.
- [ ] **Step 2: Run to verify failure** — Run: `cd frontend && pnpm nx run-many -t test -p @skyrocket/mfe-product-studio` — Expected: FAIL.
- [ ] **Step 3: Implement** l'éditeur en composants contrôlés sur `definitionReducer`.
- [ ] **Step 4: Run to verify pass** — Run: `cd frontend && pnpm verify && pnpm budget && pnpm check:recovery` (avec `CHROMIUM_EXECUTABLE=/opt/pw-browsers/chromium` dans cet environnement) — Expected: PASS, microfrontend ≤ 250 Ko.
- [ ] **Step 5: Commit** — `feat(product-studio): création de produit, nouvelle version et éditeur de définition`

### Task 9: Parcours complet sur la pile réelle, intégration continue et documentation

**Files:**
- Modify: `infra/docker-compose/keycloak/realm-skyrocket.json` (utilisateur `porteur`, rôle `RISK_CARRIER`), `infra/docker-compose/README.md`, `infra/docker-compose/smoke-test.sh` (jeton `porteur`)
- Create: `frontend/scripts/e2e-product-circuit.mjs`
- Modify: `.github/workflows/ci.yml` (job `e2e`), `frontend/package.json` (script `e2e:circuit`), `frontend/README.md`, `README.md`
- Create: `docs/adr/0010-idempotence-etag-operations-longues.md`, `docs/adr/0024-journal-audit-chaine.md` ; Modify: `docs/adr/README.md`, `docs/PLAN-DIRECTEUR.md` (annexe F : ADR-0024 ; annexe I : version 0.5)

**Interfaces:**
- Consumes: tout l'incrément.
- `e2e-product-circuit.mjs` : contre la pile locale (Keycloak 8180, backend 8080 en profil `dev`, shell 3000, distant 3001), dans Chromium, quatre sessions successives : `dt` crée `E2E-<horodatage>`, saisit une définition complète, enregistre, soumet ; `dj` vise ; `porteur` vise ; `adm` publie ; puis le catalogue affiche le produit et l'historique liste les étapes. Sortie : une ligne ✔/✘ par étape, code de sortie non nul en cas d'échec.
- Job CI `e2e` (après `backend` et `frontend`) : `docker compose up -d --wait`, backend `./mvnw -B -pl core-platform spring-boot:run -Dspring-boot.run.profiles=dev` en arrière-plan avec attente de `/actuator/health` ou `/llms.txt`, builds et `rsbuild preview` des deux applications, Chromium, `pnpm e2e:circuit`.

- [ ] **Step 1: Write the check** — le script `e2e-product-circuit.mjs` et le job CI.
- [ ] **Step 2: Run to verify failure** — Run (pile locale démarrée, realm sans `porteur`) : `cd frontend && pnpm e2e:circuit` — Expected: FAIL à l'étape « porteur vise » (connexion impossible).
- [ ] **Step 3: Implement** l'utilisateur `porteur`, puis les ADR (0010 : `Idempotency-Key`, `ETag`/`If-Match`, opérations longues à venir ; 0024 : journal d'audit chaîné), la documentation et l'historique du plan.
- [ ] **Step 4: Run to verify pass** — Run: `docker compose -f infra/docker-compose/compose.yaml down -v && docker compose -f infra/docker-compose/compose.yaml up -d --wait && bash infra/docker-compose/smoke-test.sh && (cd frontend && pnpm e2e:circuit)` — Expected: smoke test OK ; toutes les étapes ✔.
- [ ] **Step 5: Commit** — `test(e2e): circuit produit de bout en bout ; docs: ADR 0010 et 0024`
