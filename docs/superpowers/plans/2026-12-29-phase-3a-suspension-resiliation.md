# Phase 3, incrément A : transactions du contrat, suspension et résiliation — plan d'implémentation

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Gérer le contrat comme une suite de transactions immuables à versions bi-temporelles, et livrer les trois premières transactions de gestion : suspension, remise en vigueur et résiliation (avec simulation et ristourne au prorata).

**Architecture:** Le module `policy` garde l'en-tête du contrat et ajoute deux tables : `policy.transaction` (journal en ajout seul) et `policy.version` (état du contrat sur une période de dates d'effet, `valid`, tel que connu sur une période d'enregistrement, `recorded`). Une contrainte d'exclusion interdit deux versions qui se chevauchent à la fois en date d'effet et en enregistrement. L'état du contrat n'est plus une colonne : il se lit dans les versions, à une date d'effet et à un instant de connaissance. Le calcul des segments, des transitions et de la ristourne est fait par du Java pur (`PolicyTimeline`). Le service les applique dans la transaction de la base, révoque l'attestation à la date d'effet (révocation programmée), en émet une nouvelle à la remise en vigueur, produit l'avenant en PDF et journalise.

**Tech Stack:** Java 25, Spring Boot 4.2, PostgreSQL 18 (`daterange`, `tstzrange`, `btree_gist`, contrainte d'exclusion), Flyway, React 19, Vitest et MSW, Arazzo (exécuteur `tools/arazzo`).

**Spec:** `docs/PLAN-DIRECTEUR.md` §5.6 (cycle de vie, transactions immuables, simulation), §5.9 (révocation de l'attestation), §3.4 et §3.5 (droits, résiliation à l'initiative de l'assureur sous délégation), §10 et décision n°7 (contrats bi-temporels), ligne `policy` du §8.2 (événements `policy.cancelled`) ; ADR-0006 à rédiger.

## Global Constraints

- Transactions immuables : `policy.transaction` n'accorde que `select, insert` à l'utilisateur applicatif ; `policy.version` n'accorde la mise à jour que de la colonne `recorded` (une version est close, jamais modifiée).
- Types de transaction : `NEW_BUSINESS`, `SUSPENSION`, `REINSTATEMENT`, `CANCELLATION`. États d'une version : `IN_FORCE`, `SUSPENDED`, `CANCELLED`. `EXPIRED` n'est jamais stocké (aucune version à la date lue, après le terme).
- Motifs de suspension : `VEHICLE_IMMOBILISED` (demande de l'assuré), `UNPAID_PREMIUM` (initiative de l'assureur).
- Motifs de résiliation : `INSURED_REQUEST`, `VEHICLE_SOLD`, `DEATH` (initiative de l'assuré ou de ses ayants droit), `NON_PAYMENT`, `AFTER_CLAIM`, `AGGRAVATION_REFUSED` (initiative de l'assureur).
- Initiative de l'assureur : la délégation de l'acteur doit avoir le pouvoir `CANCEL` (`PermissionAction.CANCEL`), sinon 403. Rôles autorisés : `UNDERWRITER`, `TENANT_ADMIN`.
- Date d'effet : au plus tôt aujourd'hui (pas de rétroactivité à ce lot), au plus tard le dernier jour couvert ; 422 sinon.
- Ristourne de résiliation : prime nette × jours non courus (de la date d'effet au dernier jour couvert, inclus) ÷ jours de la période, arrondie au franc inférieur ; 0 pour `NON_PAYMENT` ; ni taxes ni accessoires remboursés (à valider par la DJ et la Finance ⚠️).
- Risque des opérations pour les agents IA : simulation `read`, suspension, remise en vigueur et résiliation `high`.
- Date d'effet à minuit UTC (comme les attestations). Montants avec leur devise.
- Français pour les textes, anglais en second message (`LocalizedMessage`).
- Maven, pas Gradle.

## Review Focus

1. Deux résiliations concurrentes du même contrat (même `If-Match`) : l'une passe, l'autre reçoit 412 ; jamais deux versions courantes qui se chevauchent (contrainte d'exclusion). Test : tâches 2 et 3.
2. Une résiliation à date future laisse l'attestation `VALID` jusqu'à la veille et `REVOKED` à partir de la date d'effet, sur la page publique. Test : tâche 3.
3. La couverture lue « telle que connue » à un instant antérieur à l'enregistrement de la résiliation reste `IN_FORCE` à une date postérieure à l'effet (lecture bi-temporelle). Test : tâche 2.
4. Un motif à l'initiative de l'assureur, demandé par un agent sans pouvoir `CANCEL`, est refusé (403) ; un motif de l'assuré passe. Test : tâche 3.
5. Ristourne jamais négative ni supérieure à la prime nette ; `NON_PAYMENT` → 0 ; date d'effet passée ou après le terme → 422. Test : tâche 1.

---

### Task 1: Frise du contrat (domaine pur)

**Files:**
- Create: `backend/core-platform/src/main/java/com/skyrocket/core/policy/PolicyTimeline.java`, `PolicyTransactionType.java`, `CancellationReason.java`, `SuspensionReason.java`, `Segment` (record dans `PolicyTimeline`), `Refund.java`
- Modify: `PolicyStatus.java` (ajout `SUSPENDED`, `CANCELLED`)
- Test: `backend/core-platform/src/test/java/com/skyrocket/core/policy/PolicyTimelineTest.java`

**Interfaces:**
- Produces: `record Segment(PolicyStatus status, LocalDate from, LocalDate toExclusive)` (`toExclusive` nul = sans fin) ; `PolicyTimeline.statusOn(List<Segment>, LocalDate on, LocalDate endsOn) -> PolicyStatus` (`EXPIRED` sans segment après le terme) ; `PolicyTimeline.suspend(List<Segment>, LocalDate from, LocalDate endsOn) -> List<Segment>` ; `reinstate(List<Segment>, LocalDate from, LocalDate endsOn, boolean extendTerm) -> Reinstated(List<Segment> segments, LocalDate endsOn)` ; `cancel(List<Segment>, LocalDate from) -> List<Segment>` ; `Refund.cancellation(BigDecimal netPremium, String currency, LocalDate termStart, LocalDate endsOn, LocalDate effectiveOn, CancellationReason) -> Refund(amount, currency, unexpiredDays, termDays)` ; `CancellationReason.insurerInitiated()`, `SuspensionReason.insurerInitiated()`.

- [ ] **Step 1: Write the failing tests** — `suspendre_coupe_la_periode_en_vigueur` (IN_FORCE [1/1, 1/1 an+1) suspendu le 1/3 → IN_FORCE [1/1,1/3) + SUSPENDED [1/3, fin+1)), `remettre_en_vigueur_avec_report_decale_le_terme` (suspendu 10 jours, report → `endsOn` + 10 j), `remettre_en_vigueur_sans_report_garde_le_terme`, `resilier_rend_le_contrat_resilie_sans_fin` (CANCELLED [D, null) ; `statusOn` un an après → CANCELLED), `apres_le_terme_le_contrat_se_lit_expire`, `transitions_refusees` (suspendre un contrat suspendu ou résilié, remettre en vigueur un contrat en vigueur, résilier un contrat résilié → `BusinessException` `POLICY_TRANSITION_NOT_ALLOWED` 409), `ristourne_au_prorata_des_jours_non_courus` (365 j, prime nette 365 000, effet au 101ᵉ jour → 265 000), `ristourne_nulle_pour_non_paiement`, `ristourne_bornee` (effet au premier jour → prime nette entière ; dernier jour → 1 jour).
- [ ] **Step 2: Run** `./mvnw -B -q -pl core-platform test -Dtest=PolicyTimelineTest -Dsurefire.failIfNoSpecifiedTests=false` — Expected: échec de compilation (classes absentes).
- [ ] **Step 3: Implement** — les fonctions rendent de nouvelles listes triées ; le segment coupé garde son état jusqu'à la date d'effet. `SUSPENDED` est borné au terme (`endsOn + 1`), `CANCELLED` est sans fin. La division est faite en `BigDecimal` avec `RoundingMode.DOWN`.
- [ ] **Step 4: Run** the same command — Expected: PASS.
- [ ] **Step 5: Commit** `feat(policy): frise du contrat, transitions et ristourne (3A-T1)`

### Task 2: Transactions et versions bi-temporelles (persistance)

**Files:**
- Create: `backend/core-platform/src/main/resources/db/migration/policy/V2026_12_29_1500__transactions_versions.sql`, `policy/PolicyTransaction.java`, `policy/PolicyLedger.java` (dépôt JDBC des transactions et des versions)
- Modify: `PolicyRepository.java` (état lu dans les versions à la date donnée ; colonne `status` supprimée), `PolicyService.bind` (transaction `NEW_BUSINESS` et version `IN_FORCE`), `Policy.java`
- Test: `backend/core-platform/src/test/java/com/skyrocket/core/policy/PolicyLedgerIT.java` (ou le nom des tests d'intégration du module)

**Interfaces:**
- Consumes: `Segment`, `PolicyStatus` (tâche 1).
- Produces: table `policy.transaction (id, tenant_id, policy_id, sequence, type, effective_on, recorded_at, recorded_by, reason, note, refund, currency, details jsonb, document_id)` ; table `policy.version (id, tenant_id, policy_id, transaction_id, status, valid daterange, recorded tstzrange)` avec `exclude using gist (tenant_id with =, policy_id with =, valid with &&, recorded with &&)` ; `PolicyLedger.currentSegments(UUID policyId) -> List<Segment>` ; `PolicyLedger.segmentsAsOf(UUID policyId, Instant asOf)` ; `PolicyLedger.record(Policy, PolicyTransaction, List<Segment> next, Instant now)` (clôt les versions courantes changées, insère les nouvelles) ; `PolicyLedger.transactions(UUID policyId) -> List<PolicyTransaction>`.

- [ ] **Step 1: Write the failing tests** — `l_emission_ouvre_la_premiere_transaction_et_version` ; `la_migration_reprend_les_contrats_emis` (contrat inséré avant la migration : transaction `NEW_BUSINESS` n°1 et version `IN_FORCE`) ; `deux_versions_courantes_qui_se_chevauchent_sont_refusees` (insertion directe → violation d'exclusion) ; `la_couverture_telle_que_connue_avant_la_resiliation_reste_en_vigueur` (Review Focus n°3) ; `une_transaction_ne_se_modifie_pas` (UPDATE par l'utilisateur applicatif → refus de droit).
- [ ] **Step 2: Run** the module's integration tests for the class — Expected: FAIL (tables absentes).
- [ ] **Step 3: Implement** — migration : `create extension if not exists btree_gist with schema public`, tables, RLS et droits comme `policy.policy`, reprise des contrats existants (transaction n°1 à `issued_at`, version `[starts_at::date, ends_on + 1)`), suppression de `policy.status`. `PolicyLedger.record` ferme `recorded` à `now` pour chaque version courante qui n'est pas reprise telle quelle.
- [ ] **Step 4: Run** — Expected: PASS, et `PolicyServiceTest`/tests existants du module verts.
- [ ] **Step 5: Commit** `feat(policy): transactions immuables et versions bi-temporelles (3A-T2)`

### Task 3: Service de gestion : simulation, résiliation, suspension, remise en vigueur

**Files:**
- Create: `policy/PolicyLifecycle.java` (service), `policy/CancellationSimulation.java`, événements `PolicyCancelled`, `PolicySuspended`, `PolicyReinstated`
- Modify: `attestation/Attestations.java` et `Attestation.java` (révocation programmée : `revokeFrom(Actor, UUID policyId, Instant effective, String reason)` ; `status(now)` ne rend `REVOKED` qu'à partir de `revokedAt`), `policy/PolicyDocuments.java` (avenant PDF : numéro, type, date d'effet, motif, ristourne)
- Test: `policy/PolicyLifecycleTest.java` (intégration), `attestation/AttestationTest.java`

**Interfaces:**
- Consumes: tâches 1 et 2 ; `PermissionService.check(..., PermissionAction.CANCEL, ...)`.
- Produces: `PolicyLifecycle.simulateCancellation(Actor, UUID policyId, LocalDate effectiveOn, CancellationReason) -> CancellationSimulation(effectiveOn, reason, refund, attestationRevokedFrom, statusAfter)` ; `cancel(Actor, UUID, LongConsumer ifMatch, LocalDate, CancellationReason, String note) -> Policy` ; `suspend(Actor, UUID, LongConsumer, LocalDate, SuspensionReason, String note) -> Policy` ; `reinstate(Actor, UUID, LongConsumer, LocalDate, boolean extendTerm) -> Policy` ; journal `policy.cancelled`, `policy.suspended`, `policy.reinstated`.

- [ ] **Step 1: Write the failing tests** — `la_simulation_ne_change_rien` (aucune transaction, ristourne calculée) ; `resilier_a_date_future_revoque_l_attestation_a_cette_date` (Review Focus n°2 : `status` à la veille `VALID`, au jour `REVOKED`) ; `resilier_produit_l_avenant_et_la_transaction` ; `motif_de_l_assureur_sans_pouvoir_de_resiliation_refuse` (Review Focus n°4) ; `suspendre_puis_remettre_en_vigueur_emet_une_nouvelle_attestation` ; `if_match_perime_refuse_412` (Review Focus n°1) ; `courtier_refuse_403`.
- [ ] **Step 2: Run** — Expected: FAIL.
- [ ] **Step 3: Implement** — chaque action : rôles, contrat, transition (tâche 1), `If-Match` sur `policy.version`, délégation si motif de l'assureur, transaction et versions (tâche 2), attestation (révoquée à minuit UTC de la date d'effet ; nouvelle attestation de la date de remise en vigueur au nouveau terme), avenant PDF, journal d'audit, événement.
- [ ] **Step 4: Run** — Expected: PASS ; tests `attestation` verts.
- [ ] **Step 5: Commit** `feat(policy): résiliation simulée, suspension et remise en vigueur (3A-T3)`

### Task 4: Contrat d'API, contrôleur et client front

**Files:**
- Modify: `contracts/openapi/policy.yaml`, `policy/PolicyController.java`, `policy/PolicyViews.java` (gabarits HAL-FORMS `cancel`, `suspend`, `reinstate` selon l'acteur et l'état), `frontend/packages/api-client/src/generated/policy.ts` (régénéré)
- Test: `policy/PolicyControllerTest.java`, `ContractConformanceTest` (inchangé, doit rester vert)

**Interfaces:**
- Produces: `GET /api/v1/policies/{id}/transactions` (`listPolicyTransactions`, read) ; `GET /api/v1/policies/{id}/coverage?on=&asOf=` (`getPolicyCoverage`, read) ; `POST /api/v1/policies/{id}/cancellation-simulations` (`simulatePolicyCancellation`, read) ; `POST /api/v1/policies/{id}/cancellations` (`cancelPolicy`, high, `Idempotency-Key`, `If-Match`) ; `POST /api/v1/policies/{id}/suspensions` (`suspendPolicy`, high) ; `POST /api/v1/policies/{id}/reinstatements` (`reinstatePolicy`, high) ; `PolicyStatus` du contrat élargi à `SUSPENDED`, `CANCELLED`.

- [ ] **Step 1: Write the failing tests** — MockMvc : chaque opération avec sa réponse, 412 sans `If-Match` à jour, 422 pour une date passée, 403 pour le courtier, gabarits présents ou absents selon l'état.
- [ ] **Step 2: Run** — Expected: FAIL (404).
- [ ] **Step 3: Implement** — contrat d'abord (Spectral vert), contrôleur, vues, puis `pnpm --filter @skyrocket/api-client generate`.
- [ ] **Step 4: Run** the tests, `cd tools/spectral && npm test`, `check-generated` — Expected: PASS.
- [ ] **Step 5: Commit** `feat(policy): API de gestion du contrat (3A-T4)`

### Task 5: Écrans : journal du contrat et actions de gestion

**Files:**
- Modify: page Contrat de `frontend/apps/mfe-subscription` (section « Historique du contrat » et panneau « Gestion du contrat » : Suspendre, Remettre en vigueur, Résilier avec « Simuler » puis « Confirmer la résiliation ») ; libellés d'état dans `mfe-subscription` et `mfe-customer-portal` (« Suspendu », « Résilié »)
- Test: tests Vitest de la page Contrat et de l'espace client

**Interfaces:**
- Consumes: client généré (tâche 4).

- [ ] **Step 1: Write the failing tests** — la simulation affiche la ristourne et la date de révocation sans rien changer ; la confirmation envoie `If-Match` et `Idempotency-Key` puis affiche « Résilié à compter du … » ; les actions n'apparaissent que si le gabarit HAL-FORMS est présent ; le journal liste les transactions avec leurs avenants ; l'espace client affiche « Résilié ».
- [ ] **Step 2: Run** `pnpm -s nx run @skyrocket/mfe-subscription:test` — Expected: FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run** `pnpm verify` — Expected: PASS.
- [ ] **Step 5: Commit** `feat(subscription): historique et gestion du contrat (3A-T5)`

### Task 6: Workflow Arazzo de gestion, parcours, ADR-0006 et docs

**Files:**
- Create: `contracts/arazzo/gestion-contrat.arazzo.yaml` (`suspendreContrat`, `remettreEnVigueur`, `resilierContrat` avec simulation puis résiliation), `docs/adr/0006-contrats-bi-temporels.md`
- Modify: `frontend/scripts/e2e-arazzo.mjs` (sur le contrat émis : suspension, remise en vigueur avec report, simulation et résiliation `VEHICLE_SOLD` ; attestation `REVOKED` sur la page publique ; couverture « telle que connue » avant la résiliation encore `IN_FORCE`), `docs/adr/README.md`, `contracts/README.md`, `frontend/README.md`, `docs/PLAN-DIRECTEUR.md` (0.31), `docs/ETAT-AVANCEMENT.md`, `llms.txt` (« À venir »)

- [ ] **Step 1:** Document Arazzo ; `cd tools/spectral && npm run -s lint:arazzo` et `cd tools/arazzo && npm run -s check` — Expected: OK.
- [ ] **Step 2:** Parcours ; `pnpm -s e2e:arazzo` sur la pile locale — Expected: toutes les étapes ✔.
- [ ] **Step 3:** ADR-0006 et docs ; site de documentation — Expected: se génère.
- [ ] **Step 4: Commit** `test(e2e): gestion du contrat ; docs: ADR-0006 (3A-T6)`

## Closing checks

- `cd backend && ./mvnw -B -q verify` → exit 0
- Spectral (`npm test`, `lint:arazzo`), `tools/arazzo` (`npm test`, `check`), `check-generated` → OK
- `cd frontend && pnpm verify && pnpm budget` → exit 0
- `e2e:arazzo` sur la pile locale → tous ✔ ; chaîne complète en CI
- Site de documentation → se génère

## Reportés (hors de cet incrément)

- Annulation (erreur d'émission, nullité) et duplicata ; avenants tarifés (changement de véhicule, de formule, de garanties) : incrément 3B.
- Remboursement effectif de la ristourne et quittance de ristourne (quittancement, 3C) ; écritures Odoo.
- Résiliation rétroactive ; préavis et délai de grâce du pack ; procédure de non-paiement (mise en demeure, suspension automatique).
- Demande de résiliation ou de suspension par le courtier (tâche pour l'agent) et depuis l'espace client ; notification de l'assuré.
- Résiliation à l'échéance (avec les renouvellements).
