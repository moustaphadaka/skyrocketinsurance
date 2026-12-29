# Phase 3, incrément B : annulation du contrat et duplicata — plan d'implémentation

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Livrer les deux transactions du §5.6 qui ne touchent pas à la prime : l'annulation (erreur d'émission avant effet, nullité), qui rend le contrat nul depuis son début, et le duplicata d'une attestation ou des conditions particulières.

**Architecture:** On réutilise le journal et les versions de 3A (ADR-0006).
- **L'annulation** est une transaction `ANNULMENT`. Elle clôt toutes les versions courantes et enregistre une version `VOID` du début de la garantie, sans fin. Un contrat annulé se lit `VOID` à toute date, y compris avant son début.
- **Le duplicata** est une transaction `DUPLICATE` sans version nouvelle. Son document est le duplicata lui-même, qui remplace l'avenant.
- **L'attestation** en duplicata est rendue par le module `attestation` : même numéro, même QR code de vérification, mention « Duplicata ». Les conditions particulières sont rendues de nouveau à partir des termes figés du contrat, avec la même mention.

L'ordre de la suite de la phase 3 est fixé par les dépendances : 3C le quittancement (quittances émises non payées, encaissement sur quittance, remboursement), 3D les avenants tarifés, qui en ont besoin.

**Tech Stack:** Java 25, Spring Boot 4.2, PostgreSQL 18, Flyway, React 19, Vitest et MSW, Arazzo (exécuteur `tools/arazzo`).

