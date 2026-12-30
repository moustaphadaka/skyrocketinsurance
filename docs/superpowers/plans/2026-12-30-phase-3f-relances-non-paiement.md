# Phase 3, incrément F : avis d'échéance, relances et procédure de non-paiement — plan d'implémentation

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Faire payer les échéances à temps (§5.7, §5.8, §5.11) :
- avis d'échéance et relances au client par WhatsApp ou SMS à J-30, J-7, J-1 et J+1 (paramétrables), et tâche d'appel de l'agent à J+1 ;
- procédure de non-paiement du pack juridictionnel : mise en demeure, suspension de la garantie, puis résiliation, appliquées chaque jour par une tâche planifiée ;
- paiement pendant la procédure : elle s'arrête, et un contrat suspendu par elle est remis en vigueur le lendemain du paiement ;
- écran « Impayés » de l'agent, relances et étape de la procédure sur chaque quittance, aussi dans l'espace client.

**Architecture:**
- **Pack juridictionnel** (`referential`) : bloc facultatif `nonPayment` (délais de la mise en demeure, de la suspension et de la résiliation). Sans bloc, la juridiction n'a que les relances.
- **Règles pures** :
  - `ReminderSchedule` (`billing`) choisit la relance due d'une échéance ;
  - `DunningSteps` (`policy`) choisit l'étape de la procédure.
- **Quittances** (`billing`) :
  - `billing.invoice_reminder` trace chaque relance, une par échéance et par décalage ;
  - `Invoices.unpaidDueBy` liste les échéances à relancer.
- **Contrat** (`policy`) :
  - `PolicyReceivables` relance (événement `PremiumReminderDue`, tâche `PREMIUM_FOLLOW_UP`) et applique la procédure (`policy.dunning`, une par échéance) ;
  - les actes de la procédure passent par des méthodes internes de `PolicyLifecycle` sous l'acteur technique `system:dunning` : suspension `UNPAID_PREMIUM`, résiliation `NON_PAYMENT`, remise en vigueur après paiement ;
  - `ReceivablesSweep` parcourt les locataires chaque jour, après les renouvellements.
- **Messages** (`notification`) : `ClientNotifications` écoute `PremiumReminderDue`, `FormalNoticeIssued` et `PolicySuspendedForNonPayment`, sur les modèles versionnés de `messaging/templates.json`.

**Tech Stack:** Java 25, Spring Boot 4.2, Spring Modulith, PostgreSQL 18 (RLS), Flyway, React 19, Vitest et MSW. Maven, pas Gradle.

**Spec:** `docs/PLAN-DIRECTEUR.md`
- §5.7 : relances multicanal à J-30, J-7, J-1 et J+1 paramétrables, avec lien de paiement ; tacite reconduction impayée → procédure de non-paiement du pack (mise en demeure, suspension, résiliation) ;
- §5.8 : quittance, lettrage ;
- §5.11 : notification « Échéance proche » (montant, lien de paiement) ;
- §11 : pack juridictionnel ;
- §10 : actes datés, jamais rétroactifs ;
- ADR-0005 (pack), ADR-0006 (frise), ADR-0041 (messages), ADR-0045 (quittancement), ADR-0047 (renouvellements).

## Global Constraints

**Échéances concernées**
- Quittances `PREMIUM` à l'état `ISSUED` d'un contrat (`subjectType` `POLICY`) : échéances, primes complémentaires d'avenant, échéances d'un terme renouvelé.
- Seules les échéances d'un contrat ni annulé ni résilié, et non échu à la date de la passe, sont relancées. Un contrat échu ne reçoit plus de relance après son terme.
- Avant l'échéance (décalages négatifs) : toutes les échéances émises, y compris celles d'une proposition de renouvellement ouverte. C'est l'avis d'échéance du renouvellement.
- Après l'échéance (décalages positifs et procédure) : seulement les échéances d'un terme `≤` terme courant du contrat. Une proposition de renouvellement ouverte n'est jamais en procédure : à son échéance, elle est reconduite ou expire (3E).

