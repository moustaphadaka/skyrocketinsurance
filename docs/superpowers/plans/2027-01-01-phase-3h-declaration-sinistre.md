# Phase 3, incrément H : déclaration de sinistre et vérification automatique de garantie — plan d'implémentation

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Ouvrir la gestion des sinistres (§6). Un agent, un courtier ou un gestionnaire déclare un sinistre sur un contrat (premier avis, §6.1). La plateforme vérifie aussitôt la garantie et explique sa réponse (§6.2). Un dossier sans réserve est ouvert automatiquement ; sinon le gestionnaire ouvre le dossier ou refuse la prise en charge, avec un motif (§6.3, jusqu'à `OPEN` ou `REJECTED`).

**Architecture:**
- **Pack juridictionnel** (`referential`) : bloc facultatif `claimDeclaration` (délai légal de déclaration en jours ouvrés, et délai du vol).
- **Produit** (`product`) : le port `ProductOffers.coverageTerms` donne, pour une version publiée, la nature, les plafonds et les franchises de chaque garantie.
- **Contrat** (`policy`) : le gestionnaire sinistres (`CLAIMS_HANDLER`) lit les contrats.
- **Sinistres** (nouveau module `claims`, schéma `claims`) :
  - `ClaimNature` relie chaque nature de sinistre aux natures de garantie qui y répondent ;
  - `CoverageChecks` (Java pur) produit les six vérifications du §6.2 et la décision automatique ;
  - `Claims` déclare, vérifie, ouvre ou refuse ; tâche `CLAIM_COVERAGE_REVIEW`, événement `ClaimDeclared`, journal d'audit.
- **API** : contrat `claims.yaml`, contrôleur, client front.
- **Écrans** :
  - nouveau microfrontend `mfe-claims` (`/sinistres`) : liste, déclaration guidée, fiche sinistre avec la vérification et les décisions ;
  - lien « Déclarer un sinistre » sur la page Contrat.

**Tech Stack:** Java 25, Spring Boot 4.2, Spring Modulith, PostgreSQL 18 (RLS), Flyway, React 19, Module Federation 2 (Rsbuild), Vitest et MSW. Maven, pas Gradle.

**Spec:** `docs/PLAN-DIRECTEUR.md`
- §6.1 : canaux (agent, courtier, back-office) et informations de la déclaration ;
- §6.2 : vérification automatique de garantie, en six questions ;
- §6.3 : cycle de vie, de `DECLARED` à `COVERAGE_REVIEW`, puis `OPEN` ou `REJECTED` ;
- §4, fiche garantie : nature, plafonds et franchises ;
- §8, module `claims` (événement `claim.declared`) et microfrontend `mfe-claims` ;
- §10 : glossaire `claim`, `firstNoticeOfLoss` ;
- Code CIMA art. 12 : délai de déclaration d'au moins cinq jours ouvrés, deux jours ouvrés pour le vol ⚠️ ;
- ADR-0005 (pack), ADR-0006 (frise bi-temporelle), ADR-0016 (tâches), ADR-0045 (quittances).

## Global Constraints

**Déclaration**
- Rôles qui déclarent : `UNDERWRITER`, `BROKER`, `CLAIMS_HANDLER` et `TENANT_ADMIN`. Seul un contrat que l'acteur peut lire se déclare.
- Champs :
  - contrat (`policyId`) ;
  - `occurredAt` : instant UTC, ni futur ni antérieur au 1er janvier 2000 (400 sinon) ;
  - `place` (texte, 1 à 200 caractères), `latitude` et `longitude` facultatives (−90 à 90, −180 à 180) ;
  - `nature` ;
  - `circumstances` (1 à 4 000 caractères) ;
  - `policeReport` (texte facultatif, 100 caractères au plus) et `amicableReport` (booléen) ;
  - `driverName` (facultatif) ; `driverLicenceValid` et `usageAsDeclared` (booléens facultatifs) ;
  - `thirdParties` : 20 au plus, chacun `{ name?, plate?, insurer?, brownCard? }` ;
  - `victims` : 20 au plus, chacune `{ name, injured }` ;
  - `witnesses` : 20 au plus, chacun `{ name, phone? }`.
- Natures (`ClaimNature`) et natures de garantie qui y répondent :
  - `COLLISION` → `OWN_DAMAGE`, `LIABILITY` ;
  - `THEFT` → `THEFT` ; `FIRE` → `FIRE` ; `GLASS_BREAKAGE` → `GLASS_BREAKAGE` ; `WATER_DAMAGE` → `WATER_DAMAGE` ;
  - `NATURAL_EVENT` → `NATURAL_EVENTS` ; `ELECTRICAL_DAMAGE` → `ELECTRICAL_DAMAGE` ;
  - `BODILY_INJURY` → `LIABILITY`, `DRIVER_PERSONAL_ACCIDENT`, `PASSENGERS` ;
  - `BREAKDOWN` → `ASSISTANCE` ; `LEGAL_DISPUTE` → `LEGAL_DEFENCE` ; `OTHER` → `OTHER`.
- Numéro : `SIN-<année>-<6 chiffres>`, une suite par locataire et par année (comme `POL-`).

**Vérification automatique** (`CoverageChecks`, dans cet ordre)
- Résultat de chaque vérification : `PASSED`, `WARNING`, `FAILED` ou `NOT_APPLICABLE`. Chacune a une explication bilingue.
1. `IN_FORCE` :
   - lecture de la couverture au jour du sinistre, telle que connue à l'instant de la déclaration ;
   - `FAILED` si l'état ce jour-là n'est pas `IN_FORCE`, ou si `occurredAt` précède la prise d'effet (`startsAt`).
2. `PREMIUM_PAID` :
   - `WARNING` si une quittance `PREMIUM` non annulée, échue au plus tard le jour du sinistre, n'était pas payée avant `occurredAt` (impayée, ou payée après). L'explication cite son numéro ;
   - `PASSED` sinon.
3. `COVERAGE` :
   - garanties souscrites = garanties du prix figé du contrat, avec leur nature (`coverageTerms`) ;
   - `FAILED` si aucune ne répond à la nature du sinistre ;
   - `PASSED` sinon, avec les garanties concernées, leurs plafonds et leurs franchises.
4. `EXCLUSION` :
   - `WARNING` si `driverLicenceValid` ou `usageAsDeclared` vaut `false` ;
   - `NOT_APPLICABLE` si les deux sont absents ; `PASSED` sinon.
5. `DECLARATION_DELAY` :
   - `NOT_APPLICABLE` sans bloc `claimDeclaration` dans le pack du prix ;
   - sinon, on compte les jours ouvrés (du lundi au vendredi) après le jour du sinistre, jusqu'au jour de la déclaration inclus. `WARNING` au-delà de `workingDays`, ou de `theftWorkingDays` pour `THEFT` ; `PASSED` sinon.
6. `EARLY_CLAIM` :
   - `WARNING` si le sinistre survient moins de `skyrocket.claims.early-claim-days` jours (30 par défaut) après la prise d'effet ;
   - `PASSED` sinon.
- Décision :
  - aucun `FAILED` et aucun `WARNING` : ouverture automatique (`OPEN`) ;
  - sinon `COVERAGE_REVIEW`, avec une tâche `CLAIM_COVERAGE_REVIEW` « Garantie à vérifier » (file `CLAIMS_HANDLER`, 48 h).

**Cycle et décisions**
- États de la 3H : `DECLARED` (transitoire), `COVERAGE_REVIEW`, `OPEN`, `REJECTED`. Chaque passage s'inscrit à l'historique du sinistre (de, vers, quand, qui, motif).
- `openClaim` et `rejectClaim` : rôles `CLAIMS_HANDLER` et `TENANT_ADMIN`, sous `If-Match`, depuis `COVERAGE_REVIEW` seulement (409 sinon).
  - L'ouverture exige un motif (1 à 1 000 caractères) dès qu'une vérification est `FAILED`.
  - Le refus exige un code (`NOT_IN_FORCE`, `NOT_COVERED`, `LATE_DECLARATION`, `EXCLUSION`, `OTHER`) et un motif.
  - La décision ferme la tâche.
- Lecture :
  - `UNDERWRITER`, `CLAIMS_HANDLER` et `TENANT_ADMIN` voient les sinistres du locataire ;
  - un `BROKER` voit ceux qu'il a déclarés ; 404 pour les autres.
- Journal d'audit : `claim.declared`, `claim.opened`, `claim.rejected` (objet `CLAIM`). `ClaimDeclared` est publié à la déclaration.

## Review Focus

1. Sinistre survenu le jour de la prise d'effet, avant l'heure d'effet : `IN_FORCE` `FAILED`. Sinistre sur un contrat suspendu, résilié ou annulé à cette date : `FAILED`, même si le contrat est aujourd'hui en vigueur, et inversement (lecture datée). Tests dans la tâche 2 (règle) et la tâche 4 (service, avec la frise réelle).
2. Déclaration un vendredi pour un sinistre du jeudi de la semaine précédente (week-ends exclus) : le compte des jours ouvrés est exact et le vol utilise son propre délai. Pack sans `claimDeclaration` : `NOT_APPLICABLE`. Tests dans la tâche 2.
3. Nature à laquelle aucune garantie souscrite ne répond (vol sur un contrat RC seule) : `FAILED`, dossier en `COVERAGE_REVIEW`, ouverture possible seulement avec un motif. Tests dans les tâches 2 et 4.
4. Courtier qui lit ou déclare sur un contrat qu'il ne peut pas lire, ou qui lit le sinistre d'un autre : 404, sans fuite. Décision prise par un agent : 403 ; décision sur un dossier déjà ouvert : 409 ; `If-Match` périmé : 412. Tests dans la tâche 5.
5. Double envoi de la déclaration avec la même `Idempotency-Key` : un seul sinistre, une seule tâche. Tests dans la tâche 5.

---

### Task 1: Délai de déclaration du pack juridictionnel

**Files:**
- Modify: `backend/core-platform/src/main/java/com/skyrocket/core/referential/JurisdictionPack.java`, `referential/internal/JurisdictionPackReader.java`, `referential/JurisdictionPackController.java`
- Modify: `backend/core-platform/src/main/resources/jurisdiction-packs-dev/GN/2026.1.json`
- Modify: `contracts/openapi/platform.yaml`
- Test: `backend/core-platform/src/test/java/com/skyrocket/core/referential/JurisdictionPackReaderTest.java`, `JurisdictionPackApiTest.java`

**Interfaces:**
- Produces: `record ClaimDeclaration(int workingDays, int theftWorkingDays)` in `referential`; `Optional<ClaimDeclaration> JurisdictionPack.claimDeclaration()`; JSON `claimDeclaration: { "workingDays": 5, "theftWorkingDays": 2 }`, each an integer from 1 to 60.

- [ ] **Step 1: Write the failing tests**:
  - the reader reads the block (5 and 2) ;
  - an absent block gives `Optional.empty()` ;
  - 0, 61 or a missing field are rejected with the pointer `/claimDeclaration/workingDays` (or `/theftWorkingDays`), like the other blocks ;
  - the API returns `claimDeclaration` for GN 2026.1 and omits it for a pack without it.
- [ ] **Step 2: Run** `./mvnw -B -q test -pl core-platform -am -Dtest='JurisdictionPack*Test' -Dsurefire.failIfNoSpecifiedTests=false`. Expected: FAIL (unknown field).
- [ ] **Step 3: Implement**. Add the block to the reader, the record, the controller view and `platform.yaml` (schema `ClaimDeclaration`), and to the GN 2026.1 dev pack (5 and 2, CIMA art. 12, description « à valider par la Direction Juridique »).
- [ ] **Step 4: Run** the same tests plus `ContractConformanceTest`, and Spectral. Expected: PASS.
- [ ] **Step 5: Commit** `feat(referential): délai de déclaration des sinistres du pack (3H-T1)`.

### Task 2: Natures de sinistre et vérifications de garantie (Java pur)

**Files:**
- Create: `backend/core-platform/src/main/java/com/skyrocket/core/claims/package-info.java` (`@ApplicationModule(displayName = "Sinistres")`)
- Create: `claims/ClaimNature.java`, `claims/CheckCode.java`, `claims/CheckOutcome.java`, `claims/CoverageCheck.java`, `claims/CoverageChecks.java`
- Test: `backend/core-platform/src/test/java/com/skyrocket/core/claims/CoverageChecksTest.java`

**Interfaces:**
- Produces:
  - `enum ClaimNature { COLLISION, THEFT, FIRE, GLASS_BREAKAGE, WATER_DAMAGE, NATURAL_EVENT, ELECTRICAL_DAMAGE, BODILY_INJURY, BREAKDOWN, LEGAL_DISPUTE, OTHER; Set<String> coverageNatures(); LocalizedMessage label(); }` ;
  - `record CoverageCheck(CheckCode code, CheckOutcome outcome, LocalizedMessage message)` ;
  - `record CheckInput(ClaimNature nature, Instant occurredAt, Instant declaredAt, Instant policyStartsAt, String statusOnLossDay, List<DueInvoice> invoices, List<SubscribedCoverage> coverages, Optional<ClaimDeclaration> declaration, Boolean driverLicenceValid, Boolean usageAsDeclared, int earlyClaimDays)`, nested in `CoverageChecks`, with:
    - `record DueInvoice(String number, LocalDate dueDate, boolean cancelled, Instant paidAt)` ;
    - `record SubscribedCoverage(String code, LocalizedText name, String nature, List<String> limits, List<String> deductibles)`, where limits and deductibles are already formatted for display ;
  - `static List<CoverageCheck> CoverageChecks.evaluate(CheckInput input)` : the six checks, in the order of the Global Constraints ;
  - `static boolean CoverageChecks.automatic(List<CoverageCheck> checks)` : true when there is no `FAILED` and no `WARNING` ;
  - `static int CoverageChecks.workingDaysBetween(LocalDate occurred, LocalDate declared)` : working days after `occurred`, up to `declared` inclusive, Monday to Friday.

- [ ] **Step 1: Write the failing tests** (`CoverageChecksTest`), one per rule of the Global Constraints and per Review Focus item 1–3. Include :
  - before the start time on the start day ;
  - statuses `SUSPENDED`, `CANCELLED` and `VOID` ;
  - an instalment paid after `occurredAt`, a cancelled instalment ignored, an instalment due after the loss ignored ;
  - theft on a policy with RC only ;
  - collision answered by `OWN_DAMAGE` ;
  - `workingDaysBetween(jeudi 2027-01-07, vendredi 2027-01-15) == 6` and `workingDaysBetween(vendredi, lundi suivant) == 1` ;
  - theft against the 2-day limit ; no pack block ;
  - early claim at 29 and at 30 days ;
  - `automatic` true only when everything is `PASSED` or `NOT_APPLICABLE`.
- [ ] **Step 2: Run** `-Dtest=CoverageChecksTest`. Expected: FAIL (classes missing).
- [ ] **Step 3: Implement** in pure Java (no Spring). Messages are bilingual and cite the date, the invoice number, the coverage names and the delay (« Déclaration tardive : 6 jours ouvrés pour un délai de 5. »).
- [ ] **Step 4: Run** `-Dtest=CoverageChecksTest,ModularityTest`. Expected: PASS.
- [ ] **Step 5: Commit** `feat(claims): natures de sinistre et vérifications de garantie (3H-T2)`.

### Task 3: Garanties d'une version publiée et lecture des contrats par le gestionnaire

**Files:**
- Modify: `backend/core-platform/src/main/java/com/skyrocket/core/product/ProductOffers.java`, `product/studio/StudioProductOffers.java`
- Create: `product/CoverageTerm.java`
- Modify: `policy/PolicyService.java` (`READERS`)
- Test: `product/ProductOffersTest.java`, `policy/PolicyApiTest.java` (or the test that already covers the readers)

**Interfaces:**
- Produces:
  - `List<CoverageTerm> ProductOffers.coverageTerms(String code, String version)` ;
  - `record CoverageTerm(String code, LocalizedText name, String nature, List<String> limits, List<String> deductibles)` : limits and deductibles formatted in French (for example « 5 000 000 GNF par sinistre », « 10 % du sinistre, minimum 50 000 GNF »), in the definition's order ;
  - `PolicyService.READERS` includes `CLAIMS_HANDLER`.

- [ ] **Step 1: Write the failing tests**:
  - the dev AUTO version returns its coverages with nature `LIABILITY`, `OWN_DAMAGE`… and formatted limits and deductibles ;
  - an unknown version → 404, like `commissions` ;
  - user `sinistres` (`CLAIMS_HANDLER`) reads a policy (200), its coverage at a date and its invoices ; it still cannot act on it (403 on a management action).
- [ ] **Step 2: Run**. Expected: FAIL.
- [ ] **Step 3: Implement**. The formatting lives in `StudioProductOffers` (reads `Limit` and `Deductible`).
- [ ] **Step 4: Run** `-Dtest='ProductOffersTest,Policy*ApiTest,ModularityTest'`. Expected: PASS.
- [ ] **Step 5: Commit** `feat(product,policy): garanties d'une version publiée, lecture des contrats par le gestionnaire sinistres (3H-T3)`.

### Task 4: Déclaration, vérification et décisions (schéma et service)

**Files:**
- Create: `backend/core-platform/src/main/resources/db/migration/claims/V2027_01_01_1100__sinistres.sql`
- Create: `backend/core-platform/src/main/resources/db/migration/task/V2027_01_01_1105__garantie_a_verifier.sql`
- Modify: `task/TaskKind.java` (`CLAIM_COVERAGE_REVIEW`, 48 h, « ouvrir le dossier ou refuser la prise en charge dans les sinistres »)
- Create: `claims/Claim.java`, `claims/ClaimStatus.java`, `claims/ClaimDeclarationInput.java`, `claims/ClaimTransition.java`, `claims/RejectionReason.java`, `claims/ClaimDeclared.java`, `claims/ClaimRepository.java`, `claims/Claims.java`, `claims/ClaimsProperties.java`
- Modify: the Flyway schema list if it enumerates schemas, the test that lists the RLS tables, and `db/migration/referential/...glossaire` (terms `claim`, `firstNoticeOfLoss`, if missing)
- Test: `claims/ClaimsTest.java`

**Interfaces:**
- Consumes:
  - `PolicyService.find(actor, id)` (access to the policy), `PolicyLifecycle.coverage(actor, id, day, asOf)` ;
  - `Invoices.forSubject("POLICY", id)`, `ProductOffers.coverageTerms`, `JurisdictionPacks` (pack of the frozen price) ;
  - `Tasks` (opening and closing), `AuditTrail`.
- Produces:
  - table `claims.claim` : number, policy, party, product, version, nature, `occurred_at`, `declared_at`, `declared_by`, place, coordinates, circumstances, reports, driver, parties as `jsonb`, status, checks as `jsonb`, decision, version ; RLS ;
  - table `claims.claim_transition` ;
  - `Claim Claims.declare(Actor, ClaimDeclarationInput)` : 400 with a pointer per field ; 404 for a policy the actor cannot read ;
  - `Claim Claims.open(Actor, UUID id, long ifMatch, String reason)` and `Claim Claims.reject(Actor, UUID id, long ifMatch, RejectionReason reason, String motive)` ;
  - `Claim Claims.find(Actor, UUID)` and `Page Claims.list(Actor, ClaimStatus status, UUID policyId, String number, limit, cursor)`, with the same pagination as the policies list ;
  - `List<ClaimTransition> Claims.history(Actor, UUID)`.
  - Claims are read with the same scope as the Global Constraints. `skyrocket.claims.early-claim-days` defaults to 30.

- [ ] **Step 1: Write the failing tests** (`ClaimsTest`, real database, fixtures of `BillingFixtures`). Cover :
  - a collision today on a policy issued 40 days ago (dates moved with the ledger fixtures) → `OPEN`, no task ;
  - a collision the day after issuance → `EARLY_CLAIM` `WARNING`, `COVERAGE_REVIEW`, one `CLAIM_COVERAGE_REVIEW` task ;
  - theft on an RC-only policy → `COVERAGE` `FAILED` ;
  - a loss during a suspension, declared after reinstatement → `IN_FORCE` `FAILED` ;
  - an unpaid overdue instalment → `PREMIUM_PAID` `WARNING` ;
  - opening without a reason when a check failed → 400 `/reason` ; opening with a reason → `OPEN`, task closed, transition recorded, audit `claim.opened` ;
  - rejection → `REJECTED` ; a decision from `OPEN` → 409 ; a stale version → 412 ;
  - an `UNDERWRITER` decision → 403 ;
  - a future `occurredAt` → 400 ;
  - numbering `SIN-<year>-000001` then `000002` ;
  - `ClaimDeclared` published once.
- [ ] **Step 2: Run** `-Dtest=ClaimsTest`. Expected: FAIL.
- [ ] **Step 3: Implement** the migrations (RLS as in `billing`, grants to `${appUser}`), the repository and the service. The task constraint migration repeats the full list plus `CLAIM_COVERAGE_REVIEW`.
- [ ] **Step 4: Run** `-Dtest='ClaimsTest,CoverageChecksTest,ModularityTest,Rls*Test,TaskServiceTest'`. Expected: PASS.
- [ ] **Step 5: Commit** `feat(claims): déclaration de sinistre, vérification et décisions (3H-T4)`.

### Task 5: API des sinistres et client front

**Files:**
- Create: `contracts/openapi/claims.yaml` (tag `claims`)
- Create: `claims/ClaimController.java`, `claims/ClaimViews.java`
- Modify: `contracts/openapi/task.yaml` (kind `CLAIM_COVERAGE_REVIEW`), the contract list of `ContractConformanceTest` if it enumerates files, `frontend/packages/api-client` (generated types, methods, exports, tests)
- Test: `claims/ClaimApiTest.java`, `frontend/packages/api-client/src/client.test.ts`

**Interfaces:**
- Produces (operationId = controller method name) :
  - `POST /api/v1/claims` `declareClaim` (`Idempotency-Key` required) → 201 `Claim`, `Location` ;
  - `GET /api/v1/claims` `listClaims` (`status`, `policyId`, `number`, `limit`, `cursor`) → `ClaimPage` ;
  - `GET /api/v1/claims/{id}` `getClaim` → `Claim` with `ETag` ;
  - `POST /api/v1/claims/{id}/opening` `openClaim` `{ reason? }` (`If-Match`) → `Claim` ;
  - `POST /api/v1/claims/{id}/rejection` `rejectClaim` `{ reason, motive }` (`If-Match`) → `Claim` ;
  - `Claim` carries :
    - number, status ;
    - policy `{ id, number }`, party `{ id, name }`, product ;
    - nature, `occurredAt`, `declaredAt`, `declaredBy`, place, coordinates ;
    - circumstances, reports, driver, `thirdParties`, `victims`, `witnesses` ;
    - `checks [{ code, outcome, message }]`, `decision { reason?, motive?, decidedBy, decidedAt }?`, `history [{ from?, to, at, by, reason? }]` ;
    - `_links` : `self`, `policy`, plus `open` and `reject` only while the actor can decide.
  - Client : `declareClaim(input, idempotencyKey)`, `listClaims(query)`, `getClaim(id)`, `openClaim(id, version, body)`, `rejectClaim(id, version, body)`, with the types `Claim`, `ClaimPage`, `ClaimDeclarationInput`, `ClaimCheck`, `ClaimQuery`.

- [ ] **Step 1: Write the failing tests** (`ClaimApiTest`) : Review Focus items 4 and 5, 201 with `Location`, the links by role, and 400 problems with pointers. Client tests : one per method (MSW).
- [ ] **Step 2: Run**. Expected: FAIL.
- [ ] **Step 3: Implement** the contract (Spectral clean), the controller and the views. Then regenerate the client (`pnpm --filter @skyrocket/api-client generate`) and add the methods.
- [ ] **Step 4: Run** `-Dtest='ClaimApiTest,ContractConformanceTest,ModularityTest'`, the api-client tests, `check-generated` and Spectral. Expected: PASS.
- [ ] **Step 5: Commit** `feat(claims): API des sinistres et client front (3H-T5)`.

### Task 6: Microfrontend des sinistres et liste

**Files:**
- Create: `frontend/apps/mfe-claims/` (copy the structure of `mfe-docai-review` : `package.json` `@skyrocket/mfe-claims`, `rsbuild.config.ts` (name `mfe_claims`, exposes `./App`, next free dev port), `tsconfig.json`, `vitest.config.ts`, `src/index.ts`, `bootstrap.tsx`, `App.tsx`, `api.tsx`, `i18n.ts`, `claims.css`, `ClaimsPage.tsx`, tests)
- Modify: every wiring point of `mfe-docai-review` : `apps/shell/rsbuild.config.ts`, `src/remotes.ts`, `src/federated-remotes.ts` (+ test), `src/navigation.ts` (+ test), `src/i18n.ts`, `src/shell.test.tsx`, `scripts/browser-support.mjs`, `scripts/check-bundle-budget.mjs` (budget 250 Ko), `scripts/e2e-*.mjs` that start the remotes, `.github/workflows/ci.yml`, `frontend/README.md`
- Test: `frontend/apps/mfe-claims/src/claims.test.tsx`, shell tests

**Interfaces:**
- Produces:
  - route `/sinistres` in the shell, entry « Sinistres » for `UNDERWRITER`, `BROKER`, `CLAIMS_HANDLER` and `TENANT_ADMIN` ;
  - `ClaimsPage` : PageHeader « Sinistres », « Déclarer un sinistre » button (link `/sinistres/declaration`), status filter (« Tous », « Garantie à vérifier », « Ouverts », « Refusés ») ;
  - table aria-label « Sinistres » with columns Numéro (link), Contrat, Assuré, Nature, Survenu le, État ; empty message « Aucun sinistre. ».

- [ ] **Step 1: Write the failing tests** : the list and its filter (MSW on `listClaims`) ; the shell shows « Sinistres » for the four roles only and loads the `mfe_claims` remote.
- [ ] **Step 2: Run** `pnpm -s vitest run` in `apps/mfe-claims` and `apps/shell`. Expected: FAIL.
- [ ] **Step 3: Implement**.
- [ ] **Step 4: Run** `pnpm verify` and the budget. Expected: PASS.
- [ ] **Step 5: Commit** `feat(mfe-claims): microfrontend des sinistres et liste (3H-T6)`.

### Task 7: Déclaration guidée, fiche sinistre et décisions

**Files:**
- Create: `frontend/apps/mfe-claims/src/DeclarationPage.tsx`, `ClaimPage.tsx`, `CoverageChecksPanel.tsx`, `DecisionPanel.tsx`, tests
- Modify: `frontend/apps/mfe-subscription/src/policies/PolicyPage.tsx` (link « Déclarer un sinistre » → `/sinistres/declaration?policy=<id>` for the four roles, while the policy is not `VOID`), i18n
- Test: `frontend/apps/mfe-claims/src/declaration.test.tsx`, `claim.test.tsx`, `mfe-subscription` policy test

**Interfaces:**
- Produces:
  - `/sinistres/declaration` : contract search by number (`listPolicies`, or the contract preselected by `?policy=`) ; « Date et heure du sinistre » (`datetime-local`, converted to UTC) ; « Lieu » ; « Nature » (select with the labels of `ClaimNature`) ; « Circonstances » ; « Procès-verbal » ; « Constat amiable » ; « Conducteur », « Permis valide », « Usage conforme » (Oui / Non / Inconnu) ; repeatable lists « Tiers impliqués », « Victimes », « Témoins ». « Déclarer » sends with an `Idempotency-Key` kept for the form, then navigates to the claim page. 400 errors are shown under their fields ;
  - `/sinistres/:id` : heading « Sinistre SIN-… », status, link to the contract ;
    - section « Vérification de la garantie » : list aria-label « Vérifications », one item per check with its label, outcome (« Conforme », « À vérifier », « Non conforme », « Sans objet ») and message ;
    - section « Déclaration » ; section « Historique » ;
  - `DecisionPanel` (when the links `open` or `reject` are present) : « Ouvrir le dossier » (motif, required when a check is « Non conforme ») and « Refuser la prise en charge » (code and motif). It sends with `If-Match`, rereads on 412 and shows a message.

- [ ] **Step 1: Write the failing tests** : the declaration (fields, conversion to UTC, 400 under the field, one `Idempotency-Key` on retry) ; the claim page (checks, history, decisions, required motif, 412) ; the link on the policy page.
- [ ] **Step 2: Run**. Expected: FAIL.
- [ ] **Step 3: Implement**.
- [ ] **Step 4: Run** `pnpm verify` and the budget. Expected: PASS.
- [ ] **Step 5: Commit** `feat(mfe-claims): déclaration guidée, fiche sinistre et décisions (3H-T7)`.

### Task 8: Parcours, ADR-0051 et documentation

**Files:**
- Modify: `frontend/scripts/e2e-subscription.mjs`
- Create: `docs/adr/0051-declaration-sinistre.md`
- Modify: `docs/adr/README.md`, `docs/ETAT-AVANCEMENT.md`, `docs/PLAN-DIRECTEUR.md` (history 0.38), `infra/docker-compose/README.md` (user `sinistres`)

- [ ] **Step 1: Write the failing test** : in `e2e-subscription.mjs`, after the policy is issued :
  - the agent clicks « Déclarer un sinistre » and declares a collision today ;
  - the claim page shows « Sinistre SIN- », « Garantie à vérifier » and the early-claim check « À vérifier » ;
  - user `sinistres` logs in, opens the claim from « Sinistres » and opens it with a motif : status « Ouvert » and the history shows the decision.
- [ ] **Step 2: Run** all the journeys on the reset local stack (no Maven during the journeys). Expected: PASS, no other journey regresses.
- [ ] **Step 3: Write** :
  - ADR-0051 : module and states, the six checks and their outcomes, automatic opening, manual decision with motif ;
  - out of scope : client portal, link and WhatsApp, MCP tool and Arazzo workflow, documents and photos, exposure lines and reserves, expertise, settlements, recoveries, fraud score, event grouping, holidays in the working-day count ;
  - progress report (3H line ; the claims deliverable stays partial), plan history.
- [ ] **Step 4: Run** `cd backend && ./mvnw -B -q verify -pl core-platform -am`, `cd frontend && pnpm verify`, the budget, `check-generated` and Spectral. Expected: all green.
- [ ] **Step 5: Commit** `docs: ADR-0051 déclaration de sinistre, parcours et état d'avancement (3H-T8)`.