**Spec:** `docs/PLAN-DIRECTEUR.md`
- §5.6 (annulation : erreur d'émission avant effet, nullité, « annulation des écritures et des documents » ; duplicata : « nouveau document, traçabilité ») ;
- §5.9 (révocation immédiate de l'attestation en cas d'annulation) ;
- §3.4 et §3.5 (droits ; initiative de l'assureur sous délégation) ;
- §10 (bi-temporalité) ; ADR-0006, à compléter.

## Global Constraints

**Transactions et états**
- Nouveaux types de transaction : `ANNULMENT` et `DUPLICATE`. Nouvel état de version : `VOID`.
- Une annulation enregistre `VOID` sur `[date de début, ∞)`. `PolicyTimeline.statusOn` rend `VOID` à toute date dès qu'une version courante est `VOID`. Le SQL d'état des listes rend `VOID` de même.

**Motifs d'annulation**
- `ISSUANCE_ERROR` : seulement avant la prise d'effet (aujourd'hui avant la date de début). Après, c'est un 409 `INVALID_STATE_TRANSITION`, avec un message qui renvoie à la résiliation.
- `NULLITY` (nullité, art. 18 du Code CIMA) : à l'initiative de l'assureur. Elle demande le pouvoir `PermissionAction.CANCEL`, sinon 403 (`DELEGATION_EXCEEDED` ou `ACCESS_DENIED`). Elle est possible sur tout contrat non annulé, même résilié ou échu.

**Remboursement**
- `ISSUANCE_ERROR` rembourse la prime TTC entière (`policy.total()` : prime nette, accessoires, taxes, arrondi).
- `NULLITY` ne rembourse rien : les primes restent acquises à l'assureur (art. 18). À valider par la DJ et la Finance ⚠️.
- Le montant est enregistré sur la transaction. Son paiement relève du quittancement (3C).

**Attestations à l'annulation**
- Elles sont annulées à l'instant de l'annulation, y compris une annulation programmée plus tard (par exemple une résiliation à date future).

**Duplicata**
- Document : `ATTESTATION` (la plus récente du contrat, encore valide ou à venir à l'instant de la demande) ou `POLICY_SCHEDULE` (conditions particulières, sur tout contrat non annulé). Sinon 409.
- Motifs : `LOST`, `STOLEN`, `DAMAGED`. Pas de frais au P0 : le coût de duplicata reste à paramétrer ⚠️.
- Types de document : `ATTESTATION_DUPLICATE` et `POLICY_SCHEDULE_DUPLICATE`. Mention « Duplicata délivré le jj/mm/aaaa ».

**Droits et API**
- Rôles : `UNDERWRITER`, `TENANT_ADMIN`.
- Risque pour les agents IA : simulation `read`, annulation `high`, duplicata `low`.
- L'annulation se fait sous `If-Match`. L'annulation et le duplicata portent une clé d'idempotence.

**Textes et outillage**
- Français pour les textes, anglais en second message (`LocalizedMessage`).
- Maven, pas Gradle.

## Review Focus

1. Un contrat résilié à une date future (attestation programmée annulée à cette date) est déclaré nul aujourd'hui : l'attestation est annulée tout de suite et la page publique dit `REVOKED`. Test : tâche 3.
2. Un contrat dont la garantie commence dans cinq jours est annulé pour erreur d'émission. Il se lit `VOID` aujourd'hui, dans la liste, la fiche, la couverture à toute date et l'espace client, et jamais `IN_FORCE` (garantie à venir). Test : tâches 1 et 2.
3. Une annulation et une résiliation concurrentes du même contrat, avec le même `If-Match` : l'une passe, l'autre reçoit 412. Test : tâche 3.
4. Le duplicata d'une attestation garde son numéro et son adresse de vérification signée. Il ne fait jamais revivre une attestation annulée (409). Test : tâche 3.
5. Remboursement : TTC exacte pour l'erreur d'émission (ligne d'arrondi comprise), 0 pour la nullité. Test : tâche 1.

---

### Task 1: Frise et motifs (domaine pur)

**Files:**
- Create: `policy/AnnulmentReason.java`, `policy/DuplicateReason.java`, `policy/DuplicateDocument.java`, `policy/AnnulmentSimulation.java`
- Modify: `PolicyStatus.java` (ajout `VOID`), `PolicyTransactionType.java` (ajout `ANNULMENT`, `DUPLICATE`), `PolicyTimeline.java`
- Test: `policy/PolicyTimelineTest.java`, `policy/AnnulmentReasonTest.java`

**Interfaces:**
- Produces:
  - `PolicyTimeline.annul(List<Segment>, LocalDate start, LocalDate today, AnnulmentReason) -> List<Segment>` (`[new Segment(VOID, start, null)]`) ;
  - `statusOn` rend `VOID` si un segment est `VOID` ;
  - `suspend`, `reinstate` et `cancel` refusent un contrat annulé (409) ;
  - `AnnulmentReason.insurerInitiated()` ; `AnnulmentReason.refund(BigDecimal total) -> BigDecimal` ;
  - `record AnnulmentSimulation(AnnulmentReason reason, BigDecimal refund, String currency, Instant attestationRevokedAt, PolicyStatus statusAfter)`.

- [ ] **Step 1: Write the failing tests**
  - `annuler_rend_le_contrat_nul_depuis_son_debut` : un an après → `VOID` ;
  - `un_contrat_annule_se_lit_annule_avant_son_debut` ;
  - `erreur_d_emission_refusee_des_la_prise_d_effet` : today == start → 409 ;
  - `nullite_possible_sur_un_contrat_resilie` ;
  - `annuler_un_contrat_annule_est_refuse` ;
  - `suspendre_remettre_resilier_un_contrat_annule_sont_refuses` ;
  - `remboursement_ttc_pour_erreur_et_nul_pour_nullite` : 412 700 → 412 700 et 0.
- [ ] **Step 2: Run** `./mvnw -B -q -pl core-platform test -Dtest='PolicyTimelineTest,AnnulmentReasonTest' -Dsurefire.failIfNoSpecifiedTests=false`. Expected: échec de compilation (types absents).
- [ ] **Step 3: Implement.** `label(VOID)` = « annulé ». `cancel` refuse un segment `VOID`, comme `CANCELLED`.
- [ ] **Step 4: Run** the same command. Expected: PASS, and the whole `PolicyTimelineTest` stays green.
- [ ] **Step 5: Commit** `feat(policy): annulation dans la frise, motifs d'annulation et de duplicata (3B-T1)`

### Task 2: Persistance de l'annulation et du duplicata

**Files:**
- Create: `backend/core-platform/src/main/resources/db/migration/policy/V2026_12_29_1700__annulation_duplicata.sql`
- Modify: `PolicyTransaction.java` (champ `DuplicateDocument duplicateOf`), `PolicyLedger.java`, `PolicyRepository.java` (SQL d'état ; filtre `VOID`)
- Test: `policy/PolicyLedgerIT` (or the module's existing ledger integration test)

**Interfaces:**
- Consumes: tâche 1.
- Produces:
  - colonne `policy.transaction.duplicate_of text`, avec la contrainte `(type = 'DUPLICATE') = (duplicate_of is not null)` ;
  - contrôles `type` et `status` élargis ;
  - `PolicyLedger.record(...)` accepte une frise inchangée, qui ne clôt ni n'ouvre aucune version.

- [ ] **Step 1: Write the failing tests**
  - `l_annulation_clot_les_versions_et_ouvre_une_version_nulle` ;
  - `le_contrat_annule_avant_son_debut_se_lit_annule` (liste et fiche, Review Focus n°2) ;
  - `la_couverture_telle_que_connue_avant_l_annulation_reste_en_vigueur` ;
  - `un_duplicata_n_ouvre_aucune_version` ;
  - `duplicate_of_n_existe_que_pour_un_duplicata` (insertion directe → violation de contrainte).
- [ ] **Step 2: Run** the class. Expected: FAIL (contraintes de la base).
- [ ] **Step 3: Implement.**
  - Migration : `drop constraint` puis `add constraint` des contrôles, et la nouvelle colonne avec sa contrainte.
  - SQL d'état : `VOID` dès qu'une version courante est `VOID`, avant l'expression existante.
- [ ] **Step 4: Run.** Expected: PASS, and the module's other policy tests stay green.
- [ ] **Step 5: Commit** `feat(policy): versions nulles et transactions de duplicata (3B-T2)`

### Task 3: Service : simulation, annulation, duplicata

**Files:**
- Create: `policy/PolicyAnnulled.java` (événement)
- Modify:
  - `policy/PolicyLifecycle.java` : `simulateAnnulment`, `annul`, `duplicate` et `allowedActions` ;
  - `policy/PolicyDocuments.java` : avenant d'annulation, conditions particulières en duplicata, libellés ;
  - `attestation/Attestations.java` et `attestation/AttestationDocuments.java` : `duplicate(...)`, mention « Duplicata ».
- Test: `policy/PolicyLifecycleTest.java`, `attestation/AttestationsTest` (the module's existing attestation test)

**Interfaces:**
- Consumes: tâches 1 et 2.
- Produces:
  - `PolicyLifecycle.simulateAnnulment(Actor, UUID, AnnulmentReason) -> AnnulmentSimulation` ;
  - `annul(Actor, UUID, LongConsumer ifMatch, AnnulmentReason, String note) -> Policy` ;
  - `duplicate(Actor, UUID, DuplicateDocument, DuplicateReason, String note) -> PolicyTransaction` ;
  - `Attestations.duplicate(Actor, UUID policyId, String language, String reason, Instant now) -> Issued`, en `MANDATORY`, journal `attestation.duplicated` ;
  - actions `simulateAnnulment`, `annul` et `issueDuplicate` ;
  - journaux `policy.annulled` et `policy.duplicate_issued`.

- [ ] **Step 1: Write the failing tests**
  - `l_erreur_d_emission_avant_effet_rembourse_la_prime_ttc_et_annule_l_attestation` (vérification publique `REVOKED`) ;
  - `la_nullite_sans_pouvoir_est_refusee` (403) ;
  - `la_nullite_d_un_contrat_resilie_a_date_future_annule_l_attestation_tout_de_suite` (Review Focus n°1) ;
  - `annulation_et_resiliation_concurrentes` (412, Review Focus n°3) ;
  - `le_duplicata_d_attestation_garde_numero_et_qr` (Review Focus n°4) ;
  - `pas_de_duplicata_d_une_attestation_annulee` (409) ;
  - `duplicata_des_conditions_particulieres_d_un_contrat_resilie` ;
  - `aucun_acte_sur_un_contrat_annule` : `allowedActions` est vide, et duplicata et résiliation rendent 409 ;
  - `les_gabarits_proposent_l_annulation_apres_la_resiliation`.
- [ ] **Step 2: Run** the two classes. Expected: échec de compilation.
- [ ] **Step 3: Implement.**
  - **Annulation**
    - Transaction `ANNULMENT` : date d'effet = date de début, terme inchangé, remboursement et devise.
    - Avenant PDF « Annulation ».
    - `attestations.revokeFrom(actor, id, now, …)`, puis journal et événement.
  - **Duplicata**
    - Le contrat est verrouillé par l'incrément de version, sans `If-Match`.
    - La transaction `DUPLICATE` est datée d'aujourd'hui. Son document est le duplicata.
  - **Actions possibles**
    - Contrat non annulé : annulation et duplicata.
    - Actions de 3A : seulement sur un contrat ni résilié ni échu.
- [ ] **Step 4: Run.** Expected: PASS, and the module's existing tests (`PolicyLifecycleTest` of 3A) stay green.
- [ ] **Step 5: Commit** `feat(policy): annulation et duplicata (3B-T3)`

### Task 4: API et client front

**Files:**
- Modify:
  - `contracts/openapi/policy.yaml` :
    - `POST /api/v1/policies/{id}/annulment-simulations` (`simulatePolicyAnnulment`) ;
    - `POST /api/v1/policies/{id}/annulments` (`annulPolicy`) ;
    - `POST /api/v1/policies/{id}/duplicates` (`issuePolicyDuplicate`, 201) ;
    - enums `VOID`, `ANNULMENT`, `DUPLICATE`, types de document ; `duplicateOf` ; gabarits.
  - `contracts/openapi/portal.yaml` : état `VOID`.
  - `PolicyController.java`, `PolicyViews.java`.
  - Spectral, si une règle de verbe refuse `annul`.
  - Types générés de `@skyrocket/api-client` et ses fonctions.
- Test: `policy/PolicyLifecycleApiTest.java`, tests du client front

**Interfaces:**
- Consumes: tâche 3.
- Produces:
  - client : `simulatePolicyAnnulment(id, body)`, `annulPolicy(id, etag, body)`, `issuePolicyDuplicate(id, body)` ;
  - gabarits HAL-FORMS : `simulateAnnulment` (champ `reason`), `annul` (`reason`, `note`), `issueDuplicate` (`document`, `reason`, `note`).

- [ ] **Step 1: Write the failing tests** : simulation 200, annulation 200 avec le nouvel ETag, 412 sans le bon ETag, duplicata 201 avec `Location` du document, 409, 403, réponses conformes au contrat.
- [ ] **Step 2: Run.** Expected: FAIL (404 sur les routes).
- [ ] **Step 3: Implement.** Then `pnpm --filter @skyrocket/api-client generate` and the client functions.
- [ ] **Step 4: Run** the API test, the Spectral `npm test` and `check-generated`. Expected: PASS.
- [ ] **Step 5: Commit** `feat(policy): API de l'annulation et du duplicata ; client front (3B-T4)`

### Task 5: Écrans

**Files:**
- Modify:
  - `frontend/apps/mfe-subscription/src/policies/PolicyManagement.tsx` et la page Contrat :
    - action « Annuler le contrat » : motif, puis simulation (remboursement, attestation annulée), puis confirmation ;
    - action « Délivrer un duplicata » : document, motif, lien vers le PDF ;
    - libellés d'historique et des documents ;
    - état « Annulé » ;
    - filtre de la liste.
  - `frontend/apps/mfe-customer-portal` : état « Annulé ».
- Test: `policy.test.tsx` and the management tests, portal tests

**Interfaces:**
- Consumes: client de la tâche 4.

- [ ] **Step 1: Write the failing tests**
  - `l_agent_annule_un_contrat_pour_erreur_apres_simulation` : remboursement affiché en FG, confirmation, statut « Annulé » ;
  - `la_nullite_affiche_le_refus_de_delegation` (403) ;
  - `l_agent_delivre_un_duplicata_d_attestation` : lien vers le PDF dans l'historique ;
  - `un_contrat_annule_n_offre_aucune_action` ;
  - portail : `le_contrat_annule_se_lit_annule`.
- [ ] **Step 2: Run** `pnpm --filter mfe-subscription test` and `pnpm --filter mfe-customer-portal test`. Expected: FAIL.
- [ ] **Step 3: Implement**, reusing the 3A components (simulation shown before confirmation, gabarits).
- [ ] **Step 4: Run** `pnpm verify` and `CHROMIUM_EXECUTABLE=/opt/pw-browsers/chromium pnpm -s budget`. Expected: exit 0.
- [ ] **Step 5: Commit** `feat(subscription): annulation et duplicata à l'écran (3B-T5)`

### Task 6: Workflows Arazzo, parcours, ADR et documentation

**Files:**
- Modify:
  - `contracts/arazzo/gestion-contrat.arazzo.yaml` :
    - `delivrerDuplicata` (risque `low`) ;
    - `annulerContrat` (simulation, lecture de l'ETag, annulation, couverture `VOID`) ;
  - `DiscoveryControllerTest.java` ;
  - `frontend/scripts/e2e-arazzo.mjs` ;
  - `docs/adr/0006-contrats-bi-temporels.md` (annulation et duplicata) ;
  - `llms.txt`, `docs/PLAN-DIRECTEUR.md` (0.32), `docs/ETAT-AVANCEMENT.md`, READMEs.

- [ ] **Step 1: Write the failing check.** Le parcours e2e et `DiscoveryControllerTest` attendent les deux nouveaux workflows.
- [ ] **Step 2: Run** the DiscoveryControllerTest and `tools/arazzo npm run -s check`. Expected: FAIL.
- [ ] **Step 3: Implement.** Le parcours e2e :
  - délivre un duplicata des conditions particulières du premier contrat ;
  - souscrit un second contrat qui prend effet dans 5 jours ;
  - l'annule pour erreur d'émission. On vérifie le remboursement égal à la prime TTC, l'attestation `REVOKED` sur la page publique, et la couverture `VOID` à la date de début.
- [ ] **Step 4: Run**
  - Spectral `npm test` and `lint:arazzo` ;
  - `tools/arazzo npm test` and `check` ;
  - DiscoveryControllerTest ;
  - `pnpm e2e:arazzo` on the local stack.

  Expected: PASS.
- [ ] **Step 5: Commit** `test(e2e): annulation et duplicata ; docs (3B-T6)`