**Relances**
- Décalages en jours par rapport à `dueDate` : propriété `skyrocket.receivables.reminder-offsets`, défaut `-30,-7,-1,1` ⚠️ (le paramètre de produit viendra avec les paramètres de cycle de vie de l'atelier).
- Une relance au plus par échéance et par décalage, une seule par passe et par échéance : la plus récente qui est due (`dueDate + décalage ≤ aujourd'hui`). Les relances plus anciennes, manquées, ne sont pas rattrapées. Aucune relance n'est envoyée si une relance d'un décalage plus grand l'a déjà été.
- Une relance est enregistrée même si le client n'a pas de téléphone. Le message part dans la même transaction, et son échec n'annule rien (règle de `ClientNotifications`).
- J+1 (le premier décalage positif) ouvre aussi une tâche `PREMIUM_FOLLOW_UP` (« Relancer le client par téléphone »). Elle va dans la file `UNDERWRITER`, avec un délai de 48 h, et pointe vers `/souscription/contrats/{id}`. Elle se ferme (`PAID`) au lettrage de l'échéance ou quand la procédure se termine.
- Lien de paiement : aucun, car le paiement depuis l'espace client est reporté ⚠️. Le message donne le montant, la date, la référence de la quittance, et invite à payer auprès du conseiller ou par Orange Money.

**Procédure de non-paiement (pack)**
- Bloc `nonPayment` du pack : `formalNoticeAfterDays` (défaut dev GN 10), `suspensionAfterDays` (30) et `cancellationAfterDays` (10), entiers ≥ 1 ⚠️. Ce sont les valeurs de l'art. 13 du Code CIMA, à faire valider pour la Guinée par la Direction Juridique, avec la mention « à valider » dans la remarque du pack.
- Le pack qui s'applique est celui du prix figé du contrat (`policy.price().pack()`). Si le prix n'a pas de pack, ou si le pack n'a pas de bloc, il n'y a pas de procédure, seulement les relances.
- Étapes, pour la plus ancienne échéance impayée du contrat après son échéance, une à la fois :
  1. **Mise en demeure** le jour où `aujourd'hui ≥ dueDate + formalNoticeAfterDays`. Elle produit :
     - l'avis de mise en demeure en PDF (document `FORMAL_NOTICE` du contrat), avec l'échéance, le montant, la date de suspension prévue (`noticeOn + suspensionAfterDays`) et la résiliation qui suivra ;
     - le journal `policy.formal_notice` et l'événement `FormalNoticeIssued`.
  2. **Suspension** le jour où `aujourd'hui ≥ noticeOn + suspensionAfterDays`, effective ce jour-là : transaction `SUSPENSION` de motif `UNPAID_PREMIUM`, sans contrôle de délégation, avec l'attestation annulée et l'événement `PolicySuspendedForNonPayment`.
  3. **Résiliation** le jour où `aujourd'hui ≥ suspendedOn + cancellationAfterDays`, effective ce jour-là : transaction `CANCELLATION` de motif `NON_PAYMENT`, sans ristourne. Le règlement de la 3C s'applique : il annule les échéances suivantes. L'échéance impayée reste due (`ISSUED`) : c'est une créance de l'assureur, recouvrée hors de la plateforme au lot 1 ⚠️.
- Un acte est toujours daté du jour de la passe, jamais rétroactif. Si une passe a été manquée, l'acte se fait au jour de la passe suivante.
- Un paiement arrête la procédure :
  - avant la suspension, la procédure se clôt (`PAID`) ;
  - après une suspension par la procédure, le contrat est remis en vigueur **le lendemain du paiement**, sans report du terme ⚠️ (art. 13 : effet « le lendemain »). Ce n'est possible que si le contrat est encore suspendu à cette date et n'a pas été résilié. La remise en vigueur produit une transaction `REINSTATEMENT` et une nouvelle attestation.
- La procédure se clôt `POLICY_ENDED` si le contrat est résilié ou annulé par l'agent, si l'échéance est annulée, ou si le contrat n'est plus en cours. Si l'agent remet le contrat en vigueur à la main pendant la procédure, elle continue : l'échéance reste impayée.
- Un échec sur une échéance (contrat verrouillé, acte refusé) est journalisé et compté. Il n'arrête pas la passe : la passe suivante réessaie.

**Tâche planifiée**
- `ReceivablesSweep.sweep(LocalDate today)` passe sur chaque locataire, sous `TenantContext.callAs`, avec une transaction par échéance : relances d'abord, puis procédure.
- Elle est planifiée par `skyrocket.receivables.sweep.enabled` (faux par défaut, vrai en dev) et `skyrocket.receivables.sweep.cron` (`0 40 0 * * *`, UTC, après les renouvellements de 00:20).
- Elle est idempotente : une deuxième passe le même jour ne fait rien de plus.
- Route de développement : `POST /dev/receivables/sweep?on=AAAA-MM-JJ&policyId=…`. Elle est servie seulement si `skyrocket.receivables.dev-sweep=true` (profil dev), authentifiée, réservée à `TENANT_ADMIN` dans le locataire du jeton. Elle joue la passe du jour `on` sur un seul contrat et rend le bilan, pour les parcours.

**API**
- `PolicyInvoice` (quittance d'un contrat, `policy.yaml`) gagne deux champs :
  - `reminders` : `[{ offsetDays, remindedOn }]` ;
  - `dunning` (facultatif) : `{ stage, formalNoticeOn, suspensionOn, suspendedOn, cancellationOn, cancelledOn, closedOn, outcome }`.
    - `stage` vaut `FORMAL_NOTICE`, `SUSPENDED`, `CANCELLED` ou `CLOSED`.
    - `suspensionOn` et `cancellationOn` sont les dates prévues tant que l'étape n'est pas faite.
- Le document `FORMAL_NOTICE` rejoint l'énumération des documents du contrat.
- `GET /api/v1/receivables` (`listReceivables`, risque `read`, rôles `UNDERWRITER` ou `TENANT_ADMIN`), paginé par curseur, « Impayés » :
  - échéances `ISSUED` en retard des contrats en cours (terme ≤ terme courant) ;
  - champs : `{ invoice, policy (id, number, status), party (id, name), dueDate, daysOverdue, total, currency, stage (OVERDUE, FORMAL_NOTICE, SUSPENDED), nextStep, nextStepOn }` ;
  - tri : jours de retard décroissants, puis montant décroissant, puis identifiant.
- Espace client (`PortalInvoice`) : `formalNoticeOn` et `suspensionOn` (facultatifs).
- Pack (`platform.yaml`, `JurisdictionPack`) : `nonPayment` facultatif.
- Type de tâche `PREMIUM_FOLLOW_UP` dans `task.yaml`. `REFUND_PAYMENT` (3C), qui manque aujourd'hui à l'énumération et aux libellés de la corbeille, y est ajouté du même geste.

**Textes**
- Français pour les textes, anglais en second message (`LocalizedMessage`).
- Les modèles `PREMIUM_DUE_SOON`, `PREMIUM_OVERDUE`, `FORMAL_NOTICE` et `POLICY_SUSPENDED_UNPAID` sont bilingues, en version 1, chacun avec son modèle WhatsApp.

**Hors périmètre**
- Lien et paiement depuis l'espace client ; lettre recommandée de mise en demeure (le PDF est remis par l'agent) ; appel automatisé.
- Paramètres des relances dans l'atelier ; délai de grâce ; lettrage partiel ; recouvrement contentieux ; commissions.
- Procédure de non-paiement d'un devis ou d'une quittance de remboursement.

## Review Focus

1. **Paiement entre deux passes.**
   - Échéance payée après la mise en demeure : pas de suspension.
   - Échéance payée après la suspension : remise en vigueur au lendemain, une seule fois, puis plus aucune relance ni étape.
   - Second lettrage : rien de plus.
   - Test : tâche 5.
2. **Le contrat change pendant la procédure.**
   - Résilié ou annulé par l'agent : la procédure se clôt `POLICY_ENDED`, sans suspension ni résiliation de plus.
   - Remis en vigueur à la main : la procédure continue, et l'acte suivant ne fait pas doublon.
   - Test : tâche 5.
3. **Passes répétées ou manquées.**
   - Deux passes le même jour : rien de plus.
   - Passe manquée à J-7 et faite à J-5 : la relance J-7 part une fois ; J-30 n'est pas rattrapée après J-7.
   - Acte en retard : daté du jour de la passe.
   - Tests : tâches 1 et 4.
4. **Plusieurs échéances impayées du même contrat.**
   - Une seule procédure à la fois, sur la plus ancienne : pas de deuxième mise en demeure ni de double suspension.
   - Les relances de chaque échéance continuent.
   - Test : tâche 5.
5. **Proposition de renouvellement et pack sans procédure.**
   - Échéance d'une proposition ouverte : relancée avant l'échéance, jamais en procédure.
   - Pack sans `nonPayment` : relances seulement.
   - Tests : tâches 4 et 5.

---

### Task 1: Règles des relances et de la procédure (Java pur)

**Files:**
- Create :
  - `backend/core-platform/src/main/java/com/skyrocket/core/billing/ReminderSchedule.java` ;
  - `.../policy/DunningStep.java` ;
  - `.../policy/DunningSteps.java`.
- Test : `ReminderScheduleTest`, `DunningStepsTest`.

**Interfaces:**
- Produces :
  - `static OptionalInt ReminderSchedule.next(LocalDate dueDate, LocalDate today, List<Integer> offsets, Set<Integer> sent)` : le plus grand décalage `o` avec `dueDate + o ≤ today`, absent de `sent`, et aucun décalage de `sent` plus grand que lui ; vide sinon.
  - `static List<Integer> ReminderSchedule.parse(String offsets)` : liste triée, sans doublon, sans 0. Lève `IllegalArgumentException` sur une valeur non entière.
  - `enum DunningStep { NONE, FORMAL_NOTICE, SUSPENSION, CANCELLATION }`.
  - `record DunningSteps.Procedure(int formalNoticeAfterDays, int suspensionAfterDays, int cancellationAfterDays)`.
  - `record DunningSteps.State(LocalDate noticeOn, LocalDate suspendedOn)` : `State.NONE` pour une procédure qui n'a pas commencé.
  - `static DunningStep DunningSteps.next(LocalDate dueDate, Procedure procedure, State state, LocalDate today)`.
  - `static LocalDate DunningSteps.suspensionOn(LocalDate noticeOn, Procedure p)` et `cancellationOn(LocalDate suspendedOn, Procedure p)`.

- [ ] **Step 1: Write the failing tests**
  - `ReminderScheduleTest` (échéance du 15/04/2027, décalages `-30,-7,-1,1`) :
    - `rien_avant_trente_jours` (14/03/2027 → vide) ;
    - `j_moins_trente_le_16_mars` → -30 ;
    - `j_moins_sept_manque_puis_rattrape_a_j_moins_cinq` (10/04, sent {-30} → -7) ;
    - `une_relance_plus_ancienne_n_est_pas_rattrapee` (14/04, sent {} → -1, pas -30) ;
    - `une_relance_deja_faite_ne_repart_pas` (14/04, sent {-1} → vide) ;
    - `rien_si_une_relance_plus_recente_est_faite` (16/04, sent {1} → vide) ;
    - `j_plus_un_le_16_avril` → 1 ;
    - `parse_trie_et_ignore_les_doublons` (`"1,-7,-30,-1,-7"` → [-30,-7,-1,1]) ; `parse_refuse_zero_et_le_texte`.
  - `DunningStepsTest` (procédure 10/30/10, échéance du 15/04/2027) :
    - `rien_avant_dix_jours` (24/04 → NONE) ;
    - `mise_en_demeure_a_j_plus_dix` (25/04 → FORMAL_NOTICE) ;
    - `suspension_trente_jours_apres_la_mise_en_demeure` (notice 25/04 : 24/05 → NONE, 25/05 → SUSPENSION) ;
    - `mise_en_demeure_tardive_decale_la_suspension` (notice 02/05 : 25/05 → NONE) ;
    - `resiliation_dix_jours_apres_la_suspension` (suspendu 25/05 : 04/06 → CANCELLATION) ;
    - `dates_prevues` (`suspensionOn(25/04)` = 25/05 ; `cancellationOn(25/05)` = 04/06).
- [ ] **Step 2: Run** `cd backend && ./mvnw -B -q test -pl core-platform -Dtest='ReminderScheduleTest,DunningStepsTest' -Dsurefire.failIfNoSpecifiedTests=false`. Expected : échec de compilation.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run** la même commande. Expected : PASS.
- [ ] **Step 5: Commit** `feat(billing,policy): règles des relances et de la procédure de non-paiement (3F-T1)`.

### Task 2: Procédure de non-paiement du pack

**Files:**
- Modify :
  - `.../referential/JurisdictionPack.java` (record `NonPayment`, champ `nonPayment` facultatif) ;
  - `.../referential/internal/JurisdictionPackReader.java` (lecture et contrôle) ;
  - `backend/core-platform/src/main/resources/jurisdiction-packs-dev/GN/2026.1.json` (bloc `nonPayment` 10/30/10, remarque « délais du non-paiement à valider ») ;
  - le schéma JSON du pack s'il existe ;
  - `contracts/openapi/platform.yaml` (`JurisdictionPack.nonPayment`) ;
  - le client front régénéré ;
  - `frontend/apps/mfe-product-studio/src/studio/JurisdictionPackPanel.tsx` et son i18n (ligne « Non-paiement »).
- Test : `JurisdictionPackReaderTest`, `JurisdictionPackControllerTest`, `ContractConformanceTest` ; le test du panneau du pack dans `mfe-product-studio`.

**Interfaces:**
- Produces : `record JurisdictionPack.NonPayment(int formalNoticeAfterDays, int suspensionAfterDays, int cancellationAfterDays)` ; `Optional<NonPayment> JurisdictionPack.nonPaymentProcedure()`.

- [ ] **Step 1: Write the failing tests**
  - `JurisdictionPackReaderTest` :
    - `le_pack_de_developpement_porte_la_procedure_de_non_paiement` (10, 30, 10) ;
    - `un_pack_sans_procedure_reste_valide` ;
    - `un_delai_nul_ou_negatif_est_refuse` (message qui nomme le champ).
  - `JurisdictionPackControllerTest` : `le_pack_publie_la_procedure_de_non_paiement` (`$.nonPayment.suspensionAfterDays` = 30).
  - Panneau du pack : `le_panneau_dit_les_delais_du_non_paiement` (« Mise en demeure 10 jours après l'échéance, suspension 30 jours après, résiliation 10 jours après »).
- [ ] **Step 2: Run** `cd backend && ./mvnw -B -q test -pl core-platform -Dtest='JurisdictionPack*Test' -Dsurefire.failIfNoSpecifiedTests=false` et le test du panneau. Expected : FAIL.
- [ ] **Step 3: Implement**, puis `pnpm --filter @skyrocket/api-client generate` et `cd tools/spectral && npm run -s lint`.
- [ ] **Step 4: Run** les mêmes commandes et `-Dtest=ContractConformanceTest`. Expected : PASS.
- [ ] **Step 5: Commit** `feat(referential): procédure de non-paiement du pack juridictionnel (3F-T2)`.

### Task 3: Persistance des relances et de la procédure

**Files:**
- Create :
  - `backend/core-platform/src/main/resources/db/migration/billing/V2026_12_30_1000__relances.sql` (`billing.invoice_reminder` : `tenant_id`, `invoice_id`, `offset_days`, `reminded_on`, `created_at`, clé `(invoice_id, offset_days)`, RLS) ;
  - `.../db/migration/policy/V2026_12_30_1005__non_paiement.sql` (`policy.dunning` : `invoice_id` clé, `tenant_id`, `policy_id`, `notice_on`, `notice_document_id`, `suspended_on`, `suspension_transaction_id`, `cancelled_on`, `cancellation_transaction_id`, `closed_on`, `outcome` ∈ {`PAID`, `POLICY_ENDED`}, `created_at` ; index `(policy_id) where closed_on is null` ; RLS) ;
  - `.../billing/InvoiceReminder.java` ;
  - `.../policy/Dunning.java` ;
  - `.../policy/DunningRepository.java`.
- Modify : `.../billing/InvoiceRepository.java` et `Invoices.java`.
- Test : `InvoiceReminderPersistenceTest`, `DunningPersistenceTest`, `TenantIsolationTest` (tables ajoutées).

**Interfaces:**
- Produces :
  - `record InvoiceReminder(UUID invoiceId, int offsetDays, LocalDate remindedOn)` ;
  - `List<Invoice> Invoices.unpaidDueBy(LocalDate dueBy)` : quittances `PREMIUM`, `ISSUED`, `subjectType` `POLICY`, `dueDate ≤ dueBy`, du locataire courant, triées par échéance ;
  - `boolean Invoices.recordReminder(UUID invoiceId, int offsetDays, LocalDate on)` : faux si cette relance existe déjà ;
  - `List<InvoiceReminder> Invoices.reminders(UUID invoiceId)` ; `Map<UUID, List<InvoiceReminder>> Invoices.remindersOf(Collection<UUID> invoiceIds)` ;
  - `record Dunning(UUID invoiceId, UUID policyId, LocalDate noticeOn, UUID noticeDocumentId, LocalDate suspendedOn, UUID suspensionTransactionId, LocalDate cancelledOn, UUID cancellationTransactionId, LocalDate closedOn, String outcome)` ;
  - `DunningRepository` :
    - `insertNotice(...)` ;
    - `markSuspended(UUID invoiceId, LocalDate on, UUID transactionId)` ;
    - `markCancelled(...)` ;
    - `close(UUID invoiceId, LocalDate on, String outcome) → boolean` (seulement si ouverte) ;
    - `Optional<Dunning> find(UUID invoiceId)` ;
    - `Optional<Dunning> openFor(UUID policyId)` ;
    - `Map<UUID, Dunning> forInvoices(Collection<UUID>)`.

- [ ] **Step 1: Write the failing tests**
  - `InvoiceReminderPersistenceTest` :
    - `une_relance_ne_s_enregistre_qu_une_fois` ;
    - `les_quittances_a_relancer_sont_les_echeances_emises_du_locataire` (payée, annulée, remboursement et autre locataire exclus).
  - `DunningPersistenceTest` :
    - `une_procedure_ouverte_par_contrat` (deuxième `insertNotice` pour le même contrat ouvert → refus par la contrainte ou la méthode) ;
    - `la_procedure_suit_ses_etapes_puis_se_clot` ;
    - `close_ne_rouvre_pas`.
- [ ] **Step 2: Run** `-Dtest='InvoiceReminderPersistenceTest,DunningPersistenceTest,TenantIsolationTest'`. Expected : FAIL.
- [ ] **Step 3: Implement.** Pour l'unicité d'une procédure ouverte par contrat, l'index unique partiel est `(policy_id) where closed_on is null`.
- [ ] **Step 4: Run** la même commande. Expected : PASS.
- [ ] **Step 5: Commit** `feat(billing,policy): persistance des relances et de la procédure de non-paiement (3F-T3)`.

### Task 4: Relances, messages et tâche d'appel

**Files:**
- Create :
  - `.../policy/PolicyReceivables.java` (partie relances) ;
  - `.../policy/PremiumReminderDue.java` ;
  - `.../policy/ReceivablesProperties.java` (`reminderOffsets`, `sweep.enabled`, `sweep.cron`, `devSweep`).
- Modify :
  - `.../task/TaskKind.java` (`PREMIUM_FOLLOW_UP`, 48 h) ;
  - la migration de la contrainte des types de tâche (`.../db/migration/task/V2026_12_30_1010__relance_prime.sql`, avec `REFUND_PAYMENT`) ;
  - `contracts/openapi/task.yaml` (`PREMIUM_FOLLOW_UP`, `REFUND_PAYMENT`) ;
  - `frontend/apps/mfe-tasks/src/i18n.ts` (libellés FR et EN des deux types) ;
  - `.../resources/messaging/templates.json` (`PREMIUM_DUE_SOON`, `PREMIUM_OVERDUE`) ;
  - `.../notification/internal/ClientNotifications.java` (écoute `PremiumReminderDue`) ;
  - `application.yml` et `application-dev.yml` (`skyrocket.receivables`).
- Test : `PremiumRemindersTest` (intégration), `MessageTemplatesTest`, `ClientNotificationsTest`, `TaskControllerTest` ou `ContractConformanceTest` pour les types de tâche ; le test des libellés de `mfe-tasks`.

**Interfaces:**
- Consumes : `ReminderSchedule` (T1), `Invoices.unpaidDueBy`, `recordReminder` et `reminders` (T3).
- Produces :
  - `Optional<Integer> PolicyReceivables.remind(UUID invoiceId, LocalDate today)` : décalage relancé, vide sinon ; transactionnel ;
  - `record PremiumReminderDue(UUID policyId, UUID partyId, String policyNumber, String invoiceNumber, Integer instalment, Integer instalments, LocalDate dueDate, BigDecimal total, String currency, int offsetDays)` ;
  - modèle `PREMIUM_DUE_SOON` (décalage < 0) : paramètres `policy`, `instalment` (« 2/4 », ou « 1/1 »), `amount`, `currency`, `due`, `invoice` ;
  - modèle `PREMIUM_OVERDUE` (décalage > 0) : mêmes paramètres.
  - Au lettrage (`InvoicePaid`), les tâches `PREMIUM_FOLLOW_UP` de la quittance se ferment (`PAID`).

- [ ] **Step 1: Write the failing tests**
  - `PremiumRemindersTest` (contrat trimestriel émis, échéance 2) :
    - `l_avis_d_echeance_part_trente_jours_avant` : relance -30 enregistrée, message `PREMIUM_DUE_SOON` dans la boîte de dev au téléphone du client, avec le montant et la date ;
    - `une_seconde_passe_ne_relance_pas` ;
    - `j_plus_un_relance_et_ouvre_la_tache_d_appel` : `PREMIUM_OVERDUE` et une tâche `PREMIUM_FOLLOW_UP` de la file `UNDERWRITER`, qui pointe vers le contrat ;
    - `le_paiement_ferme_la_tache_d_appel` ;
    - `une_echeance_payee_n_est_pas_relancee` ;
    - `un_contrat_resilie_n_est_pas_relance` ;
    - `la_proposition_de_renouvellement_est_annoncee_mais_pas_relancee_apres_echeance` : -7 envoyée, pas de +1 tant que le terme n'est pas accepté ;
    - `un_client_sans_telephone_est_relance_sans_message` (relance enregistrée, aucun message).
  - `MessageTemplatesTest` : `les_relances_se_rendent_en_francais_et_en_anglais`.
  - Types de tâche : `les_types_de_taches_du_contrat_suivent_l_enumeration` (chaque `TaskKind` figure dans `task.yaml`).
  - `mfe-tasks` : `les_relances_de_prime_ont_un_libelle` (`PREMIUM_FOLLOW_UP` → « Prime à relancer »).
- [ ] **Step 2: Run** `-Dtest='PremiumRemindersTest,MessageTemplatesTest,ClientNotificationsTest,ContractConformanceTest'` et le test de `mfe-tasks`. Expected : FAIL.
- [ ] **Step 3: Implement.**
  - `remind` lit la quittance et le contrat, puis vérifie ce qui suit :
    - le contrat est en cours : ni `VOID` ni `CANCELLED`, et `today ≤ endsOn` pour un décalage positif ;
    - pour un décalage positif, `term ≤ policy.term()` ;
    - le décalage est donné par `ReminderSchedule.next`.
  - Il enregistre ensuite la relance, publie l'événement et ouvre la tâche à J+1 (premier décalage positif) sous l'acteur `system:dunning`.
- [ ] **Step 4: Run** la même commande. Expected : PASS.
- [ ] **Step 5: Commit** `feat(policy,notification): avis d'échéance et relances, tâche d'appel de l'agent (3F-T4)`.

### Task 5: Procédure de non-paiement et tâche planifiée

**Files:**
- Create :
  - `.../policy/FormalNoticeIssued.java` ;
  - `.../policy/PolicySuspendedForNonPayment.java` ;
  - `.../policy/ReceivablesSweep.java` ;
  - `.../policy/ReceivablesConfiguration.java` (planification) ;
  - `.../policy/internal/DevReceivablesController.java` (route de dev).
- Modify :
  - `.../policy/PolicyReceivables.java` (`dun`, `onPaid`) ;
  - `.../policy/PolicyLifecycle.java` (méthodes internes `suspendForNonPayment`, `cancelForNonPayment`, `reinstateAfterPayment`) ;
  - `.../policy/PolicyDocuments.java` (avis de mise en demeure) ;
  - `.../policy/RenewalPayments.java` ou un écouteur dédié de `InvoicePaid` ;
  - `templates.json` (`FORMAL_NOTICE`, `POLICY_SUSPENDED_UNPAID`) ;
  - `ClientNotifications` (deux écoutes) ;
  - `SecurityConfig` (route de dev authentifiée) ;
  - `application*.yml`.
- Test : `PolicyDunningTest` (intégration), `ReceivablesSweepTest`, `DevReceivablesControllerTest`.

**Interfaces:**
- Consumes : `DunningSteps` (T1), `JurisdictionPack.nonPaymentProcedure()` (T2), `DunningRepository` (T3), `PolicyReceivables.remind` (T4).
- Produces :
  - `DunningStep PolicyReceivables.dun(UUID invoiceId, LocalDate today)` : étape appliquée (`NONE` sinon) ; transactionnel ;
  - `void PolicyReceivables.onPaid(UUID invoiceId, LocalDate paidOn)` : clôt la procédure (`PAID`) et remet en vigueur au lendemain si le contrat est suspendu par elle ;
  - `Policy PolicyLifecycle.suspendForNonPayment(UUID policyId, LocalDate effectiveOn, String invoiceNumber)` ;
  - `Policy PolicyLifecycle.cancelForNonPayment(UUID policyId, LocalDate effectiveOn, String invoiceNumber)` ;
  - `Policy PolicyLifecycle.reinstateAfterPayment(UUID policyId, LocalDate effectiveOn, String invoiceNumber)`.
  - Ces trois méthodes, internes au paquet, agissent sous `system:dunning` : sans `If-Match` ni contrôle de délégation, avec la note « Procédure de non-paiement — quittance … », les mêmes avenants, attestations, journaux et événements que les actes de l'agent.
  - `record ReceivablesSweep.Result(int reminded, int noticed, int suspended, int cancelled, int failed)` ;
  - `Result ReceivablesSweep.sweep(LocalDate today)` ; `Result ReceivablesSweep.sweep(UUID tenant, LocalDate today, UUID policyId)` (privé au paquet, `policyId` facultatif).

- [ ] **Step 1: Write the failing tests**
  - `PolicyDunningTest` (pack de test 10/30/10, contrat trimestriel, échéance 2 impayée) :
    - `mise_en_demeure_a_j_plus_dix` : document `FORMAL_NOTICE`, message `FORMAL_NOTICE` avec la date de suspension, journal `policy.formal_notice` ;
    - `suspension_trente_jours_apres` : transaction `SUSPENSION` `UNPAID_PREMIUM` datée du jour, attestation annulée, contrat suspendu ce jour, message `POLICY_SUSPENDED_UNPAID` ;
    - `resiliation_dix_jours_apres_la_suspension` : `CANCELLATION` `NON_PAYMENT`, ristourne nulle, échéances 3 et 4 annulées, échéance 2 encore `ISSUED`, procédure close `POLICY_ENDED` ;
    - `payer_apres_la_mise_en_demeure_arrete_la_procedure` (plus de suspension) ;
    - `payer_apres_la_suspension_remet_en_vigueur_le_lendemain` (`REINSTATEMENT` au lendemain, sans report du terme, nouvelle attestation, une seule fois) ;
    - `une_seule_procedure_par_contrat` (échéances 2 et 3 impayées : une mise en demeure, pour l'échéance 2) ;
    - `un_contrat_resilie_par_l_agent_clot_la_procedure` ;
    - `un_pack_sans_procedure_ne_met_pas_en_demeure` ;
    - `une_seconde_passe_le_meme_jour_ne_fait_rien`.
  - `ReceivablesSweepTest` :
    - `la_passe_relance_puis_applique_la_procedure_sur_chaque_locataire` ;
    - `un_echec_n_arrete_pas_la_passe`.
  - `DevReceivablesControllerTest` :
    - `la_route_de_dev_joue_la_passe_d_un_contrat_a_une_date` ;
    - `elle_est_refusee_a_l_agent` (403) ;
    - `elle_n_existe_pas_hors_dev` (404 sans la propriété).
- [ ] **Step 2: Run** `-Dtest='PolicyDunningTest,ReceivablesSweepTest,DevReceivablesControllerTest,PolicyLifecycleTest'`. Expected : FAIL.
- [ ] **Step 3: Implement.**
  - `dun` traite la plus ancienne échéance impayée du contrat, et seulement si c'est la quittance passée en paramètre ; sinon, il rend `NONE`.
  - La procédure est réglée (clôture) avant toute étape, si le contrat n'est plus en cours ou si la quittance n'est plus `ISSUED`.
  - La passe appelle, pour chaque quittance de `unpaidDueBy(today + 30)`, d'abord `remind` puis `dun`, chacun dans sa transaction.
- [ ] **Step 4: Run** la même commande, puis `-Dtest='Policy*Test,Renewal*Test,Invoice*Test'`. Expected : PASS.
- [ ] **Step 5: Commit** `feat(policy): procédure de non-paiement du pack et tâche planifiée des impayés (3F-T5)`.

### Task 6: API des impayés et client front

**Files:**
- Modify :
  - `contracts/openapi/policy.yaml` (`PolicyInvoice.reminders`, `PolicyInvoice.dunning`, document `FORMAL_NOTICE`, `GET /api/v1/receivables`, schémas `Receivable` et `ReceivablePage`) ;
  - `contracts/openapi/portal.yaml` (`PortalInvoice.formalNoticeOn`, `suspensionOn`) ;
  - `.../policy/PolicyViews.java`, `PolicyController.java`, `PolicyRepository.java` (requête des impayés) ;
  - `.../portal/PortalViews.java` ;
  - le client front (`packages/api-client` : `listReceivables`, types).
- Create : `.../policy/Receivable.java`.
- Test : `ReceivablesApiTest`, `PolicyInvoiceApiTest` (ou le test existant des quittances), `PortalApiTest`, `ContractConformanceTest`, le test du client front.

**Interfaces:**
- Consumes : T3 (`remindersOf`, `forInvoices`), T5 (étapes).
- Produces : `GET /api/v1/receivables?cursor&limit` (défaut 50, max 200) ; client `api.listReceivables({ cursor, limit })` ; types `Receivable`, `ReceivablePage`, `PolicyInvoiceDunning`, `InvoiceReminder`.

- [ ] **Step 1: Write the failing tests**
  - `ReceivablesApiTest` :
    - `les_impayes_sont_tries_par_retard` (deux échéances en retard de 20 et 5 jours, une à jour) ;
    - `l_etape_et_la_prochaine_etape_sont_donnees` (mise en demeure → `FORMAL_NOTICE`, `nextStep` `SUSPENSION` le …) ;
    - `le_courtier_n_y_a_pas_acces` (403) ;
    - `la_pagination_suit_le_curseur`.
  - Quittances : `la_quittance_dit_ses_relances_et_sa_procedure` (`reminders[0].offsetDays` = -30 ; `dunning.suspensionOn`) ; `l_avis_de_mise_en_demeure_est_un_document_du_contrat`.
  - `PortalApiTest` : `le_client_voit_la_date_de_suspension_prevue`.
  - Client front : `listReceivables_passe_le_curseur`.
- [ ] **Step 2: Run** `-Dtest='ReceivablesApiTest,Policy*ApiTest,PortalApiTest,ContractConformanceTest'` et `pnpm --filter @skyrocket/api-client test`. Expected : FAIL.
- [ ] **Step 3: Implement**, puis `generate`, Spectral (`lint`) et `check-generated`.
- [ ] **Step 4: Run** les mêmes commandes. Expected : PASS.
- [ ] **Step 5: Commit** `feat(api): impayés, relances et procédure sur les quittances ; client front (3F-T6)`.

### Task 7: Écrans des impayés

**Files:**
- Create :
  - `frontend/apps/mfe-subscription/src/policies/ReceivablesPage.tsx` (« Impayés », `/souscription/impayes`, rôles `UNDERWRITER` et `TENANT_ADMIN`) ;
  - `receivables.test.tsx`.
- Modify :
  - `policies/InvoicesSection.tsx` (relances et étape de la procédure, lien du PDF de mise en demeure) ;
  - `App.tsx` (route et entrée de navigation) ;
  - `policy-fixtures.ts` ;
  - `i18n.ts` ;
  - `mfe-customer-portal` (`ContractPage.tsx`, `i18n.ts`, `contracts.test.tsx`).

- [ ] **Step 1: Write the failing tests**
  - `receivables.test.tsx` :
    - `la_page_trie_les_impayes_par_retard` (rowheader numéro, « 20 jours », « Mise en demeure », « Suspension le 25 mai 2027 ») ;
    - `voir_plus_suit_le_curseur` ;
    - `le_courtier_n_a_pas_la_page`.
  - `invoices.test.tsx` :
    - `une_quittance_dit_ses_relances` (« Relancée le 16 mars 2027 (J-30), le 8 avril 2027 (J-7) ») ;
    - `une_quittance_en_procedure_dit_l_etape_et_la_suite` (« Mise en demeure le 25 avril 2027 — suspension le 25 mai 2027 sans paiement », lien « Avis de mise en demeure ») ;
    - `un_contrat_suspendu_faute_de_paiement_le_dit` (« Suspendu le 25 mai 2027 faute de paiement — résiliation le 4 juin 2027 »).
  - Portail : `une_mise_en_demeure_dit_la_date_de_suspension` (« Mise en demeure : votre garantie sera suspendue le 25 mai 2027 sans paiement »).
- [ ] **Step 2: Run** `cd frontend/apps/mfe-subscription && pnpm -s vitest run src/policies` et le portail. Expected : FAIL.
- [ ] **Step 3: Implement.** La navigation montre « Impayés » à côté de « À renouveler ».
- [ ] **Step 4: Run** les mêmes commandes puis `cd frontend && pnpm verify` et le budget. Expected : PASS.
- [ ] **Step 5: Commit** `feat(subscription): impayés, relances et mise en demeure à l'écran (3F-T7)`.

### Task 8: Parcours, ADR-0048 et docs

**Files:**
- Modify :
  - `frontend/scripts/e2e-arazzo.mjs` : dernière étape, un cinquième contrat (trimestriel) passé dans la procédure par la route de dev ;
  - docs : `llms.txt`, `contracts/README.md` (si un contrat y est décrit), `frontend/README.md`, ADR-0045 (amendement), ADR-0005 (amendement du pack), `docs/adr/README.md`, `docs/PLAN-DIRECTEUR.md` 0.36, `docs/ETAT-AVANCEMENT.md`.
- Create : `docs/adr/0048-relances-non-paiement.md`.

Étapes de la dernière partie de `e2e-arazzo.mjs`, avec `adm` qui joue la passe par la route de dev, chaque fois sur ce seul contrat :
1. À la date `due2 − 30`, la relance -30 apparaît sur la quittance et un message `PREMIUM_DUE_SOON` arrive dans la boîte de dev au téléphone du client.
2. À la date `due2 + 1`, la relance J+1 est faite et une tâche « Prime à relancer » s'ouvre dans la corbeille de `agent`.
3. À la date `due2 + 10`, la quittance passe en mise en demeure (`dunning.stage` `FORMAL_NOTICE`), le document `FORMAL_NOTICE` existe et l'échéance figure dans `/api/v1/receivables` comme `FORMAL_NOTICE`.
4. À la date `notice + 30`, la couverture du jour est `SUSPENDED` et la transaction `SUSPENSION` a le motif `UNPAID_PREMIUM`.
5. À la date `suspension + 10`, la couverture est `CANCELLED`, la transaction `CANCELLATION` a le motif `NON_PAYMENT` et les échéances 3 et 4 sont annulées.

- [ ] **Step 1: Write** l'étape du parcours et l'ADR.
- [ ] **Step 2: Run** sur la pile locale (cœur en profil dev) tous les parcours de la CI. Expected : toutes les étapes ✔.
- [ ] **Step 3: Docs.** Plan directeur 0.36 avec une ligne d'historique, état d'avancement (3F, pourcentages), ADR README.
- [ ] **Step 4: Run** `cd frontend && pnpm verify`, le budget et `check-generated`.
- [ ] **Step 5: Commit** `feat(policy): parcours des impayés ; ADR-0048 et docs (3F-T8)`.
